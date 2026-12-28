package com.unipeacher.schedule.local.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.unipeacher.schedule.local.CoupleScheduleApp
import com.unipeacher.schedule.local.backup.ZipBackupManager
import com.unipeacher.schedule.local.data.AppPrefs
import com.unipeacher.schedule.local.sync.CryptoManager
import com.unipeacher.schedule.local.util.QrCodeHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PairingActivity : AppCompatActivity() {

    private lateinit var app: CoupleScheduleApp
    private lateinit var statusTv: TextView
    private lateinit var qrImage: ImageView
    private lateinit var serverInput: TextInputEditText
    private lateinit var pairUriTv: TextView

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@registerForActivityResult
        applyPairingUri(raw)
    }

    private val exportZipLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val res = ZipBackupManager(this@PairingActivity, app.db, app.prefs, app.mediaManager).exportToZip(uri, includeLlmKey = false)
            withContext(Dispatchers.Main) {
                toast(if (res.ok) "备份导出成功 ✅ ${res.message}" else "导出失败：${res.message}")
            }
        }
    }

    private val importZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val res = ZipBackupManager(this@PairingActivity, app.db, app.prefs, app.mediaManager).importFromZip(uri, replaceExisting = false)
            withContext(Dispatchers.Main) {
                toast(if (res.ok) "备份恢复成功 ✅ ${res.message}" else "恢复失败：${res.message}")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as CoupleScheduleApp

        val pad = (20 * resources.displayMetrics.density).toInt()
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad * 2)
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "💞 实时同步与配对（E2EE）"
            textSize = 21f
        }, lp(12))

        statusTv = TextView(this).apply {
            textSize = 14f
            alpha = 0.8f
        }
        root.addView(statusTv, lp(pad / 2))

        serverInput = TextInputEditText(this).apply {
            setText(app.prefs.syncServerUrl.ifBlank { AppPrefs.DEFAULT_RELAY_URL })
        }
        root.addView(TextInputLayout(this).apply {
            hint = "同步服务器地址（自建 Cloudflare Workers URL）"
            helperText = "示例：https://couple-schedule-sync.yourname.workers.dev"
            addView(serverInput)
        }, lp(pad / 2))

        root.addView(MaterialButton(this).apply {
            text = "检测服务器连通性"
            setOnClickListener {
                val url = serverInput.text?.toString().orEmpty().trim()
                if (url.isEmpty()) {
                    toast("请先填写同步服务器地址")
                    return@setOnClickListener
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    val res = app.syncEngine.checkHealth(url)
                    withContext(Dispatchers.Main) {
                        toast(if (res.isSuccess) "连接正常 ✅" else "连接失败：${res.exceptionOrNull()?.message}")
                    }
                }
            }
        }, lp(12))

        root.addView(MaterialButton(this).apply {
            text = "创建新情侣小窝并生成二维码"
            setOnClickListener { createNewSpace() }
        }, lp(12))

        root.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "📷 扫描另一半的配对二维码加入"
            setOnClickListener {
                val opts = ScanOptions().apply {
                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    setPrompt("扫描对方手机上的小窝配对二维码")
                    setBeepEnabled(false)
                }
                scanLauncher.launch(opts)
            }
        }, lp(12))

        val cycleSwitch = MaterialSwitch(this).apply {
            text = "同步周期记录（始终端到端加密）"
            isChecked = app.prefs.syncCycleData
            setOnCheckedChangeListener { _, checked -> app.prefs.syncCycleData = checked }
        }
        root.addView(cycleSwitch, lp(16))

        qrImage = ImageView(this).apply {
            adjustViewBounds = true
            val sz = (220 * resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = 16
            }
        }
        root.addView(qrImage)

        pairUriTv = TextView(this).apply {
            textSize = 12f
            alpha = 0.7f
            setTextIsSelectable(true)
        }
        root.addView(pairUriTv, lp(8))

        root.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "复制配对链接"
            setOnClickListener {
                val txt = pairUriTv.text?.toString().orEmpty()
                if (txt.startsWith("couplesched://")) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("pair", txt))
                    toast("配对链接已复制 📋")
                } else {
                    toast("还没有可复制的配对链接")
                }
            }
        }, lp(16))

        root.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "切换当前角色（当前：${app.prefs.myRole.uppercase()}）"
            setOnClickListener {
                app.prefs.myRole = app.prefs.partnerRole()
                refreshUi()
                toast("已切换到 ${app.prefs.nameOf(app.prefs.myRole)}")
            }
        }, lp(12))

        root.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "导出全量备份（ZIP）"
            setOnClickListener { exportZipLauncher.launch("couple-schedule-backup.zip") }
        }, lp(12))

        root.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "从备份恢复（ZIP）"
            setOnClickListener { importZipLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }
        }, lp(12))

        root.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonTextStyle).apply {
            text = "断开同步并切回纯离线模式"
            setOnClickListener {
                app.syncEngine.stop()
                app.prefs.clearSyncConfig()
                refreshUi()
                toast("已切回纯离线模式（本地数据保留）")
            }
        }, lp(12))

        setContentView(scroll)

        // Handle deep link couplesched://pair?...
        intent?.data?.toString()?.takeIf { it.startsWith("couplesched://") }?.let {
            applyPairingUri(it)
        }
        refreshUi()
    }

    private fun createNewSpace() {
        val url = serverInput.text?.toString().orEmpty().trim().trimEnd('/')
        if (url.isEmpty()) {
            toast("请先填写你的 Cloudflare Workers 地址")
            return
        }
        val spaceId = CryptoManager.generateSpaceId()
        val token = CryptoManager.generateToken()
        val keyB64 = CryptoManager.generateKeyB64()
        lifecycleScope.launch(Dispatchers.IO) {
            val res = app.syncEngine.createSpace(url, spaceId, token)
            withContext(Dispatchers.Main) {
                if (res.isSuccess) {
                    app.prefs.syncServerUrl = url
                    app.prefs.spaceId = res.getOrNull()?.spaceId ?: spaceId
                    app.prefs.authToken = token
                    app.prefs.e2eeKeyB64 = keyB64
                    app.prefs.lastSeq = 0L
                    app.prefs.syncMode = AppPrefs.SYNC_MODE_CUSTOM
                    app.syncEngine.start()
                    toast("情侣小窝创建成功！让另一半扫码加入吧 💞")
                    refreshUi()
                } else {
                    toast("创建失败：${res.exceptionOrNull()?.message}")
                }
            }
        }
    }

    private fun applyPairingUri(raw: String) {
        val cfg = CryptoManager.parsePairingUri(raw)
        if (cfg == null) {
            toast("无效的配对二维码或链接")
            return
        }
        app.prefs.syncServerUrl = cfg.serverUrl
        app.prefs.spaceId = cfg.spaceId
        app.prefs.authToken = cfg.authToken
        app.prefs.e2eeKeyB64 = cfg.e2eeKeyB64
        app.prefs.myRole = cfg.role
        app.prefs.lastSeq = 0L
        app.prefs.syncMode = AppPrefs.SYNC_MODE_CUSTOM
        app.prefs.onboardingDone = true
        serverInput.setText(cfg.serverUrl)
        app.syncEngine.start()
        lifecycleScope.launch(Dispatchers.IO) {
            app.syncEngine.pullOps(0L)
        }
        toast("配对成功！正在同步数据…")
        refreshUi()
    }

    private fun refreshUi() {
        val configured = app.prefs.isSyncConfigured()
        statusTv.text = if (configured) {
            "状态：已绑定空间 ${app.prefs.spaceId.take(8)}… | 角色：${app.prefs.nameOf(app.prefs.myRole)} | seq=${app.prefs.lastSeq}"
        } else {
            "状态：纯离线单机模式（填写同步地址后即可开启双人实时同步）"
        }
        if (configured) {
            val uri = CryptoManager.buildPairingUri(
                app.prefs.syncServerUrl,
                app.prefs.spaceId,
                app.prefs.authToken,
                app.prefs.e2eeKeyB64,
                app.prefs.partnerRole()
            )
            pairUriTv.text = uri
            qrImage.setImageBitmap(QrCodeHelper.encodePairingQr(uri, 640))
        } else {
            pairUriTv.text = ""
            qrImage.setImageBitmap(null)
        }
    }

    private fun lp(bottom: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = bottom }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
