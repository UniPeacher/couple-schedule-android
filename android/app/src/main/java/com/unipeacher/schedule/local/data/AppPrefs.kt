package com.unipeacher.schedule.local.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID

class AppPrefs(context: Context) {

    private val prefs: SharedPreferences = createPrefs(context.applicationContext)

    init {
        if (prefs.getString(KEY_CLIENT_ID, null).isNullOrBlank()) {
            prefs.edit().putString(KEY_CLIENT_ID, UUID.randomUUID().toString()).apply()
        }
    }

    var onboardingDone: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()

    var myRole: String
        get() = prefs.getString(KEY_MY_ROLE, "a") ?: "a"
        set(value) {
            val normalized = if (value == "b") "b" else "a"
            prefs.edit().putString(KEY_MY_ROLE, normalized).apply()
        }

    var nameA: String
        get() = prefs.getString(KEY_NAME_A, "小金毛") ?: "小金毛"
        set(value) = prefs.edit().putString(KEY_NAME_A, value).apply()

    var nameB: String
        get() = prefs.getString(KEY_NAME_B, "小白狗") ?: "小白狗"
        set(value) = prefs.edit().putString(KEY_NAME_B, value).apply()

    var week1: String
        get() = prefs.getString(KEY_WEEK1, null).takeUnless { it.isNullOrBlank() } ?: defaultMonday()
        set(value) = prefs.edit().putString(KEY_WEEK1, value).apply()

    var windowStart: Int
        get() = prefs.getInt(KEY_WINDOW_START, 480) // 08:00
        set(value) = prefs.edit().putInt(KEY_WINDOW_START, value).apply()

    var windowEnd: Int
        get() = prefs.getInt(KEY_WINDOW_END, 1320) // 22:00
        set(value) = prefs.edit().putInt(KEY_WINDOW_END, value).apply()

    var minGap: Int
        get() = prefs.getInt(KEY_MIN_GAP, 20)
        set(value) = prefs.edit().putInt(KEY_MIN_GAP, value).apply()

    var hiddenFeaturesA: String
        get() = prefs.getString(KEY_HIDDEN_FEATURES_A, "") ?: ""
        set(value) = prefs.edit().putString(KEY_HIDDEN_FEATURES_A, value).apply()

    var hiddenFeaturesB: String
        get() = prefs.getString(KEY_HIDDEN_FEATURES_B, "") ?: ""
        set(value) = prefs.edit().putString(KEY_HIDDEN_FEATURES_B, value).apply()

    var syncMode: String
        get() = prefs.getString(KEY_SYNC_MODE, SYNC_MODE_OFFLINE) ?: SYNC_MODE_OFFLINE
        set(value) = prefs.edit().putString(KEY_SYNC_MODE, value).apply()

    var syncServerUrl: String
        get() = prefs.getString(KEY_SYNC_SERVER_URL, DEFAULT_RELAY_URL) ?: DEFAULT_RELAY_URL
        set(value) = prefs.edit().putString(KEY_SYNC_SERVER_URL, value.trim().trimEnd('/')).apply()

    var spaceId: String
        get() = prefs.getString(KEY_SPACE_ID, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SPACE_ID, value.trim()).apply()

    var authToken: String
        get() = prefs.getString(KEY_AUTH_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_AUTH_TOKEN, value.trim()).apply()

    var e2eeKeyB64: String
        get() = prefs.getString(KEY_E2EE_KEY_B64, "") ?: ""
        set(value) = prefs.edit().putString(KEY_E2EE_KEY_B64, value.trim()).apply()

    var lastSeq: Long
        get() = prefs.getLong(KEY_LAST_SEQ, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SEQ, value).apply()

    var syncCycleData: Boolean
        get() = prefs.getBoolean(KEY_SYNC_CYCLE_DATA, true)
        set(value) = prefs.edit().putBoolean(KEY_SYNC_CYCLE_DATA, value).apply()

    var llmApiBase: String
        get() = prefs.getString(KEY_LLM_API_BASE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LLM_API_BASE, value.trim()).apply()

    var llmApiKey: String
        get() = prefs.getString(KEY_LLM_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LLM_API_KEY, value.trim()).apply()

    var llmModel: String
        get() = prefs.getString(KEY_LLM_MODEL, "deepseek-chat") ?: "deepseek-chat"
        set(value) = prefs.edit().putString(KEY_LLM_MODEL, value.trim()).apply()

    var pushChannel: String
        get() = prefs.getString(KEY_PUSH_CHANNEL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PUSH_CHANNEL, value.trim()).apply()

    var pushToken: String
        get() = prefs.getString(KEY_PUSH_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PUSH_TOKEN, value.trim()).apply()

    val clientId: String
        get() {
            var id = prefs.getString(KEY_CLIENT_ID, null)
            if (id.isNullOrBlank()) {
                id = UUID.randomUUID().toString()
                prefs.edit().putString(KEY_CLIENT_ID, id).apply()
            }
            return id
        }

    fun isSyncConfigured(): Boolean {
        return syncMode != SYNC_MODE_OFFLINE &&
            syncServerUrl.isNotBlank() &&
            spaceId.isNotBlank() &&
            authToken.isNotBlank() &&
            e2eeKeyB64.isNotBlank()
    }

    fun clearSyncConfig() {
        prefs.edit()
            .putString(KEY_SYNC_MODE, SYNC_MODE_OFFLINE)
            .putString(KEY_SPACE_ID, "")
            .putString(KEY_AUTH_TOKEN, "")
            .putString(KEY_E2EE_KEY_B64, "")
            .putLong(KEY_LAST_SEQ, 0L)
            .apply()
    }

    fun partnerRole(): String = if (myRole == "a") "b" else "a"

    fun nameOf(uid: String): String = when (uid) {
        "a" -> nameA
        "b" -> nameB
        else -> uid
    }

    fun hiddenFeaturesOf(uid: String): String = when (uid) {
        "a" -> hiddenFeaturesA
        "b" -> hiddenFeaturesB
        else -> ""
    }

    fun setHiddenFeaturesOf(uid: String, value: String) {
        when (uid) {
            "a" -> hiddenFeaturesA = value
            "b" -> hiddenFeaturesB = value
        }
    }

    fun exportPublicMap(): Map<String, Any> {
        return mapOf(
            "myRole" to myRole,
            "nameA" to nameA,
            "nameB" to nameB,
            "week1" to week1,
            "windowStart" to windowStart,
            "windowEnd" to windowEnd,
            "minGap" to minGap,
            "hiddenFeaturesA" to hiddenFeaturesA,
            "hiddenFeaturesB" to hiddenFeaturesB,
            "syncCycleData" to syncCycleData,
            "llmApiBase" to llmApiBase,
            "llmModel" to llmModel
        )
    }

    companion object {
        private const val TAG = "AppPrefs"
        private const val SECURE_PREFS_NAME = "couple_schedule_secure_prefs"
        private const val FALLBACK_PREFS_NAME = "couple_schedule_prefs_fallback"

        const val SYNC_MODE_OFFLINE = "offline"
        const val SYNC_MODE_RELAY = "relay"
        const val SYNC_MODE_CUSTOM = "custom"
        const val DEFAULT_RELAY_URL = ""

        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_MY_ROLE = "my_role"
        private const val KEY_NAME_A = "name_a"
        private const val KEY_NAME_B = "name_b"
        private const val KEY_WEEK1 = "week1"
        private const val KEY_WINDOW_START = "window_start"
        private const val KEY_WINDOW_END = "window_end"
        private const val KEY_MIN_GAP = "min_gap"
        private const val KEY_HIDDEN_FEATURES_A = "hidden_features_a"
        private const val KEY_HIDDEN_FEATURES_B = "hidden_features_b"
        private const val KEY_SYNC_MODE = "sync_mode"
        private const val KEY_SYNC_SERVER_URL = "sync_server_url"
        private const val KEY_SPACE_ID = "space_id"
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_E2EE_KEY_B64 = "e2ee_key_b64"
        private const val KEY_LAST_SEQ = "last_seq"
        private const val KEY_SYNC_CYCLE_DATA = "sync_cycle_data"
        private const val KEY_LLM_API_BASE = "llm_api_base"
        private const val KEY_LLM_API_KEY = "llm_api_key"
        private const val KEY_LLM_MODEL = "llm_model"
        private const val KEY_PUSH_CHANNEL = "push_channel"
        private const val KEY_PUSH_TOKEN = "push_token"
        private const val KEY_CLIENT_ID = "client_id"

        private fun createPrefs(context: Context): SharedPreferences {
            return try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    SECURE_PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e: Exception) {
                Log.w(TAG, "EncryptedSharedPreferences unavailable, falling back to standard prefs", e)
                context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            }
        }

        fun defaultMonday(): String {
            val cal = Calendar.getInstance()
            val dow = cal.get(Calendar.DAY_OF_WEEK) // Sun=1, Mon=2, ..., Sat=7
            val offset = if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow
            cal.add(Calendar.DAY_OF_YEAR, offset)
            return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        }
    }
}
