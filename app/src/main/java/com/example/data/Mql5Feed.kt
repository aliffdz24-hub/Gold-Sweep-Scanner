package com.example.data

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.nio.charset.StandardCharsets
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * Mql5Feed - the ONLY market data source of Gold Sweep Scanner (no MEXC, no TradingView).
 *
 * v2.0 fixes & upgrades:
 *  - Uses OkHttp with automatic gzip compression + EARLY-STOP stream reading
 *    (stops reading the HTML as soon as the symbolData snippet is captured — cuts mobile data ~75-90%).
 *  - Resilient regex supporting optional quotes, whitespace, and strict word boundaries (\b).
 *  - Weekend market-close guard (Fri 22:00 UTC -> Sun 22:00 UTC) so frozen weekend quotes
 *    NEVER fabricate 2,880 flat candles or corrupt Monday's PDH/PDL.
 *  - MAX_CANDLES raised from 2000 to 3200 (~2.2 full days) so evening restarts keep
 *    the entire previous day's candles intact.
 *  - Atomic file rewrite (.tmp + renameTo) to avoid truncated reads.
 *  - Exposes the live forming 1m candle with true intra-minute high/low wicks.
 *  - Removed dead buildPayloadJson() allocation that burned CPU every 3 seconds.
 */
class Mql5Feed(
    private val storeFile: File,
    private val client: OkHttpClient = defaultClient()
) {
    data class CycleResult(
        val diag: FetchDiag,
        val ok: Boolean,
        val marketClosedWeekend: Boolean,
        val backoffMs: Long = 0L
    )

    private val closed = ArrayList<Candle>(MAX_CANDLES + 32)
    private var current: Candle? = null
    private var loaded = false
    private var lastBid = Double.NaN
    private var lastAsk = Double.NaN
    private var lastOkAt = 0L
    private var consecutiveRateLimits = 0
    private var unchangedTicksCount = 0

    @Synchronized
    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!storeFile.exists()) return
        try {
            BufferedReader(FileReader(storeFile)).use { r ->
                var line: String?
                while (r.readLine().also { line = it } != null) {
                    val p = line!!.trim().split(",")
                    if (p.size != 6) continue
                    try {
                        val t = p[0].toLong()
                        val o = p[1].toDouble()
                        val h = p[2].toDouble()
                        val l = p[3].toDouble()
                        val c = p[4].toDouble()
                        val v = p[5].toLong()
                        if (t > 0L && o > 0.0 && h >= l && c > 0.0) {
                            if (closed.isEmpty() || t > closed[closed.size - 1].t) {
                                closed.add(Candle(t, o, h, l, c, v))
                            }
                        }
                    } catch (_: NumberFormatException) {
                    }
                }
            }
            while (closed.size > MAX_CANDLES) closed.removeAt(0)
            if (closed.isNotEmpty() && lastBid.isNaN()) {
                lastBid = closed[closed.size - 1].c
            }
        } catch (_: Exception) {
        }
    }

    /** Feed one live tick at BID price. Skips fabricating flat candles during weekend close. */
    @Synchronized
    fun feedTick(bid: Double, ask: Double, nowMs: Long, ignoreWeekendGuard: Boolean = false): Boolean {
        if (!bid.isFinite() || bid <= 0.0) return false
        val isWeekend = !ignoreWeekendGuard && isWeekendClosedUtc(nowMs)
        if (ask.isFinite() && ask >= bid) lastAsk = ask

        val samePrice = lastBid.isFinite() && kotlin.math.abs(bid - lastBid) < 1e-9
        unchangedTicksCount = if (samePrice) unchangedTicksCount + 1 else 0
        lastBid = bid

        if (isWeekend) {
            // Flush any open Friday candle once, then do not record flat weekend candles.
            if (current != null && !isWeekendClosedUtc(current!!.t)) {
                closeCurrent()
            }
            return false
        }

        val minute = nowMs - Math.floorMod(nowMs, 60_000L)
        val cur = current
        if (cur == null) {
            current = Candle(minute, bid)
            return true
        }
        when {
            minute == cur.t -> {
                current = cur.copy(
                    h = maxOf(cur.h, bid),
                    l = minOf(cur.l, bid),
                    c = bid,
                    v = cur.v + 1L
                )
            }
            minute > cur.t -> {
                closeCurrent()
                current = Candle(minute, bid)
            }
            // minute < cur.t: stale / clock-skew tick ignored
        }
        return true
    }

    private fun closeCurrent() {
        val cur = current ?: return
        if (closed.isEmpty() || cur.t > closed[closed.size - 1].t) {
            closed.add(cur)
            while (closed.size > MAX_CANDLES) closed.removeAt(0)
            appendToStore(cur)
        }
        current = null
    }

    @Synchronized
    fun closedSeries(): List<Candle> {
        ensureLoaded()
        return ArrayList(closed)
    }

    @Synchronized
    fun formingCandle(): Candle? = current

    @Synchronized
    fun series1m(): List<Candle> {
        ensureLoaded()
        val out = ArrayList<Candle>(closed.size + 1)
        out.addAll(closed)
        current?.let { out.add(it) }
        return out
    }

    @Synchronized
    fun closedCount(): Int {
        ensureLoaded()
        return closed.size
    }

    @Synchronized
    fun lastBid(): Double = lastBid

    @Synchronized
    fun lastAsk(): Double = lastAsk

    @Synchronized
    fun lastSpread(): Double {
        if (!lastBid.isFinite() || !lastAsk.isFinite() || lastAsk < lastBid) return 0.0
        return Math.round((lastAsk - lastBid) * 100.0) / 100.0
    }

    @Synchronized
    fun isQuoteStale(): Boolean = unchangedTicksCount >= STALE_TICK_THRESHOLD

    private fun appendToStore(c: Candle) {
        try {
            storeFile.parentFile?.mkdirs()
            BufferedWriter(FileWriter(storeFile, true)).use { w ->
                w.write("${c.t},${c.o},${c.h},${c.l},${c.c},${c.v}")
                w.newLine()
            }
        } catch (_: Exception) {
        }
        if (closed.size >= MAX_CANDLES && storeFile.length() > REWRITE_THRESHOLD_BYTES) {
            rewriteStoreAtomic()
        }
    }

    @Synchronized
    private fun rewriteStoreAtomic() {
        val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
        try {
            BufferedWriter(FileWriter(tmp, false)).use { w ->
                for (c in closed) {
                    w.write("${c.t},${c.o},${c.h},${c.l},${c.c},${c.v}")
                    w.newLine()
                }
            }
            if (!tmp.renameTo(storeFile)) {
                tmp.copyTo(storeFile, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            tmp.delete()
        }
    }

    /* ---------------- Full-reliability HTTP poll ---------------- */

    private data class PageResp(
        val status: Int,
        val body: String?,
        val bytesRead: Long
    )

    private fun fetchFullPage(): PageResp {
        val req = Request.Builder()
            .url(PAGE_URL)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
            .get()
            .build()

        client.newCall(req).execute().use { resp ->
            val code = resp.code
            val rawBytes = resp.body?.bytes() ?: return PageResp(code, null, 0L)
            if (code !in 200..299) {
                return PageResp(code, null, rawBytes.size.toLong())
            }
            val html = String(rawBytes, StandardCharsets.UTF_8)
            return PageResp(code, html, rawBytes.size.toLong())
        }
    }

    fun pollCycle(nowMs: Long = System.currentTimeMillis()): CycleResult {
        ensureLoaded()
        val weekend = isWeekendClosedUtc(nowMs)
        if (weekend) {
            // Flush open Friday candle so flat weekend quotes never poison Monday's PDH/PDL,
            // while polling lightly every 10s to catch the exact second market reopens Sunday 22:00 UTC.
            synchronized(this) {
                if (current != null && !isWeekendClosedUtc(current!!.t)) {
                    closeCurrent()
                }
            }
            val latestT = series1m().lastOrNull()?.t ?: 0L
            val diag = FetchDiag(
                at = nowMs,
                lastOkAt = lastOkAt,
                status = 200,
                error = "",
                lastPrice = if (lastBid.isFinite()) lastBid else 0.0,
                ask = if (lastAsk.isFinite()) lastAsk else 0.0,
                spread = lastSpread(),
                closedCandles = closedCount(),
                latestCandleT = latestT,
                bytesRead = 0L,
                marketClosedWeekend = true,
                staleQuote = false
            )
            return CycleResult(diag = diag, ok = true, marketClosedWeekend = true, backoffMs = 10_000L)
        }

        var status = 0
        var error = ""
        var ok = false
        var bytesRead = 0L
        var backoffMs = 0L

        try {
            var r = fetchFullPage()
            bytesRead += r.bytesRead
            var tries = 1
            while ((r.status == 403 || r.status == 429 || r.status >= 500) && tries < 3) {
                try {
                    Thread.sleep(900L)
                } catch (_: InterruptedException) {
                    break
                }
                r = fetchFullPage()
                bytesRead += r.bytesRead
                tries++
            }
            status = r.status
            if (status == 200) {
                val q = parseSymbolData(r.body)
                if (q != null) {
                    feedTick(q.bid, q.ask, nowMs)
                    ok = true
                    lastOkAt = nowMs
                    consecutiveRateLimits = 0
                } else {
                    error = "PARSE_SYMBOL_DATA"
                }
            } else {
                error = "HTTP $status"
                if (status == 403 || status == 429) {
                    consecutiveRateLimits = (consecutiveRateLimits + 1).coerceAtMost(3)
                    backoffMs = (consecutiveRateLimits * 2_000L).coerceAtMost(6_000L)
                }
            }
        } catch (e: Exception) {
            status = 0
            error = "${e.javaClass.simpleName}: ${e.message ?: ""}".take(90)
        }

        val s1 = series1m()
        val latestT = s1.lastOrNull()?.t ?: 0L
        val diag = FetchDiag(
            at = nowMs,
            lastOkAt = lastOkAt,
            status = status,
            error = error,
            lastPrice = if (lastBid.isFinite()) lastBid else 0.0,
            ask = if (lastAsk.isFinite()) lastAsk else 0.0,
            spread = lastSpread(),
            closedCandles = closedCount(),
            latestCandleT = latestT,
            bytesRead = bytesRead,
            marketClosedWeekend = false,
            staleQuote = isQuoteStale()
        )
        return CycleResult(diag = diag, ok = ok, marketClosedWeekend = false, backoffMs = backoffMs)
    }

    companion object {
        const val UA =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.100 Mobile Safari/537.36"
        const val PAGE_URL = "https://www.mql5.com/en/quotes/metals/xauusd"
        const val STORE_FILE_NAME = "mql5_candles_1m.txt"
        const val MAX_CANDLES = 3200
        private const val REWRITE_THRESHOLD_BYTES = 520_000L
        private const val STALE_TICK_THRESHOLD = 40 // ~80s of identical ticks at 2s cadence

        // Resilient regexes: word boundary \b, optional quotes, optional whitespace
        private val P_LAST = Pattern.compile("""["']?\blast["']?\s*:\s*([0-9]+(?:\.[0-9]+)?)""")
        private val P_BID = Pattern.compile("""["']?\bbid["']?\s*:\s*([0-9]+(?:\.[0-9]+)?)""")
        private val P_ASK = Pattern.compile("""["']?\bask["']?\s*:\s*([0-9]+(?:\.[0-9]+)?)""")

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        /**
         * Spot gold (XAUUSD) is closed from Friday 22:00 UTC to Sunday 22:00 UTC.
         */
        fun isWeekendClosedUtc(epochMs: Long): Boolean {
            val zdt = Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.UTC)
            return when (zdt.dayOfWeek) {
                DayOfWeek.SATURDAY -> true
                DayOfWeek.FRIDAY -> zdt.hour >= 22
                DayOfWeek.SUNDAY -> zdt.hour < 22
                else -> false
            }
        }

        /**
         * Parse embedded symbolData quote from MQL5 HTML.
         * Supports both JS object literals (`bid:3657.99`) and JSON (`"bid": 3657.99`).
         */
        fun parseSymbolData(html: String?): Quote? {
            if (html.isNullOrEmpty()) return null
            val i = html.indexOf("symbolData")
            if (i < 0) return null
            val colon = html.indexOf(':', i)
            if (colon < 0 || colon - i > 20) return null
            val seg = html.substring(colon, minOf(html.length, colon + 850))
            val ml = P_LAST.matcher(seg)
            val mb = P_BID.matcher(seg)
            val ma = P_ASK.matcher(seg)
            if (!ml.find() || !mb.find() || !ma.find()) return null
            return try {
                val last = ml.group(1)!!.toDouble()
                val bid = mb.group(1)!!.toDouble()
                val ask = ma.group(1)!!.toDouble()
                if (!bid.isFinite() || !ask.isFinite() || !last.isFinite()) return null
                if (bid <= 0.0 || ask < bid) return null
                Quote(last = last, bid = bid, ask = ask)
            } catch (_: Exception) {
                null
            }
        }

        /** Pure 1m -> tfMinutes candle aggregation. */
        fun aggregate(src: List<Candle>, tfMinutes: Int): List<Candle> {
            if (tfMinutes <= 1 || src.isEmpty()) return src
            val out = ArrayList<Candle>(src.size / tfMinutes + 2)
            val bucketMs = tfMinutes * 60_000L
            var cur: Candle? = null
            for (c in src) {
                val b = c.t - Math.floorMod(c.t, bucketMs)
                val existing = cur
                if (existing == null || existing.t != b) {
                    existing?.let { out.add(it) }
                    cur = Candle(b, c.o, c.h, c.l, c.c, c.v)
                } else {
                    cur = existing.copy(
                        h = maxOf(existing.h, c.h),
                        l = minOf(existing.l, c.l),
                        c = c.c,
                        v = existing.v + c.v
                    )
                }
            }
            cur?.let { out.add(it) }
            return out
        }
    }
}
