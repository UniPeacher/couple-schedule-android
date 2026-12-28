package com.unipeacher.schedule.local.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.unipeacher.schedule.local.CoupleScheduleApp
import com.unipeacher.schedule.local.data.AppPrefs

class OnboardingActivity : AppCompatActivity() {

    private lateinit var app: CoupleScheduleApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as CoupleScheduleApp

        val pad = (24 * resources.displayMetrics.density).toInt()
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad * 2)
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "🐾 欢迎来到小窝日程"
            textSize = 24f
            setPadding(0, 0, 0, (8 * resources.displayMetrics.density).toInt())
        })
        root.addView(TextView(this).apply {
            text = "本地优先 · 零个人服务器依赖 · 可选端到端加密实时同步"
            textSize = 14f
            alpha = 0.72f
            setPadding(0, 0, 0, pad)
        })

        val nameAInput = TextInputEditText(this).apply { setText(app.prefs.nameA) }
        root.addView(TextInputLayout(this).apply {
            hint = "主角 A 昵称（默认：小金毛）"
            addView(nameAInput)
        }, lpMargin(pad / 2))

        val nameBInput = TextInputEditText(this).apply { setText(app.prefs.nameB) }
        root.addView(TextInputLayout(this).apply {
            hint = "主角 B 昵称（默认：小白狗）"
            addView(nameBInput)
        }, lpMargin(pad / 2))

        root.addView(TextView(this).apply {
            text = "我是谁？"
            textSize = 15f
            setPadding(0, pad / 2, 0, 8)
        })
        val roleGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val rbA = RadioButton(this).apply { text = "主角 A"; id = 101; isChecked = app.prefs.myRole == "a" }
        val rbB = RadioButton(this).apply { text = "主角 B"; id = 102; isChecked = app.prefs.myRole == "b" }
        roleGroup.addView(rbA)
        roleGroup.addView(rbB)
        root.addView(roleGroup, lpMargin(pad / 2))

        val week1Input = TextInputEditText(this).apply { setText(app.prefs.week1) }
        root.addView(TextInputLayout(this).apply {
            hint = "第 1 周开始日期（周一，YYYY-MM-DD）"
            addView(week1Input)
        }, lpMargin(pad))

        fun saveBasics() {
            app.prefs.nameA = nameAInput.text?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: "小金毛"
            app.prefs.nameB = nameBInput.text?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: "小白狗"
            app.prefs.myRole = if (rbB.isChecked) "b" else "a"
            val w1 = week1Input.text?.toString()?.trim().orEmpty()
            if (w1.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) app.prefs.week1 = w1
            app.prefs.onboardingDone = true
        }

        val btnPair = MaterialButton(this).apply {
            text = "💞 配置实时同步 / 扫码配对"
            gravity = Gravity.CENTER
            setOnClickListener {
                saveBasics()
                startActivity(Intent(this@OnboardingActivity, MainActivity::class.java))
                startActivity(Intent(this@OnboardingActivity, PairingActivity::class.java))
                finish()
            }
        }
        root.addView(btnPair, lpMargin(pad / 3))

        val btnOffline = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "先以离线单机模式进入"
            setOnClickListener {
                saveBasics()
                app.prefs.syncMode = AppPrefs.SYNC_MODE_OFFLINE
                startActivity(Intent(this@OnboardingActivity, MainActivity::class.java))
                finish()
            }
        }
        root.addView(btnOffline, lpMargin(pad))

        setContentView(scroll)
    }

    private fun lpMargin(bottom: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = bottom }
}
