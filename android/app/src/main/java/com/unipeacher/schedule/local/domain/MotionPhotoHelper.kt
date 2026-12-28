package com.unipeacher.schedule.local.domain

import java.nio.charset.StandardCharsets

/**
 * Exact Kotlin byte-level port of `synthesize_motion_photo_bytes` from `_ref_backend/images.py`.
 *
 * Combines a static JPEG and an MP4 video track into a single-file Android universal
 * Motion Photo (.jpg) compatible with Google / Xiaomi / OPPO / vivo / Huawei / Samsung galleries.
 */
object MotionPhotoHelper {

    private val XMP_PREFIX = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(StandardCharsets.US_ASCII)
    private val MOTION_PHOTO_BYTES = "MotionPhoto".toByteArray(StandardCharsets.US_ASCII)
    private val MICRO_VIDEO_BYTES = "MicroVideo".toByteArray(StandardCharsets.US_ASCII)
    private val FTYP_BYTES = "ftyp".toByteArray(StandardCharsets.US_ASCII)

    fun synthesizeMotionPhotoBytes(jpgBytes: ByteArray, mp4Bytes: ByteArray): ByteArray {
        if (jpgBytes.size < 2 || mp4Bytes.isEmpty()) return jpgBytes
        // Check JPEG SOI marker (0xFF 0xD8)
        if (jpgBytes[0] != 0xFF.toByte() || jpgBytes[1] != 0xD8.toByte()) return jpgBytes

        // If already a native Motion Photo with XMP header + embedded MP4, return as-is
        val headLimit = minOf(jpgBytes.size, 65536)
        val tailStart = jpgBytes.size / 3
        val hasMotionXmp = containsBytes(jpgBytes, MOTION_PHOTO_BYTES, 0, headLimit) ||
            containsBytes(jpgBytes, MICRO_VIDEO_BYTES, 0, headLimit)
        val hasFtyp = containsBytes(jpgBytes, FTYP_BYTES, tailStart, jpgBytes.size)
        if (hasMotionXmp && hasFtyp) return jpgBytes

        val vlen = mp4Bytes.size
        val tsUs = 0
        val xmpStr = buildString {
            append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"Adobe XMP Core 5.1.0-jc003\">")
            append("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">")
            append("<rdf:Description rdf:about=\"\" ")
            append("xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\" ")
            append("xmlns:OpCamera=\"http://ns.oplus.com/photos/1.0/camera/\" ")
            append("xmlns:MiCamera=\"http://ns.xiaomi.com/photos/1.0/camera/\" ")
            append("xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" ")
            append("xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\" ")
            append("GCamera:MotionPhoto=\"1\" GCamera:MotionPhotoVersion=\"1\" GCamera:MotionPhotoPresentationTimestampUs=\"$tsUs\" ")
            append("GCamera:MicroVideo=\"1\" GCamera:MicroVideoVersion=\"1\" GCamera:MicroVideoOffset=\"$vlen\" GCamera:MicroVideoPresentationTimestampUs=\"$tsUs\" ")
            append("OpCamera:MotionPhotoPrimaryPresentationTimestampUs=\"$tsUs\" OpCamera:MotionPhotoOwner=\"oplus\" OpCamera:OLivePhotoVersion=\"2\" OpCamera:VideoLength=\"$vlen\" ")
            append("MiCamera:MicroVideo=\"1\" MiCamera:MicroVideoVersion=\"1\" MiCamera:MicroVideoOffset=\"$vlen\" MiCamera:MicroVideoPresentationTimestampUs=\"$tsUs\">")
            append("<Container:Directory><rdf:Seq>")
            append("<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\"image/jpeg\" Item:Semantic=\"Primary\" Item:Length=\"0\" Item:Padding=\"0\"/></rdf:li>")
            append("<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\"video/mp4\" Item:Semantic=\"MotionPhoto\" Item:Length=\"$vlen\" Item:Padding=\"0\"/></rdf:li>")
            append("</rdf:Seq></Container:Directory>")
            append("</rdf:Description></rdf:RDF></x:xmpmeta>")
        }

        val xmpBytes = xmpStr.toByteArray(StandardCharsets.UTF_8)
        val payloadLen = XMP_PREFIX.size + xmpBytes.size
        val app1Len = payloadLen + 2 // includes the 2 length bytes themselves (big-endian uint16)
        require(app1Len <= 0xFFFF) { "XMP APP1 segment exceeds 65535 bytes: $app1Len" }

        val totalLen = jpgBytes.size + 4 + payloadLen + mp4Bytes.size
        val out = ByteArray(totalLen)
        var pos = 0

        // Copy JPEG SOI (FF D8)
        out[pos++] = jpgBytes[0]
        out[pos++] = jpgBytes[1]

        // Write APP1 marker (FF E1) + big-endian uint16 length
        out[pos++] = 0xFF.toByte()
        out[pos++] = 0xE1.toByte()
        out[pos++] = ((app1Len ushr 8) and 0xFF).toByte()
        out[pos++] = (app1Len and 0xFF).toByte()

        // Write XMP namespace prefix + XML
        System.arraycopy(XMP_PREFIX, 0, out, pos, XMP_PREFIX.size)
        pos += XMP_PREFIX.size
        System.arraycopy(xmpBytes, 0, out, pos, xmpBytes.size)
        pos += xmpBytes.size

        // Copy remainder of JPEG
        val restLen = jpgBytes.size - 2
        System.arraycopy(jpgBytes, 2, out, pos, restLen)
        pos += restLen

        // Append MP4 video track
        System.arraycopy(mp4Bytes, 0, out, pos, mp4Bytes.size)

        return out
    }

    private fun containsBytes(haystack: ByteArray, needle: ByteArray, from: Int, to: Int): Boolean {
        val start = maxOf(0, from)
        val end = minOf(haystack.size, to) - needle.size
        if (end < start) return false
        outer@ for (i in start..end) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }
}
