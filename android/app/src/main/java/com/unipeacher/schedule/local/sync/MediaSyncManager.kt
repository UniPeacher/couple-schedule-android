package com.unipeacher.schedule.local.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.unipeacher.schedule.local.data.AppDatabase
import com.unipeacher.schedule.local.data.AppPrefs
import com.unipeacher.schedule.local.data.SyncMediaQueueEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

data class SavedPhotoResult(
    val fileName: String,
    val thumbName: String,
    val fullFile: File,
    val thumbFile: File
)

data class SavedVideoResult(
    val videoName: String,
    val previewName: String,
    val videoFile: File,
    val previewFile: File?
)

data class MediaRangeResponse(
    val statusCode: Int,
    val mimeType: String,
    val contentLength: Long,
    val totalLength: Long,
    val start: Long,
    val end: Long,
    val stream: InputStream?
)

class MediaSyncManager(
    private val context: Context,
    private val db: AppDatabase,
    private val prefs: AppPrefs
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    var onMediaDownloadedListener: ((String) -> Unit)? = null

    val photosDir: File
        get() {
            val base = context.getExternalFilesDir("photos") ?: File(context.filesDir, "photos")
            if (!base.exists()) base.mkdirs()
            return base
        }

    fun newMediaBaseName(): String {
        return "${System.currentTimeMillis()}_${UUID.randomUUID().toString().replace("-", "").take(10)}"
    }

    fun resolveFile(fileName: String): File? {
        if (fileName.isBlank()) return null
        if (fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) return null
        val file = File(photosDir, fileName)
        return if (file.exists() && file.isFile) file else null
    }

    fun getFileOrTarget(fileName: String): File {
        val safe = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(photosDir, safe)
    }

    fun compressAndSaveImage(sourceUri: Uri, baseName: String = newMediaBaseName()): SavedPhotoResult {
        val tempSrc = File(context.cacheDir, "tmp_img_${System.nanoTime()}.bin")
        try {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(tempSrc).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("Cannot open image URI: $sourceUri")

            val orientation = try {
                ExifInterface(tempSrc.absolutePath)
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tempSrc.absolutePath, bounds)
            val srcMax = max(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (srcMax / sampleSize > MAX_FULL_PX * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val rawBitmap = BitmapFactory.decodeFile(tempSrc.absolutePath, decodeOpts)
                ?: throw IllegalStateException("Failed to decode image")

            val oriented = applyExifOrientation(rawBitmap, orientation)
            if (oriented !== rawBitmap) rawBitmap.recycle()

            val fullBitmap = scaleDown(oriented, MAX_FULL_PX)
            val thumbBitmap = scaleDown(fullBitmap, MAX_THUMB_PX)

            val fileName = "${baseName}.jpg"
            val thumbName = "${baseName}_thumb.jpg"
            val fullFile = File(photosDir, fileName)
            val thumbFile = File(photosDir, thumbName)

            saveJpeg(fullBitmap, fullFile, QUALITY_FULL)
            saveJpeg(thumbBitmap, thumbFile, QUALITY_THUMB)

            if (thumbBitmap !== fullBitmap) thumbBitmap.recycle()
            if (fullBitmap !== oriented) fullBitmap.recycle()
            oriented.recycle()

            return SavedPhotoResult(
                fileName = fileName,
                thumbName = thumbName,
                fullFile = fullFile,
                thumbFile = thumbFile
            )
        } finally {
            if (tempSrc.exists()) tempSrc.delete()
        }
    }

    fun compressAndSaveImageBytes(bytes: ByteArray, baseName: String = newMediaBaseName()): SavedPhotoResult {
        val tempSrc = File(context.cacheDir, "tmp_imgb_${System.nanoTime()}.bin")
        try {
            tempSrc.writeBytes(bytes)
            val uri = Uri.fromFile(tempSrc)
            return compressAndSaveImage(uri, baseName)
        } finally {
            if (tempSrc.exists()) tempSrc.delete()
        }
    }

    fun saveVideo(sourceUri: Uri, baseName: String = newMediaBaseName()): SavedVideoResult {
        val videoName = "${baseName}.mp4"
        val previewName = "${baseName}_preview.jpg"
        val videoFile = File(photosDir, videoName)
        val previewFile = File(photosDir, previewName)

        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            FileOutputStream(videoFile).use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("Cannot open video URI: $sourceUri")

        val hasPreview = generateVideoPreview(videoFile, previewFile)
        return SavedVideoResult(
            videoName = videoName,
            previewName = if (hasPreview) previewName else "",
            videoFile = videoFile,
            previewFile = if (hasPreview) previewFile else null
        )
    }

    fun saveVideoBytes(bytes: ByteArray, baseName: String = newMediaBaseName()): SavedVideoResult {
        val videoName = "${baseName}.mp4"
        val previewName = "${baseName}_preview.jpg"
        val videoFile = File(photosDir, videoName)
        val previewFile = File(photosDir, previewName)
        videoFile.writeBytes(bytes)
        val hasPreview = generateVideoPreview(videoFile, previewFile)
        return SavedVideoResult(
            videoName = videoName,
            previewName = if (hasPreview) previewName else "",
            videoFile = videoFile,
            previewFile = if (hasPreview) previewFile else null
        )
    }

    private fun generateVideoPreview(videoFile: File, outPreview: File): Boolean {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoFile.absolutePath)
            val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return false
            val scaled = scaleDown(frame, MAX_THUMB_PX)
            saveJpeg(scaled, outPreview, QUALITY_THUMB)
            if (scaled !== frame) scaled.recycle()
            frame.recycle()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract video preview", e)
            false
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    fun enqueueUpload(mediaKey: String, localPath: String = getFileOrTarget(mediaKey).absolutePath) {
        if (!prefs.isSyncConfigured() || mediaKey.isBlank()) return
        scope.launch {
            db.syncMediaQueueDao().upsert(
                SyncMediaQueueEntity(
                    mediaKey = mediaKey,
                    localPath = localPath,
                    action = ACTION_UPLOAD,
                    retryCount = 0,
                    createdAt = System.currentTimeMillis()
                )
            )
            processQueue()
        }
    }

    fun enqueueDownloadIfMissing(mediaKey: String) {
        if (mediaKey.isBlank()) return
        if (resolveFile(mediaKey) != null) return
        val existing = db.syncMediaQueueDao().getByKey(mediaKey)
        if (existing != null && existing.action == ACTION_DOWNLOAD) return
        db.syncMediaQueueDao().upsert(
            SyncMediaQueueEntity(
                mediaKey = mediaKey,
                localPath = getFileOrTarget(mediaKey).absolutePath,
                action = ACTION_DOWNLOAD,
                retryCount = 0,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    fun enqueueDelete(mediaKey: String) {
        if (mediaKey.isBlank()) return
        resolveFile(mediaKey)?.delete()
        if (!prefs.isSyncConfigured()) return
        scope.launch {
            db.syncMediaQueueDao().upsert(
                SyncMediaQueueEntity(
                    mediaKey = mediaKey,
                    localPath = "",
                    action = ACTION_DELETE,
                    retryCount = 0,
                    createdAt = System.currentTimeMillis()
                )
            )
            processQueue()
        }
    }

    fun triggerSync() {
        if (!prefs.isSyncConfigured()) return
        scope.launch {
            processQueue()
        }
    }

    suspend fun processQueue() = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!prefs.isSyncConfigured()) return@withContext
            val pending = db.syncMediaQueueDao().getPending(20)
            for (item in pending) {
                val ok = when (item.action) {
                    ACTION_UPLOAD -> uploadMedia(item.mediaKey, File(item.localPath))
                    ACTION_DOWNLOAD -> downloadMedia(item.mediaKey)
                    ACTION_DELETE -> deleteRemoteMedia(item.mediaKey)
                    else -> true
                }
                if (ok) {
                    db.syncMediaQueueDao().deleteByKey(item.mediaKey)
                } else {
                    if (item.retryCount >= 10) {
                        Log.w(TAG, "Dropping media queue item after max retries: ${item.mediaKey}")
                        db.syncMediaQueueDao().deleteByKey(item.mediaKey)
                    } else {
                        db.syncMediaQueueDao().incrementRetry(item.mediaKey)
                    }
                }
            }
        }
    }

    private fun uploadMedia(mediaKey: String, file: File): Boolean {
        if (!file.exists() || !file.isFile) return true
        return try {
            val plain = file.readBytes()
            val encrypted = CryptoManager.encryptBytes(plain, prefs.e2eeKeyB64)
            val url = "${prefs.syncServerUrl}/v1/spaces/${encodeSegment(prefs.spaceId)}/media/${encodeSegment(mediaKey)}"
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${prefs.authToken}")
                .put(encrypted.toRequestBody(OCTET_MEDIA_TYPE))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "uploadMedia HTTP ${resp.code} for $mediaKey")
                    return false
                }
                db.diaryPhotoDao().findByFileName(mediaKey)?.let { photo ->
                    if (photo.fileName == mediaKey) {
                        db.diaryPhotoDao().setRemoteUploaded(photo.syncUuid, true)
                    }
                }
                true
            }
        } catch (e: Exception) {
            Log.w(TAG, "uploadMedia failed for $mediaKey", e)
            false
        }
    }

    private fun downloadMedia(mediaKey: String): Boolean {
        val target = getFileOrTarget(mediaKey)
        if (target.exists() && target.length() > 0L) return true
        val tmp = File(photosDir, ".${mediaKey}.tmp")
        return try {
            val url = "${prefs.syncServerUrl}/v1/spaces/${encodeSegment(prefs.spaceId)}/media/${encodeSegment(mediaKey)}"
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${prefs.authToken}")
                .get()
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (resp.code == 404) {
                    return false
                }
                if (!resp.isSuccessful) {
                    Log.w(TAG, "downloadMedia HTTP ${resp.code} for $mediaKey")
                    return false
                }
                val encrypted = resp.body?.bytes() ?: return false
                val plain = CryptoManager.decryptBytes(encrypted, prefs.e2eeKeyB64)
                tmp.writeBytes(plain)
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    target.writeBytes(plain)
                    tmp.delete()
                }
                onMediaDownloadedListener?.invoke(mediaKey)
                true
            }
        } catch (e: Exception) {
            Log.w(TAG, "downloadMedia failed for $mediaKey", e)
            if (tmp.exists()) tmp.delete()
            false
        }
    }

    private fun deleteRemoteMedia(mediaKey: String): Boolean {
        return try {
            val url = "${prefs.syncServerUrl}/v1/spaces/${encodeSegment(prefs.spaceId)}/media/${encodeSegment(mediaKey)}"
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${prefs.authToken}")
                .delete()
                .build()
            httpClient.newCall(request).execute().use { resp ->
                resp.isSuccessful || resp.code == 404
            }
        } catch (e: Exception) {
            Log.w(TAG, "deleteRemoteMedia failed for $mediaKey", e)
            false
        }
    }

    fun buildRangeResponse(file: File, rangeHeader: String?): MediaRangeResponse {
        val total = file.length()
        val mime = guessMimeType(file.name)
        if (rangeHeader.isNullOrBlank() || !rangeHeader.startsWith("bytes=")) {
            val fis = FileInputStream(file)
            return MediaRangeResponse(
                statusCode = 200,
                mimeType = mime,
                contentLength = total,
                totalLength = total,
                start = 0L,
                end = if (total > 0L) total - 1L else 0L,
                stream = fis
            )
        }

        val spec = rangeHeader.removePrefix("bytes=").substringBefore(",").trim()
        val dashIdx = spec.indexOf('-')
        if (dashIdx < 0 || total <= 0L) {
            return MediaRangeResponse(416, mime, 0L, total, 0L, 0L, null)
        }
        val startStr = spec.substring(0, dashIdx).trim()
        val endStr = spec.substring(dashIdx + 1).trim()

        val start: Long
        val end: Long
        if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull()
                ?: return MediaRangeResponse(416, mime, 0L, total, 0L, 0L, null)
            start = maxOf(0L, total - suffix)
            end = total - 1L
        } else {
            start = startStr.toLongOrNull()
                ?: return MediaRangeResponse(416, mime, 0L, total, 0L, 0L, null)
            end = if (endStr.isEmpty()) {
                total - 1L
            } else {
                minOf(total - 1L, endStr.toLongOrNull() ?: (total - 1L))
            }
        }

        if (start < 0L || start >= total || end < start) {
            return MediaRangeResponse(416, mime, 0L, total, 0L, 0L, null)
        }

        val length = end - start + 1L
        val fis = FileInputStream(file)
        var skipped = 0L
        while (skipped < start) {
            val n = fis.skip(start - skipped)
            if (n <= 0L) break
            skipped += n
        }
        return MediaRangeResponse(
            statusCode = 206,
            mimeType = mime,
            contentLength = length,
            totalLength = total,
            start = start,
            end = end,
            stream = BoundedInputStream(fis, length)
        )
    }

    fun guessMimeType(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".mp4") || lower.endsWith(".m4v") -> "video/mp4"
            lower.endsWith(".mov") -> "video/quicktime"
            lower.endsWith(".webm") -> "video/webm"
            else -> "application/octet-stream"
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Exception) {
            bitmap
        }
    }

    private fun scaleDown(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = max(w, h)
        if (longest <= maxEdge || longest <= 0) return bitmap
        val ratio = maxEdge.toFloat() / longest.toFloat()
        val newW = max(1, (w * ratio).roundToInt())
        val newH = max(1, (h * ratio).roundToInt())
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    private fun saveJpeg(bitmap: Bitmap, outFile: File, quality: Int) {
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, fos)
            fos.flush()
        }
    }

    private fun encodeSegment(value: String): String {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private var remaining: Long
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = delegate.read()
            if (b != -1) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val n = delegate.read(b, off, toRead)
            if (n > 0) remaining -= n
            return n
        }

        override fun close() {
            delegate.close()
        }
    }

    companion object {
        private const val TAG = "MediaSyncManager"
        private const val MAX_FULL_PX = 1600
        private const val MAX_THUMB_PX = 720
        private const val QUALITY_FULL = 82
        private const val QUALITY_THUMB = 75
        private const val ACTION_UPLOAD = "upload"
        private const val ACTION_DOWNLOAD = "download"
        private const val ACTION_DELETE = "delete"
        private val OCTET_MEDIA_TYPE = "application/octet-stream".toMediaType()
    }
}
