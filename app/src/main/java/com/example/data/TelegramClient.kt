package com.example.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object TelegramClient {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    data class SyncResult(val ok: Boolean, val chatId: String? = null, val message: String)

    data class SendResult(
        val ok: Boolean,
        val message: String,
        val blockedByUser: Boolean = false
    )

    data class BroadcastResult(
        val sent: Int,
        val failed: Int,
        val blockedChatIds: List<String>
    )

    data class BotUpdatesResult(
        val ok: Boolean,
        val nextOffset: Long,
        val started: List<TelegramSubscriber> = emptyList(),
        val stoppedChatIds: List<String> = emptyList(),
        val statusRequestedChatIds: List<String> = emptyList(),
        val error: String = ""
    )

    fun sendHtml(token: String, chatId: String, html: String): SendResult {
        val cleanToken = token.trim()
        val cleanChat = chatId.trim()
        if (cleanToken.isEmpty() || cleanChat.isEmpty()) {
            return SendResult(false, "أدخل Bot Token و Chat ID أولاً.")
        }
        return try {
            val payload = JSONObject().apply {
                put("chat_id", cleanChat)
                put("text", html)
                put("parse_mode", "HTML")
                put("disable_web_page_preview", true)
            }.toString()
            val req = Request.Builder()
                .url("https://api.telegram.org/bot$cleanToken/sendMessage")
                .post(payload.toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val j = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
                if (resp.isSuccessful && j.optBoolean("ok", false)) {
                    SendResult(true, "وصلت رسالة الاختبار ✓")
                } else {
                    val desc = j.optString("description", "HTTP ${resp.code}")
                    val blocked = resp.code == 403 ||
                        desc.contains("blocked", ignoreCase = true) ||
                        desc.contains("deactivated", ignoreCase = true) ||
                        desc.contains("chat not found", ignoreCase = true)
                    SendResult(false, "فشل الإرسال: $desc", blockedByUser = blocked)
                }
            }
        } catch (e: Exception) {
            SendResult(false, "فشل الاتصال: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Broadcasts an HTML message to the owner's primaryChatId plus all active subscribers
     * (deduplicated). Respects Telegram's rate limit and reports any chat IDs that blocked the bot.
     */
    fun broadcastHtml(
        token: String,
        primaryChatId: String,
        subscribers: List<TelegramSubscriber>,
        includeSubscribers: Boolean,
        html: String
    ): BroadcastResult {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) return BroadcastResult(0, 0, emptyList())

        val targets = LinkedHashSet<String>()
        if (primaryChatId.isNotBlank()) targets.add(primaryChatId.trim())
        if (includeSubscribers) {
            for (sub in subscribers) {
                if (sub.chatId.isNotBlank()) targets.add(sub.chatId.trim())
            }
        }
        if (targets.isEmpty()) return BroadcastResult(0, 0, emptyList())

        var sent = 0
        var failed = 0
        val blocked = ArrayList<String>()
        var first = true
        for (chatId in targets) {
            if (!first) {
                try { Thread.sleep(45L) } catch (_: InterruptedException) { break }
            }
            first = false
            val res = sendHtml(cleanToken, chatId, html)
            if (res.ok) {
                sent++
            } else {
                failed++
                if (res.blockedByUser && chatId != primaryChatId.trim()) {
                    blocked.add(chatId)
                }
            }
        }
        return BroadcastResult(sent = sent, failed = failed, blockedChatIds = blocked)
    }

    /**
     * Polls Telegram getUpdates starting at [offset] to handle:
     *  - /start (and bot added to group/channel) -> subscribe
     *  - /stop (and user blocked/kicked bot) -> unsubscribe
     *  - /status -> request current XAUUSD & pattern status
     */
    fun pollBotUpdates(token: String, offset: Long): BotUpdatesResult {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) return BotUpdatesResult(false, offset, error = "EMPTY_TOKEN")
        return try {
            val url = buildString {
                append("https://api.telegram.org/bot").append(cleanToken).append("/getUpdates?limit=50&timeout=0")
                if (offset > 0L) append("&offset=").append(offset)
            }
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val j = JSONObject(raw)
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    return BotUpdatesResult(
                        ok = false,
                        nextOffset = offset,
                        error = j.optString("description", "HTTP ${resp.code}")
                    )
                }
                val arr = j.optJSONArray("result") ?: return BotUpdatesResult(true, offset)
                var maxId = offset - 1L
                val started = LinkedHashMap<String, TelegramSubscriber>()
                val stopped = LinkedHashSet<String>()
                val statusReq = LinkedHashSet<String>()

                for (i in 0 until arr.length()) {
                    val u = arr.optJSONObject(i) ?: continue
                    val uid = u.optLong("update_id", -1L)
                    if (uid > maxId) maxId = uid

                    val msg = u.optJSONObject("message")
                        ?: u.optJSONObject("channel_post")
                    if (msg != null) {
                        val chat = msg.optJSONObject("chat")
                        val text = msg.optString("text", "").trim()
                        if (chat != null && text.isNotEmpty()) {
                            val sub = chatToSubscriber(chat)
                            val cmd = text.substringBefore(' ').substringBefore('@').lowercase()
                            when (cmd) {
                                "/start", "/subscribe", "start" -> {
                                    stopped.remove(sub.chatId)
                                    started[sub.chatId] = sub
                                }
                                "/stop", "/unsubscribe" -> {
                                    started.remove(sub.chatId)
                                    stopped.add(sub.chatId)
                                }
                                "/status", "/price" -> {
                                    statusReq.add(sub.chatId)
                                }
                            }
                        }
                    }

                    val memberUpdate = u.optJSONObject("my_chat_member")
                    if (memberUpdate != null) {
                        val chat = memberUpdate.optJSONObject("chat")
                        val newStatus = memberUpdate.optJSONObject("new_chat_member")
                            ?.optString("status", "")
                            ?.lowercase()
                            .orEmpty()
                        if (chat != null) {
                            val sub = chatToSubscriber(chat)
                            when (newStatus) {
                                "kicked", "left" -> {
                                    started.remove(sub.chatId)
                                    stopped.add(sub.chatId)
                                }
                                "member", "administrator" -> {
                                    stopped.remove(sub.chatId)
                                    started[sub.chatId] = sub
                                }
                            }
                        }
                    }
                }
                val nextOffset = if (maxId >= offset) maxId + 1L else offset
                BotUpdatesResult(
                    ok = true,
                    nextOffset = nextOffset,
                    started = started.values.toList(),
                    stoppedChatIds = stopped.toList(),
                    statusRequestedChatIds = statusReq.toList()
                )
            }
        } catch (e: Exception) {
            BotUpdatesResult(false, offset, error = e.message ?: e.javaClass.simpleName)
        }
    }

    fun syncChatId(token: String): SyncResult {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            return SyncResult(false, message = "الصق Bot Token أولاً.")
        }
        return try {
            val botUsername = try {
                val meReq = Request.Builder()
                    .url("https://api.telegram.org/bot$cleanToken/getMe")
                    .get()
                    .build()
                client.newCall(meReq).execute().use { r ->
                    val j = JSONObject(r.body?.string().orEmpty())
                    j.optJSONObject("result")?.optString("username", "").orEmpty()
                }
            } catch (_: Exception) {
                ""
            }

            val updReq = Request.Builder()
                .url("https://api.telegram.org/bot$cleanToken/getUpdates?limit=50")
                .get()
                .build()
            client.newCall(updReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val updates = JSONObject(raw)
                if (!updates.optBoolean("ok", false)) {
                    return SyncResult(false, message = "التوكن غير صالح — تحقق منه وحاول مجدداً.")
                }
                val chat = extractLatestChat(updates.optJSONArray("result"))
                    ?: return SyncResult(
                        false,
                        message = "لا محادثة بعد: افتح تيليجرام، أرسل /start لبوتك، ثم زامِن مجدداً."
                    )
                val chatId = chat.opt("id")?.toString().orEmpty()
                if (chatId.isEmpty()) {
                    return SyncResult(false, message = "تعذّر استخراج Chat ID.")
                }
                val botSuffix = if (botUsername.isNotEmpty()) " · البوت: @$botUsername" else ""
                SyncResult(true, chatId = chatId, message = "تمت المزامنة ✓ Chat ID: $chatId$botSuffix")
            }
        } catch (e: Exception) {
            SyncResult(false, message = "فشلت المزامنة: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun chatToSubscriber(chat: JSONObject): TelegramSubscriber {
        val id = chat.opt("id")?.toString().orEmpty()
        val type = chat.optString("type", "private")
        val username = chat.optString("username", "")
        val title = chat.optString("title", "")
        val first = chat.optString("first_name", "")
        val last = chat.optString("last_name", "")
        val displayName = when {
            title.isNotBlank() -> title.trim()
            first.isNotBlank() || last.isNotBlank() -> "$first $last".trim()
            username.isNotBlank() -> "@$username"
            else -> id
        }
        return TelegramSubscriber(
            chatId = id,
            displayName = displayName,
            username = username,
            chatType = type,
            subscribedAt = System.currentTimeMillis()
        )
    }

    private fun extractLatestChat(updates: JSONArray?): JSONObject? {
        if (updates == null) return null
        var best: JSONObject? = null
        var bestId = Long.MIN_VALUE
        val keys = arrayOf(
            "message", "edited_message", "channel_post",
            "edited_channel_post", "my_chat_member", "chat_member"
        )
        for (i in 0 until updates.length()) {
            val u = updates.optJSONObject(i) ?: continue
            val uid = u.optLong("update_id", 0L)
            var found: JSONObject? = null
            for (k in keys) {
                val m = u.optJSONObject(k)
                if (m?.optJSONObject("chat") != null) {
                    found = m.optJSONObject("chat")
                    break
                }
            }
            if (found == null) {
                found = u.optJSONObject("callback_query")
                    ?.optJSONObject("message")
                    ?.optJSONObject("chat")
            }
            if (found != null && uid >= bestId) {
                bestId = uid
                best = found
            }
        }
        return best
    }
}
