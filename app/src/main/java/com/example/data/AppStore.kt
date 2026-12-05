package com.example.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Thread-safe local persistence for scanner state, diagnostics, settings,
 * and Android Keystore AES-GCM encrypted Telegram credentials.
 * Zero WebView / JavascriptInterface legacy overhead.
 */
class AppStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(STORE_PREFS, Context.MODE_PRIVATE)
    private val securePrefs: SharedPreferences =
        appContext.getSharedPreferences(SECURE_PREFS, Context.MODE_PRIVATE)

    fun isEngineEnabled(): Boolean {
        val v = prefs.getString(KEY_ENGINE_ENABLED, null)
        return v == null || v == "true"
    }

    fun setEngineEnabled(enabled: Boolean) {
        prefs.edit().putString(KEY_ENGINE_ENABLED, if (enabled) "true" else "false").apply()
    }

    fun isPaused(): Boolean = prefs.getString(KEY_ENGINE_PAUSED, "false") == "true"

    fun setPaused(paused: Boolean) {
        prefs.edit().putString(KEY_ENGINE_PAUSED, if (paused) "true" else "false").apply()
    }

    fun isFeedOutage(): Boolean = prefs.getString(KEY_FEED_OUTAGE, "false") == "true"

    fun setFeedOutage(outage: Boolean) {
        prefs.edit().putString(KEY_FEED_OUTAGE, if (outage) "true" else "false").apply()
    }

    /* ---------------- Service Boot Diagnostics ---------------- */

    fun svcLog(msg: String) {
        try {
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            val prev = prefs.getString(KEY_SVC_LOG, "") ?: ""
            val combined = if (prev.isEmpty()) "$stamp $msg" else "$prev\n$stamp $msg"
            val lines = combined.split("\n")
            val trimmed = lines.takeLast(MAX_SVC_LOG_LINES).joinToString("\n")
            prefs.edit().putString(KEY_SVC_LOG, trimmed).apply()
        } catch (_: Exception) {
        }
    }

    fun svcError(where: String, e: Throwable) {
        try {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val value = "$where: ${e.javaClass.simpleName}: ${e.message} @ $stamp"
            prefs.edit().putString(KEY_SVC_ERROR, value).apply()
            svcLog("ERROR $value")
        } catch (_: Exception) {
        }
    }

    fun svcClearError() {
        try {
            prefs.edit().remove(KEY_SVC_ERROR).apply()
        } catch (_: Exception) {
        }
    }

    fun getSvcError(): String = prefs.getString(KEY_SVC_ERROR, "") ?: ""

    fun getSvcLogLines(): List<String> {
        val raw = prefs.getString(KEY_SVC_LOG, "") ?: ""
        return if (raw.isBlank()) emptyList() else raw.split("\n").filter { it.isNotBlank() }
    }

    /* ---------------- Settings ---------------- */

    fun loadSettings(): ScannerSettings {
        val raw = prefs.getString(KEY_SETTINGS, "") ?: ""
        val j = try {
            if (raw.isNotEmpty()) JSONObject(raw) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
        val manualPdh = if (j.has("manualPdh") && !j.isNull("manualPdh")) j.optDouble("manualPdh") else null
        val manualPdl = if (j.has("manualPdl") && !j.isNull("manualPdl")) j.optDouble("manualPdl") else null
        val manualDayIdx = if (j.has("manualDayIdx") && !j.isNull("manualDayIdx")) j.optLong("manualDayIdx") else null
        return ScannerSettings(
            enabled = j.optBoolean("enabled", true),
            soundEnabled = j.optBoolean("soundEnabled", true),
            telegramEnabled = j.optBoolean("telegramEnabled", false),
            telegramAutoSubscribe = j.optBoolean("telegramAutoSubscribe", true),
            feedSource = FeedSource.fromCode(j.optString("feedSource", FeedSource.AUTO.code)),
            customFeedUrl = j.optString("customFeedUrl", ""),
            enableGoldPrime = j.optBoolean("enableGoldPrime", true),
            enableSessionOrb = j.optBoolean("enableSessionOrb", true),
            enableTrendPullback = j.optBoolean("enableTrendPullback", true),
            enableAsianSweep = j.optBoolean("enableAsianSweep", true),
            enableMeanReversion = j.optBoolean("enableMeanReversion", true),
            enableSmcSd = j.optBoolean("enableSmcSd", true),
            enableDawnSweep = j.optBoolean("enableDawnSweep", true),
            minQualityScore = j.optInt("minQualityScore", 0),
            brokerOffset = j.optDouble("brokerOffset", 0.0),
            serverOffsetHours = j.optInt("serverOffsetHours", 2),
            pollIntervalSec = j.optInt("pollIntervalSec", 2),
            minSweepAtrMult = j.optDouble("minSweepAtrMult", 0.0),
            maxSpread = j.optDouble("maxSpread", 0.0),
            primeOnly = j.optBoolean("primeOnly", false),
            manualPdh = manualPdh,
            manualPdl = manualPdl,
            manualDayIdx = manualDayIdx,
            telegramBotToken = secureGet(KEY_TG_TOKEN),
            telegramChatId = secureGet(KEY_TG_CHAT_ID)
        ).sanitized()
    }

    fun saveSettings(settings: ScannerSettings): ScannerSettings {
        val clean = settings.sanitized()
        try {
            val j = JSONObject().apply {
                put("enabled", clean.enabled)
                put("soundEnabled", clean.soundEnabled)
                put("telegramEnabled", clean.telegramEnabled)
                put("telegramAutoSubscribe", clean.telegramAutoSubscribe)
                put("feedSource", clean.feedSource.code)
                put("customFeedUrl", clean.customFeedUrl)
                put("enableGoldPrime", clean.enableGoldPrime)
                put("enableSessionOrb", clean.enableSessionOrb)
                put("enableTrendPullback", clean.enableTrendPullback)
                put("enableAsianSweep", clean.enableAsianSweep)
                put("enableMeanReversion", clean.enableMeanReversion)
                put("enableSmcSd", clean.enableSmcSd)
                put("enableDawnSweep", clean.enableDawnSweep)
                put("minQualityScore", clean.minQualityScore)
                put("brokerOffset", clean.brokerOffset)
                put("serverOffsetHours", clean.serverOffsetHours)
                put("pollIntervalSec", clean.pollIntervalSec)
                put("minSweepAtrMult", clean.minSweepAtrMult)
                put("maxSpread", clean.maxSpread)
                put("primeOnly", clean.primeOnly)
                if (clean.manualPdh != null) put("manualPdh", clean.manualPdh) else put("manualPdh", JSONObject.NULL)
                if (clean.manualPdl != null) put("manualPdl", clean.manualPdl) else put("manualPdl", JSONObject.NULL)
                if (clean.manualDayIdx != null) put("manualDayIdx", clean.manualDayIdx) else put("manualDayIdx", JSONObject.NULL)
            }
            prefs.edit().putString(KEY_SETTINGS, j.toString()).apply()
            setEngineEnabled(clean.enabled)
            secureSet(KEY_TG_TOKEN, clean.telegramBotToken)
            secureSet(KEY_TG_CHAT_ID, clean.telegramChatId)
        } catch (e: Exception) {
            Log.w(TAG, "saveSettings failed", e)
        }
        return clean
    }

    /* ---------------- Fetch Diagnostics ---------------- */

    fun saveFetchDiag(diag: FetchDiag) {
        try {
            val j = JSONObject().apply {
                put("at", diag.at)
                put("lastOkAt", diag.lastOkAt)
                put("status", diag.status)
                put("activeSourceLabel", diag.activeSourceLabel)
                put("error", diag.error)
                put("lastPrice", diag.lastPrice)
                put("ask", diag.ask)
                put("spread", diag.spread)
                put("closedCandles", diag.closedCandles)
                put("latestCandleT", diag.latestCandleT)
                put("bytesRead", diag.bytesRead)
                put("marketClosedWeekend", diag.marketClosedWeekend)
                put("staleQuote", diag.staleQuote)
            }
            prefs.edit().putString(KEY_FETCH_DIAG, j.toString()).apply()
        } catch (_: Exception) {
        }
    }

    fun loadFetchDiag(): FetchDiag {
        val raw = prefs.getString(KEY_FETCH_DIAG, "") ?: ""
        if (raw.isEmpty()) return FetchDiag()
        return try {
            val j = JSONObject(raw)
            FetchDiag(
                at = j.optLong("at", 0L),
                lastOkAt = j.optLong("lastOkAt", 0L),
                status = j.optInt("status", 0),
                activeSourceLabel = j.optString("activeSourceLabel", "—"),
                error = j.optString("error", ""),
                lastPrice = j.optDouble("lastPrice", 0.0),
                ask = j.optDouble("ask", 0.0),
                spread = j.optDouble("spread", 0.0),
                closedCandles = j.optInt("closedCandles", 0),
                latestCandleT = j.optLong("latestCandleT", 0L),
                bytesRead = j.optLong("bytesRead", 0L),
                marketClosedWeekend = j.optBoolean("marketClosedWeekend", false),
                staleQuote = j.optBoolean("staleQuote", false)
            )
        } catch (_: Exception) {
            FetchDiag()
        }
    }

    /* ---------------- Android Keystore AES-GCM ---------------- */

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        if (ks.containsAlias(KEY_ALIAS)) {
            val entry = ks.getEntry(KEY_ALIAS, null)
            if (entry is KeyStore.SecretKeyEntry) return entry.secretKey
        }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    fun secureSet(key: String, value: String?) {
        try {
            if (value.isNullOrEmpty()) {
                securePrefs.edit().remove(key).apply()
                return
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ct, 0, combined, iv.size, ct.size)
            securePrefs.edit()
                .putString(key, Base64.encodeToString(combined, Base64.NO_WRAP))
                .apply()
        } catch (e: Exception) {
            Log.w(TAG, "secureSet failed", e)
        }
    }

    fun secureGet(key: String): String {
        return try {
            val b64 = securePrefs.getString(key, null)
            if (b64.isNullOrEmpty()) return ""
            val combined = Base64.decode(b64, Base64.NO_WRAP)
            if (combined.size <= 12) return ""
            val iv = combined.copyOfRange(0, 12)
            val ct = combined.copyOfRange(12, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "secureGet failed", e)
            ""
        }
    }

    /* ---------------- Telegram Subscribers ---------------- */

    @Synchronized
    fun loadSubscribers(): List<TelegramSubscriber> {
        val raw = secureGet(KEY_TG_SUBSCRIBERS)
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("chatId", "").trim()
                    if (id.isEmpty()) continue
                    add(
                        TelegramSubscriber(
                            chatId = id,
                            displayName = o.optString("displayName", ""),
                            username = o.optString("username", ""),
                            chatType = o.optString("chatType", "private"),
                            subscribedAt = o.optLong("subscribedAt", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun saveSubscribers(list: List<TelegramSubscriber>) {
        try {
            val dedup = LinkedHashMap<String, TelegramSubscriber>()
            for (sub in list) {
                val id = sub.chatId.trim()
                if (id.isNotEmpty()) dedup[id] = sub.copy(chatId = id)
            }
            val arr = JSONArray()
            for (sub in dedup.values) {
                arr.put(
                    JSONObject().apply {
                        put("chatId", sub.chatId)
                        put("displayName", sub.displayName)
                        put("username", sub.username)
                        put("chatType", sub.chatType)
                        put("subscribedAt", sub.subscribedAt)
                    }
                )
            }
            secureSet(KEY_TG_SUBSCRIBERS, arr.toString())
        } catch (e: Exception) {
            Log.w(TAG, "saveSubscribers failed", e)
        }
    }

    @Synchronized
    fun addSubscriber(sub: TelegramSubscriber): Boolean {
        val current = loadSubscribers().toMutableList()
        val idx = current.indexOfFirst { it.chatId == sub.chatId }
        return if (idx >= 0) {
            current[idx] = sub.copy(subscribedAt = current[idx].subscribedAt)
            saveSubscribers(current)
            false
        } else {
            current.add(sub)
            saveSubscribers(current)
            true
        }
    }

    @Synchronized
    fun removeSubscribers(chatIds: Collection<String>): Boolean {
        if (chatIds.isEmpty()) return false
        val idSet = chatIds.toSet()
        val current = loadSubscribers()
        val filtered = current.filterNot { it.chatId in idSet }
        if (filtered.size == current.size) return false
        saveSubscribers(filtered)
        return true
    }

    fun getTelegramUpdateOffset(): Long = prefs.getLong(KEY_TG_UPDATE_OFFSET, 0L)

    fun setTelegramUpdateOffset(offset: Long) {
        prefs.edit().putLong(KEY_TG_UPDATE_OFFSET, offset).apply()
    }

    companion object {
        private const val TAG = "GoldSweepStore"
        private const val STORE_PREFS = "gs_store"
        private const val SECURE_PREFS = "gs_secure"
        private const val KEY_ALIAS = "goldsweepscanner_key_v2"
        private const val KEY_ENGINE_ENABLED = "engineEnabled"
        private const val KEY_ENGINE_PAUSED = "enginePaused"
        private const val KEY_FEED_OUTAGE = "gs_feed_outage"
        private const val KEY_SVC_LOG = "gs_svc_log"
        private const val KEY_SVC_ERROR = "gs_svc_error"
        private const val KEY_SETTINGS = "gs_settings"
        private const val KEY_FETCH_DIAG = "gs_fetchdiag"
        private const val KEY_TG_TOKEN = "tg_token"
        private const val KEY_TG_CHAT_ID = "tg_chatid"
        private const val KEY_TG_SUBSCRIBERS = "tg_subscribers"
        private const val KEY_TG_UPDATE_OFFSET = "tg_update_offset"
        private const val MAX_SVC_LOG_LINES = 16
    }
}
