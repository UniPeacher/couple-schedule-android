package com.unipeacher.schedule.local.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebViewAssetLoader
import com.google.gson.Gson
import com.unipeacher.schedule.local.CoupleScheduleApp
import com.unipeacher.schedule.local.api.LocalApiRouter
import com.unipeacher.schedule.local.backup.ZipBackupManager
import com.unipeacher.schedule.local.notify.NotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

class MainActivity : AppCompatActivity() {

    private lateinit var app: CoupleScheduleApp
    private lateinit var apiRouter: LocalApiRouter
    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var assetLoader: WebViewAssetLoader
    private val gson = Gson()

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var lastBackPressMs = 0L

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        filePathCallback?.onReceiveValue(uris)
        filePathCallback = null
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val exportZipLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val res = ZipBackupManager(this@MainActivity, app.db, app.prefs, app.mediaManager).exportToZip(uri, includeLlmKey = false)
            withContext(Dispatchers.Main) {
                if (res.ok) toast("备份已导出 ✅ ${res.message}") else toast("导出失败：${res.message}")
            }
        }
    }

    private val importZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val res = ZipBackupManager(this@MainActivity, app.db, app.prefs, app.mediaManager).importFromZip(uri, replaceExisting = false)
            withContext(Dispatchers.Main) {
                if (res.ok) {
                    toast("备份已恢复，正在刷新…")
                    webView.reload()
                } else {
                    toast("导入失败：${res.message}")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as CoupleScheduleApp
        apiRouter = LocalApiRouter.fromApp(app)

        if (!app.prefs.onboardingDone) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        requestNotificationPermissionIfNeeded()

        swipeRefresh = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(0xFFE9809E.toInt(), 0xFFF4B183.toInt())
        }
        webView = WebView(this)
        swipeRefresh.addView(webView)
        setContentView(swipeRefresh)

        swipeRefresh.setOnRefreshListener {
            lifecycleScope.launch(Dispatchers.IO) {
                if (app.prefs.isSyncConfigured()) {
                    app.syncEngine.pushOps()
                    app.syncEngine.pullOps()
                }
                withContext(Dispatchers.Main) {
                    swipeRefresh.isRefreshing = false
                    webView.evaluateJavascript("window.__onLocalSyncUpdate && window.__onLocalSyncUpdate('[\"all\"]');", null)
                }
            }
        }

        assetLoader = WebViewAssetLoader.Builder()
            .setDomain(APP_DOMAIN)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        configureWebView()
        wireSyncListeners()
        handleTargetIntent(intent)

        webView.loadUrl("https://$APP_DOMAIN/")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2000) {
                    finish()
                } else {
                    lastBackPressMs = now
                    toast("再按一次退出小窝 🐾")
                }
            }
        })
    }

    override fun onStart() {
        super.onStart()
        if (::app.isInitialized && app.prefs.isSyncConfigured()) {
            app.syncEngine.start()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleTargetIntent(intent)
    }

    private fun handleTargetIntent(intent: Intent?) {
        val action = intent?.getStringExtra(NotificationHelper.EXTRA_TARGET_ACTION).orEmpty()
        if (action.isNotBlank()) {
            webView.postDelayed({
                val quoted = gson.toJson(action)
                webView.evaluateJavascript("window.handleTargetAction && window.handleTargetAction($quoted);", null)
            }, 600)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun wireSyncListeners() {
        app.syncEngine.onDataChangedListener = { tables ->
            val tablesJson = gson.toJson(tables.toList())
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    webView.evaluateJavascript("window.__onLocalSyncUpdate && window.__onLocalSyncUpdate(${gson.toJson(tablesJson)});", null)
                }
            }
        }
        app.syncEngine.onConnectionStateListener = { connected ->
            val state = when {
                !app.prefs.isSyncConfigured() -> "offline"
                connected -> "synced"
                else -> "syncing"
            }
            val label = when (state) {
                "synced" -> "已实时同步"
                "syncing" -> "正在重连…"
                else -> "本地离线模式"
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    webView.evaluateJavascript(
                        "window.__setSyncStatus && window.__setSyncStatus(${gson.toJson(state)}, ${gson.toJson(label)});",
                        null
                    )
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        webView.addJavascriptInterface(Bridge(), "AndroidApp")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val uri = request.url
                if (uri.host != APP_DOMAIN) return super.shouldInterceptRequest(view, request)
                val path = uri.path.orEmpty()

                // Serve local photos & live videos with Range support
                if (path.startsWith("/photos/")) {
                    val fileName = path.removePrefix("/photos/")
                    val file = app.mediaManager.resolveFile(fileName)
                        ?: if (fileName.startsWith("tb_")) app.mediaManager.resolveFile(fileName.removePrefix("tb_"))
                        else if (fileName.startsWith("vw_")) app.mediaManager.resolveFile(fileName.removePrefix("vw_"))
                        else null
                    if (file != null && file.isFile) {
                        val range = request.requestHeaders["Range"] ?: request.requestHeaders["range"]
                        val mr = app.mediaManager.buildRangeResponse(file, range)
                        val headers = mutableMapOf(
                            "Accept-Ranges" to "bytes",
                            "Content-Length" to mr.contentLength.toString(),
                            "Cache-Control" to "private, max-age=604800"
                        )
                        val reason = when (mr.statusCode) {
                            206 -> {
                                headers["Content-Range"] = "bytes ${mr.start}-${mr.end}/${mr.totalLength}"
                                "Partial Content"
                            }
                            416 -> {
                                headers["Content-Range"] = "bytes */${mr.totalLength}"
                                "Range Not Satisfiable"
                            }
                            else -> "OK"
                        }
                        return WebResourceResponse(
                            mr.mimeType,
                            null,
                            mr.statusCode,
                            reason,
                            headers,
                            mr.stream ?: ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }

                // Map static asset routes matching web_assets.py
                val assetPath = when {
                    path == "/" || path == "/index.html" -> "web/template_page.html"
                    path == "/trips.js" -> "web/pages/trips.js"
                    path.startsWith("/img/") -> "web/images/" + path.removePrefix("/img/")
                    else -> "web/" + path.trimStart('/')
                }
                return try {
                    val stream = assets.open(assetPath)
                    WebResourceResponse(guessMime(assetPath), "UTF-8", stream)
                } catch (_: Exception) {
                    assetLoader.shouldInterceptRequest(uri)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.host == APP_DOMAIN) return false
                if (uri.scheme == "couplesched") {
                    startActivity(Intent(this@MainActivity, PairingActivity::class.java).setData(uri))
                    return true
                }
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                } catch (_: Exception) {
                    false
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                val state = if (app.prefs.isSyncConfigured()) "syncing" else "offline"
                val label = if (app.prefs.isSyncConfigured()) "正在连接…" else "本地离线模式"
                view.evaluateJavascript(
                    "window.__setSyncStatus && window.__setSyncStatus(${gson.toJson(state)}, ${gson.toJson(label)});",
                    null
                )
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    fileChooserLauncher.launch(params.createIntent())
                    true
                } catch (_: Exception) {
                    filePathCallback = null
                    false
                }
            }
        }
    }

    private fun openBackupDialog() {
        val items = arrayOf("导出全量备份（ZIP）", "从备份恢复（ZIP）", "同步与配对设置")
        AlertDialog.Builder(this)
            .setTitle("数据备份与同步")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> exportZipLauncher.launch("couple-schedule-backup.zip")
                    1 -> importZipLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                    2 -> startActivity(Intent(this, PairingActivity::class.java))
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun guessMime(path: String): String = when {
        path.endsWith(".html") -> "text/html"
        path.endsWith(".js") -> "application/javascript"
        path.endsWith(".css") -> "text/css"
        path.endsWith(".json") || path.endsWith(".webmanifest") -> "application/json"
        path.endsWith(".png") -> "image/png"
        path.endsWith(".webp") -> "image/webp"
        path.endsWith(".jpg") || path.endsWith(".jpeg") -> "image/jpeg"
        path.endsWith(".svg") -> "image/svg+xml"
        else -> "application/octet-stream"
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    inner class Bridge {
        @JavascriptInterface
        fun isNativeApp(): Boolean = true

        @JavascriptInterface
        fun apiRequestAsync(
            reqId: String,
            method: String,
            pathWithQuery: String,
            headersJson: String,
            bodyType: String,
            bodyPayload: String
        ) {
            lifecycleScope.launch(Dispatchers.IO) {
                val res = apiRouter.handle(method, pathWithQuery, headersJson, bodyType, bodyPayload)
                val extra = gson.toJson(res.extraHeaders)
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        val js = "window.__onNativeApiResponse && window.__onNativeApiResponse(" +
                            "${gson.toJson(reqId)}, ${res.status}, ${gson.toJson(res.contentType)}, " +
                            "${gson.toJson(res.body)}, ${gson.toJson(extra)});"
                        webView.evaluateJavascript(js, null)
                    }
                }
            }
        }

        @JavascriptInterface
        fun openPairingSettings() {
            runOnUiThread { startActivity(Intent(this@MainActivity, PairingActivity::class.java)) }
        }

        @JavascriptInterface
        fun openServerSettings() {
            openPairingSettings()
        }

        @JavascriptInterface
        fun openBackupDialog() {
            runOnUiThread { this@MainActivity.openBackupDialog() }
        }

        @JavascriptInterface
        fun saveAuthUid(uid: String) {
            if (uid == "a" || uid == "b") app.prefs.myRole = uid
        }

        @JavascriptInterface
        fun setPullRefreshEnabled(enabled: Boolean) {
            runOnUiThread { swipeRefresh.isEnabled = enabled }
        }

        @JavascriptInterface
        fun postNotification(title: String, content: String) {
            postNotification(title, content, "")
        }

        @JavascriptInterface
        fun postNotification(title: String, content: String, targetAction: String) {
            NotificationHelper.showNotification(
                this@MainActivity,
                NotificationHelper.CHANNEL_EVENTS,
                (System.currentTimeMillis() % 100000).toInt(),
                title, content, targetAction
            )
        }

        @JavascriptInterface
        fun showToast(message: String) {
            runOnUiThread { toast(message) }
        }

        @JavascriptInterface
        fun requestBatteryOptimization() {
            runOnUiThread { toast("本地版无需后台常驻保活，系统提醒会自动触发 🐾") }
        }

        @JavascriptInterface
        fun saveImageToGallery(url: String) {
            saveLocalMediaToGallery(url, isVideo = false)
        }

        @JavascriptInterface
        fun saveMediaToGallery(url: String) {
            val lower = url.lowercase()
            val isVid = lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".webm")
            saveLocalMediaToGallery(url, isVideo = isVid)
        }

        private fun saveLocalMediaToGallery(rawUrl: String, isVideo: Boolean) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val fileName = Uri.parse(rawUrl).lastPathSegment?.trim().orEmpty()
                    val clean = fileName.removePrefix("tb_").removePrefix("vw_")
                    val srcFile = app.mediaManager.resolveFile(clean)
                        ?: app.mediaManager.resolveFile(fileName)
                    if (srcFile == null || !srcFile.isFile) {
                        withContext(Dispatchers.Main) { toast("找不到本地媒体文件") }
                        return@launch
                    }
                    val mime = app.mediaManager.guessMimeType(srcFile.name)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, srcFile.name)
                            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                            val rel = if (isVideo) "${android.os.Environment.DIRECTORY_MOVIES}/CoupleSchedule"
                            else "${android.os.Environment.DIRECTORY_PICTURES}/CoupleSchedule"
                            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, rel)
                            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val collection = if (isVideo) android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        val targetUri = contentResolver.insert(collection, values)
                        if (targetUri == null) {
                            withContext(Dispatchers.Main) { toast("保存失败，无法创建相册条目") }
                            return@launch
                        }
                        contentResolver.openOutputStream(targetUri)?.use { out ->
                            srcFile.inputStream().use { inp -> inp.copyTo(out) }
                        }
                        values.clear()
                        values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                        contentResolver.update(targetUri, values, null, null)
                    } else {
                        val dir = if (isVideo) getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES)
                        else getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES)
                        val outFile = java.io.File(dir, srcFile.name)
                        srcFile.copyTo(outFile, overwrite = true)
                    }
                    withContext(Dispatchers.Main) { toast(if (isVideo) "视频已保存到相册 🎬" else "照片已保存到相册 📷") }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { toast("保存失败：${e.message}") }
                }
            }
        }
    }

    companion object {
        const val APP_DOMAIN = "appassets.androidplatform.net"
    }
}
