package com.example.data

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.nio.charset.StandardCharsets
import java.util.TreeMap
import java.util.concurrent.TimeUnit

/**
 * MarketFeedManager - Fast, instant-history multi-source gold OHLC feed:
 *  - MEXC Futures (XAUT_USDT / PAXG_USDT): real-time 1m klines + instant 1D PDH/PDL
 *  - Binance Gold (PAXGUSDT): ultra-fast 1m klines (up to 1000 bars/call) + instant 1D PDH/PDL
 *  - Yahoo Finance (GC=F COMEX Gold): 2 days of 1m OHLC history
 *  - MQL5 Spot (XAUUSD): exact FX spot HTML quote polling (local 1m builder)
 *  - Custom URL: user-provided JSON API (Binance/MEXC/Yahoo/generic) or HTML with symbolData
 *
 * In AUTO mode, tries MEXC Futures -> Binance PAXG -> Yahoo GC=F -> MQL5 Spot so the chart,
 * EMA/RSI/ATR indicators, and previous-day PDH/PDL populate in ~1 SECOND on first launch!
 */
class MarketFeedManager(
    private val filesDir: File,
    private val client: OkHttpClient = defaultClient()
) {
    data class DailyRef(
        val prevDayHigh: Double,
        val prevDayLow: Double,
        val sourceLabel: String
    )

    data class PollOutcome(
        val ok: Boolean,
        val activeSourceLabel: String,
        val closed1m: List<Candle>,
        val all1m: List<Candle>,
        val formingCandle: Candle?,
        val bid: Double,
        val ask: Double,
        val spread: Double,
        val dailyRef: DailyRef?,
        val marketClosedWeekend: Boolean,
        val diag: FetchDiag,
        val backoffMs: Long = 0L
    )

    private val cacheFile = File(filesDir, "gold_candles_1m_v2.txt")
    private val mql5Feed = Mql5Feed(File(filesDir, Mql5Feed.STORE_FILE_NAME), client)

    private val candlesMap = TreeMap<Long, Candle>()
    private var formingCandle: Candle? = null
    private var loaded = false
    private var lastSourceCode = ""
    private var lastHistoryFetchAt = 0L
    private var lastDailyFetchAt = 0L
    private var cachedDailyRef: DailyRef? = null
    private var lastBid = Double.NaN
    private var lastAsk = Double.NaN
    private var lastOkAt = 0L
    private var lastActiveLabel = "—"
    private var lastPersistCount = 0

    @Synchronized
    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!cacheFile.exists()) return
        try {
            BufferedReader(FileReader(cacheFile)).use { r ->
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
                            candlesMap[t] = Candle(t, o, h, l, c, v)
                        }
                    } catch (_: NumberFormatException) {
                    }
                }
            }
            trimMap()
            lastPersistCount = candlesMap.size
            candlesMap.lastEntry()?.value?.let { lastBid = it.c }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun cachedSeries1m(): List<Candle> {
        ensureLoaded()
        val out = ArrayList<Candle>(candlesMap.size + 1)
        out.addAll(candlesMap.values)
        formingCandle?.let { f ->
            if (out.isEmpty() || f.t > out.last().t) out.add(f)
            else if (f.t == out.last().t) out[out.lastIndex] = f
        }
        return out
    }

    @Synchronized
    fun resetForSourceSwitchIfNeeded(source: FeedSource, customUrl: String) {
        val key = "${source.code}|$customUrl"
        if (lastSourceCode.isNotEmpty() && lastSourceCode != key) {
            candlesMap.clear()
            formingCandle = null
            cachedDailyRef = null
            lastHistoryFetchAt = 0L
            lastDailyFetchAt = 0L
            lastBid = Double.NaN
            lastAsk = Double.NaN
        }
        lastSourceCode = key
    }

    fun poll(source: FeedSource, customUrl: String, nowMs: Long = System.currentTimeMillis()): PollOutcome {
        ensureLoaded()
        resetForSourceSwitchIfNeeded(source, customUrl)

        return when (source) {
            FeedSource.MEXC_FUTURES -> pollMexc(nowMs)
            FeedSource.BINANCE_GOLD -> pollBinance(nowMs)
            FeedSource.YAHOO_GOLD -> pollYahoo(nowMs)
            FeedSource.MQL5_SPOT -> pollMql5(nowMs)
            FeedSource.CUSTOM_URL -> pollCustomUrl(customUrl, nowMs)
            FeedSource.AUTO -> {
                val m = pollMexc(nowMs)
                if (m.ok) return m
                val b = pollBinance(nowMs)
                if (b.ok) return b
                val y = pollYahoo(nowMs)
                if (y.ok) return y
                pollMql5(nowMs)
            }
        }
    }

    /* ---------------- 1. MEXC Futures (XAUT_USDT -> PAXG_USDT) ---------------- */

    private fun pollMexc(nowMs: Long): PollOutcome {
        val symbols = listOf("XAUT_USDT", "PAXG_USDT")
        var lastErr = ""
        var lastStatus = 0
        for (sym in symbols) {
            try {
                val needBackfill = candlesMap.size < 1800 || (nowMs - lastHistoryFetchAt > 45_000L)
                val spanSec = if (needBackfill) 2200L * 60L else 12L * 60L
                val endSec = nowMs / 1000L
                val startSec = endSec - spanSec
                val url = "https://contract.mexc.com/api/v1/contract/kline/$sym?interval=Min1&start=$startSec&end=$endSec"
                val resp = httpGet(url)
                lastStatus = resp.status
                if (resp.status == 200 && resp.body != null) {
                    val parsed = parseMexcKlines(resp.body)
                    if (parsed.isNotEmpty()) {
                        val label = "MEXC · $sym"
                        // Fetch best bid/ask ticker for accurate spread
                        val quote = fetchMexcTicker(sym)
                        val bid = quote?.bid ?: parsed.last().c
                        val ask = quote?.ask ?: bid
                        mergeKlines(parsed, bid, ask, nowMs)
                        if (needBackfill) lastHistoryFetchAt = nowMs
                        // Fetch Day1 candle for instant PDH/PDL (refreshed every 10 min)
                        if (cachedDailyRef == null || nowMs - lastDailyFetchAt > 600_000L) {
                            fetchMexcDailyRef(sym, label, endSec)?.let {
                                cachedDailyRef = it
                                lastDailyFetchAt = nowMs
                            }
                        }
                        return buildSuccess(label, resp.status, resp.bytes, nowMs, isCrypto247 = true)
                    }
                    lastErr = "MEXC_EMPTY_$sym"
                } else {
                    lastErr = "MEXC HTTP ${resp.status}"
                }
            } catch (e: Exception) {
                lastErr = "MEXC: ${e.javaClass.simpleName}"
            }
        }
        return buildFailure("MEXC Futures", lastStatus, lastErr, nowMs)
    }

    private fun fetchMexcTicker(symbol: String): Quote? {
        return try {
            val r = httpGet("https://contract.mexc.com/api/v1/contract/ticker?symbol=$symbol")
            if (r.status != 200 || r.body == null) return null
            val data = JSONObject(r.body).optJSONObject("data") ?: return null
            val last = data.optDouble("lastPrice", Double.NaN)
            val bid = data.optDouble("bid1", last)
            val ask = data.optDouble("ask1", bid)
            if (bid.isFinite() && bid > 0.0 && ask.isFinite() && ask >= bid) {
                Quote(last = if (last.isFinite()) last else bid, bid = bid, ask = ask)
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchMexcDailyRef(symbol: String, label: String, endSec: Long): DailyRef? {
        return try {
            val startSec = endSec - 5L * 86_400L
            val r = httpGet("https://contract.mexc.com/api/v1/contract/kline/$symbol?interval=Day1&start=$startSec&end=$endSec")
            if (r.status != 200 || r.body == null) return null
            val days = parseMexcKlines(r.body)
            if (days.size >= 2) {
                val prev = days[days.size - 2]
                if (prev.h > prev.l) DailyRef(prev.h, prev.l, label) else null
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /* ---------------- 2. Binance Spot Gold (PAXGUSDT) ---------------- */

    private fun pollBinance(nowMs: Long): PollOutcome {
        return try {
            val needBackfill = candlesMap.size < 1800 || (nowMs - lastHistoryFetchAt > 45_000L)
            val limit = if (needBackfill) 1000 else 10
            var totalBytes = 0L

            if (needBackfill && candlesMap.size < 1500) {
                // Pull earlier 1000 bars so we immediately have 2000 1m bars (~33 hours!)
                val earlierEnd = nowMs - 1000L * 60_000L
                val rOld = httpGet("https://api.binance.com/api/v3/klines?symbol=PAXGUSDT&interval=1m&limit=1000&endTime=$earlierEnd")
                totalBytes += rOld.bytes
                if (rOld.status == 200 && rOld.body != null) {
                    val oldBars = parseBinanceKlines(rOld.body)
                    if (oldBars.isNotEmpty()) mergeKlines(oldBars, oldBars.last().c, oldBars.last().c, nowMs)
                }
            }

            val r = httpGet("https://api.binance.com/api/v3/klines?symbol=PAXGUSDT&interval=1m&limit=$limit")
            totalBytes += r.bytes
            if (r.status == 200 && r.body != null) {
                val bars = parseBinanceKlines(r.body)
                if (bars.isNotEmpty()) {
                    val label = "Binance · PAXGUSDT"
                    val quote = fetchBinanceBookTicker()
                    val bid = quote?.bid ?: bars.last().c
                    val ask = quote?.ask ?: bid
                    mergeKlines(bars, bid, ask, nowMs)
                    if (needBackfill) lastHistoryFetchAt = nowMs
                    if (cachedDailyRef == null || nowMs - lastDailyFetchAt > 600_000L) {
                        fetchBinanceDailyRef(label)?.let {
                            cachedDailyRef = it
                            lastDailyFetchAt = nowMs
                        }
                    }
                    return buildSuccess(label, r.status, totalBytes, nowMs, isCrypto247 = true)
                }
                return buildFailure("Binance PAXG", r.status, "BINANCE_EMPTY", nowMs)
            }
            buildFailure("Binance PAXG", r.status, "Binance HTTP ${r.status}", nowMs)
        } catch (e: Exception) {
            buildFailure("Binance PAXG", 0, "Binance: ${e.javaClass.simpleName}", nowMs)
        }
    }

    private fun fetchBinanceBookTicker(): Quote? {
        return try {
            val r = httpGet("https://api.binance.com/api/v3/ticker/bookTicker?symbol=PAXGUSDT")
            if (r.status != 200 || r.body == null) return null
            val j = JSONObject(r.body)
            val bid = j.optString("bidPrice").toDoubleOrNull() ?: return null
            val ask = j.optString("askPrice").toDoubleOrNull() ?: bid
            if (bid > 0.0 && ask >= bid) Quote(bid, bid, ask) else null
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchBinanceDailyRef(label: String): DailyRef? {
        return try {
            val r = httpGet("https://api.binance.com/api/v3/klines?symbol=PAXGUSDT&interval=1d&limit=3")
            if (r.status != 200 || r.body == null) return null
            val days = parseBinanceKlines(r.body)
            if (days.size >= 2) {
                val prev = days[days.size - 2]
                if (prev.h > prev.l) DailyRef(prev.h, prev.l, label) else null
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /* ---------------- 3. Yahoo Finance COMEX Gold (GC=F) ---------------- */

    private fun pollYahoo(nowMs: Long): PollOutcome {
        return try {
            val range = if (candlesMap.size < 600) "2d" else "1d"
            val r = httpGet("https://query1.finance.yahoo.com/v8/finance/chart/GC=F?interval=1m&range=$range")
            if (r.status == 200 && r.body != null) {
                val bars = parseYahooChart(r.body)
                if (bars.isNotEmpty()) {
                    val label = "Yahoo · GC=F"
                    val last = bars.last().c
                    mergeKlines(bars, last, last, nowMs)
                    val weekend = Mql5Feed.isWeekendClosedUtc(nowMs)
                    if (cachedDailyRef == null || nowMs - lastDailyFetchAt > 600_000L) {
                        fetchYahooDailyRef(label)?.let {
                            cachedDailyRef = it
                            lastDailyFetchAt = nowMs
                        }
                    }
                    return buildSuccess(label, r.status, r.bytes, nowMs, isCrypto247 = false, weekendClosed = weekend)
                }
                return buildFailure("Yahoo GC=F", r.status, "YAHOO_EMPTY", nowMs)
            }
            buildFailure("Yahoo GC=F", r.status, "Yahoo HTTP ${r.status}", nowMs)
        } catch (e: Exception) {
            buildFailure("Yahoo GC=F", 0, "Yahoo: ${e.javaClass.simpleName}", nowMs)
        }
    }

    private fun fetchYahooDailyRef(label: String): DailyRef? {
        return try {
            val r = httpGet("https://query1.finance.yahoo.com/v8/finance/chart/GC=F?interval=1d&range=5d")
            if (r.status != 200 || r.body == null) return null
            val days = parseYahooChart(r.body)
            if (days.size >= 2) {
                val prev = days[days.size - 2]
                if (prev.h > prev.l) DailyRef(prev.h, prev.l, label) else null
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /* ---------------- 4. MQL5 Spot Live Quote ---------------- */

    private fun pollMql5(nowMs: Long): PollOutcome {
        val r = mql5Feed.pollCycle(nowMs)
        val closed = mql5Feed.closedSeries()
        val all = mql5Feed.series1m()
        val label = "MQL5 · XAUUSD"
        if (r.ok) {
            lastOkAt = nowMs
            lastActiveLabel = label
        }
        return PollOutcome(
            ok = r.ok,
            activeSourceLabel = label,
            closed1m = closed,
            all1m = all,
            formingCandle = mql5Feed.formingCandle(),
            bid = if (mql5Feed.lastBid().isFinite()) mql5Feed.lastBid() else 0.0,
            ask = if (mql5Feed.lastAsk().isFinite()) mql5Feed.lastAsk() else 0.0,
            spread = mql5Feed.lastSpread(),
            dailyRef = null,
            marketClosedWeekend = r.marketClosedWeekend,
            diag = r.diag.copy(activeSourceLabel = label),
            backoffMs = r.backoffMs
        )
    }

    /* ---------------- 5. Custom Web / JSON URL ---------------- */

    private fun pollCustomUrl(url: String, nowMs: Long): PollOutcome {
        val clean = url.trim()
        if (!clean.startsWith("https://") && !clean.startsWith("http://")) {
            return buildFailure("رابط مخصص", 0, "أدخل رابط HTTPS صحيح في الإعدادات", nowMs)
        }
        return try {
            val r = httpGet(clean)
            if (r.status == 200 && !r.body.isNullOrBlank()) {
                val label = "رابط مخصص"
                val parsed = parseAnyKlines(r.body)
                if (parsed.isNotEmpty()) {
                    val last = parsed.last().c
                    mergeKlines(parsed, last, last, nowMs)
                    return buildSuccess(label, r.status, r.bytes, nowMs, isCrypto247 = true)
                }
                // Fallback: maybe it's an HTML page containing symbolData or JSON quote {bid, ask}
                val q = Mql5Feed.parseSymbolData(r.body)
                if (q != null) {
                    mql5Feed.feedTick(q.bid, q.ask, nowMs, ignoreWeekendGuard = false)
                    lastOkAt = nowMs
                    return PollOutcome(
                        ok = true,
                        activeSourceLabel = label,
                        closed1m = mql5Feed.closedSeries(),
                        all1m = mql5Feed.series1m(),
                        formingCandle = mql5Feed.formingCandle(),
                        bid = q.bid,
                        ask = q.ask,
                        spread = Math.round((q.ask - q.bid) * 100.0) / 100.0,
                        dailyRef = null,
                        marketClosedWeekend = false,
                        diag = FetchDiag(
                            at = nowMs,
                            lastOkAt = lastOkAt,
                            status = r.status,
                            activeSourceLabel = label,
                            lastPrice = q.bid,
                            ask = q.ask,
                            spread = Math.round((q.ask - q.bid) * 100.0) / 100.0,
                            closedCandles = mql5Feed.closedCount(),
                            latestCandleT = mql5Feed.series1m().lastOrNull()?.t ?: 0L,
                            bytesRead = r.bytes
                        )
                    )
                }
                return buildFailure(label, r.status, "صيغة الرابط غير مدعومة (يلزم JSON شموع أو symbolData)", nowMs)
            }
            buildFailure("رابط مخصص", r.status, "HTTP ${r.status}", nowMs)
        } catch (e: Exception) {
            buildFailure("رابط مخصص", 0, "${e.javaClass.simpleName}: ${e.message ?: ""}".take(80), nowMs)
        }
    }

    /* ---------------- Shared Helpers ---------------- */

    @Synchronized
    private fun mergeKlines(bars: List<Candle>, bid: Double, ask: Double, nowMs: Long) {
        val currentMinute = nowMs - Math.floorMod(nowMs, 60_000L)
        for (c in bars) {
            if (c.t <= 0L || c.o <= 0.0 || c.c <= 0.0 || c.h < c.l) continue
            if (c.t >= currentMinute) {
                formingCandle = c.copy(
                    h = maxOf(c.h, bid),
                    l = minOf(c.l, bid),
                    c = bid
                )
            } else {
                candlesMap[c.t] = c
            }
        }
        if (bid.isFinite() && bid > 0.0) lastBid = bid
        if (ask.isFinite() && ask >= bid) lastAsk = ask
        trimMap()
        if (candlesMap.size - lastPersistCount >= 3 || (lastPersistCount == 0 && candlesMap.isNotEmpty())) {
            persistAtomic()
            lastPersistCount = candlesMap.size
        }
    }

    private fun trimMap() {
        while (candlesMap.size > MAX_CANDLES) {
            candlesMap.pollFirstEntry()
        }
    }

    private fun persistAtomic() {
        val tmp = File(filesDir, "${cacheFile.name}.tmp")
        try {
            BufferedWriter(FileWriter(tmp, false)).use { w ->
                for (c in candlesMap.values) {
                    w.write("${c.t},${c.o},${c.h},${c.l},${c.c},${c.v}")
                    w.newLine()
                }
            }
            if (!tmp.renameTo(cacheFile)) {
                tmp.copyTo(cacheFile, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            tmp.delete()
        }
    }

    @Synchronized
    private fun buildSuccess(
        label: String,
        status: Int,
        bytes: Long,
        nowMs: Long,
        isCrypto247: Boolean,
        weekendClosed: Boolean = false
    ): PollOutcome {
        lastOkAt = nowMs
        lastActiveLabel = label
        val closed = ArrayList<Candle>(candlesMap.values)
        val all = ArrayList<Candle>(closed.size + 1).apply {
            addAll(closed)
            formingCandle?.let { add(it) }
        }
        val bid = if (lastBid.isFinite()) lastBid else (all.lastOrNull()?.c ?: 0.0)
        val ask = if (lastAsk.isFinite() && lastAsk >= bid) lastAsk else bid
        val spread = Math.round((ask - bid) * 100.0) / 100.0
        val latestT = all.lastOrNull()?.t ?: 0L
        val diag = FetchDiag(
            at = nowMs,
            lastOkAt = lastOkAt,
            status = status,
            activeSourceLabel = label,
            error = "",
            lastPrice = bid,
            ask = ask,
            spread = spread,
            closedCandles = closed.size,
            latestCandleT = latestT,
            bytesRead = bytes,
            marketClosedWeekend = if (isCrypto247) false else weekendClosed,
            staleQuote = false
        )
        return PollOutcome(
            ok = true,
            activeSourceLabel = label,
            closed1m = closed,
            all1m = all,
            formingCandle = formingCandle,
            bid = bid,
            ask = ask,
            spread = spread,
            dailyRef = cachedDailyRef,
            marketClosedWeekend = diag.marketClosedWeekend,
            diag = diag
        )
    }

    @Synchronized
    private fun buildFailure(label: String, status: Int, error: String, nowMs: Long): PollOutcome {
        val closed = ArrayList<Candle>(candlesMap.values)
        val all = ArrayList<Candle>(closed.size + 1).apply {
            addAll(closed)
            formingCandle?.let { add(it) }
        }
        val bid = if (lastBid.isFinite()) lastBid else (all.lastOrNull()?.c ?: 0.0)
        val ask = if (lastAsk.isFinite() && lastAsk >= bid) lastAsk else bid
        val spread = Math.round((ask - bid) * 100.0) / 100.0
        val diag = FetchDiag(
            at = nowMs,
            lastOkAt = lastOkAt,
            status = status,
            activeSourceLabel = lastActiveLabel.ifBlank { label },
            error = error,
            lastPrice = bid,
            ask = ask,
            spread = spread,
            closedCandles = closed.size,
            latestCandleT = all.lastOrNull()?.t ?: 0L,
            bytesRead = 0L,
            marketClosedWeekend = false,
            staleQuote = false
        )
        return PollOutcome(
            ok = false,
            activeSourceLabel = label,
            closed1m = closed,
            all1m = all,
            formingCandle = formingCandle,
            bid = bid,
            ask = ask,
            spread = spread,
            dailyRef = cachedDailyRef,
            marketClosedWeekend = false,
            diag = diag,
            backoffMs = if (status == 429 || status == 403) 3_000L else 0L
        )
    }

    private data class HttpResp(val status: Int, val body: String?, val bytes: Long)

    private fun httpGet(url: String): HttpResp {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", Mql5Feed.UA)
            .header("Accept", "application/json,text/html,*/*")
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.bytes() ?: return HttpResp(resp.code, null, 0L)
            return HttpResp(resp.code, String(raw, StandardCharsets.UTF_8), raw.size.toLong())
        }
    }

    companion object {
        const val MAX_CANDLES = 3200

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        fun normalizeEpochMs(raw: Long): Long = if (raw in 1L..99_999_999_999L) raw * 1000L else raw

        /** Parses MEXC Futures kline JSON: { success:true, data:{ time:[], open:[], high:[], low:[], close:[], vol:[] } } */
        fun parseMexcKlines(raw: String): List<Candle> {
            return try {
                val root = JSONObject(raw)
                val data = root.optJSONObject("data") ?: root
                val times = data.optJSONArray("time") ?: return emptyList()
                val opens = data.optJSONArray("open") ?: return emptyList()
                val highs = data.optJSONArray("high") ?: return emptyList()
                val lows = data.optJSONArray("low") ?: return emptyList()
                val closes = data.optJSONArray("close") ?: return emptyList()
                val vols = data.optJSONArray("vol")
                val n = minOf(times.length(), opens.length(), highs.length(), lows.length(), closes.length())
                val out = ArrayList<Candle>(n)
                for (i in 0 until n) {
                    val t = normalizeEpochMs(times.optLong(i, 0L))
                    val o = opens.optDouble(i, Double.NaN)
                    val h = highs.optDouble(i, Double.NaN)
                    val l = lows.optDouble(i, Double.NaN)
                    val c = closes.optDouble(i, Double.NaN)
                    val v = vols?.optDouble(i, 1.0)?.toLong()?.coerceAtLeast(1L) ?: 1L
                    if (t > 0L && o.isFinite() && h.isFinite() && l.isFinite() && c.isFinite() && o > 0.0 && h >= l) {
                        out.add(Candle(t, o, h, l, c, v))
                    }
                }
                out.sortedBy { it.t }
            } catch (_: Exception) {
                emptyList()
            }
        }

        /** Parses Binance kline JSON array: [ [openTimeMs, "open", "high", "low", "close", "vol", ...], ... ] */
        fun parseBinanceKlines(raw: String): List<Candle> {
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<Candle>(arr.length())
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONArray(i) ?: continue
                    if (row.length() < 5) continue
                    val t = normalizeEpochMs(row.optLong(0, 0L))
                    val o = row.optString(1).toDoubleOrNull() ?: row.optDouble(1, Double.NaN)
                    val h = row.optString(2).toDoubleOrNull() ?: row.optDouble(2, Double.NaN)
                    val l = row.optString(3).toDoubleOrNull() ?: row.optDouble(3, Double.NaN)
                    val c = row.optString(4).toDoubleOrNull() ?: row.optDouble(4, Double.NaN)
                    val v = (row.optString(5).toDoubleOrNull() ?: row.optDouble(5, 1.0)).toLong().coerceAtLeast(1L)
                    if (t > 0L && o.isFinite() && h.isFinite() && l.isFinite() && c.isFinite() && o > 0.0 && h >= l) {
                        out.add(Candle(t, o, h, l, c, v))
                    }
                }
                out.sortedBy { it.t }
            } catch (_: Exception) {
                emptyList()
            }
        }

        /** Parses Yahoo Finance v8 chart JSON */
        fun parseYahooChart(raw: String): List<Candle> {
            return try {
                val res = JSONObject(raw)
                    .optJSONObject("chart")
                    ?.optJSONArray("result")
                    ?.optJSONObject(0) ?: return emptyList()
                val ts = res.optJSONArray("timestamp") ?: return emptyList()
                val quote = res.optJSONObject("indicators")
                    ?.optJSONArray("quote")
                    ?.optJSONObject(0) ?: return emptyList()
                val opens = quote.optJSONArray("open") ?: return emptyList()
                val highs = quote.optJSONArray("high") ?: return emptyList()
                val lows = quote.optJSONArray("low") ?: return emptyList()
                val closes = quote.optJSONArray("close") ?: return emptyList()
                val vols = quote.optJSONArray("volume")
                val out = ArrayList<Candle>(ts.length())
                for (i in 0 until ts.length()) {
                    if (opens.isNull(i) || highs.isNull(i) || lows.isNull(i) || closes.isNull(i)) continue
                    val t = normalizeEpochMs(ts.optLong(i, 0L))
                    val o = opens.optDouble(i, Double.NaN)
                    val h = highs.optDouble(i, Double.NaN)
                    val l = lows.optDouble(i, Double.NaN)
                    val c = closes.optDouble(i, Double.NaN)
                    val v = if (vols != null && !vols.isNull(i)) vols.optLong(i, 1L).coerceAtLeast(1L) else 1L
                    if (t > 0L && o.isFinite() && h.isFinite() && l.isFinite() && c.isFinite() && o > 0.0 && h >= l) {
                        out.add(Candle(t, o, h, l, c, v))
                    }
                }
                out.sortedBy { it.t }
            } catch (_: Exception) {
                emptyList()
            }
        }

        /** Auto-detects Binance array, MEXC object, Yahoo chart, or generic object array [{t/time, o/open, h/high, l/low, c/close}] */
        fun parseAnyKlines(raw: String): List<Candle> {
            val trimmed = raw.trim()
            if (trimmed.startsWith("[")) {
                val b = parseBinanceKlines(trimmed)
                if (b.isNotEmpty()) return b
                return parseGenericObjectArray(trimmed)
            }
            if (trimmed.startsWith("{")) {
                val m = parseMexcKlines(trimmed)
                if (m.isNotEmpty()) return m
                val y = parseYahooChart(trimmed)
                if (y.isNotEmpty()) return y
                return try {
                    val o = JSONObject(trimmed)
                    val arr = o.optJSONArray("candles")
                        ?: o.optJSONArray("data")
                        ?: o.optJSONArray("klines")
                        ?: o.optJSONArray("result")
                        ?: return emptyList()
                    val s = arr.toString()
                    parseBinanceKlines(s).ifEmpty { parseGenericObjectArray(s) }
                } catch (_: Exception) {
                    emptyList()
                }
            }
            return emptyList()
        }

        private fun parseGenericObjectArray(raw: String): List<Candle> {
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<Candle>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val t = normalizeEpochMs(
                        when {
                            o.has("t") -> o.optLong("t")
                            o.has("time") -> o.optLong("time")
                            o.has("timestamp") -> o.optLong("timestamp")
                            else -> 0L
                        }
                    )
                    val open = o.optDouble("o", o.optDouble("open", Double.NaN))
                    val high = o.optDouble("h", o.optDouble("high", Double.NaN))
                    val low = o.optDouble("l", o.optDouble("low", Double.NaN))
                    val close = o.optDouble("c", o.optDouble("close", Double.NaN))
                    val vol = o.optLong("v", o.optLong("vol", o.optLong("volume", 1L))).coerceAtLeast(1L)
                    if (t > 0L && open.isFinite() && high.isFinite() && low.isFinite() && close.isFinite() && open > 0.0 && high >= low) {
                        out.add(Candle(t, open, high, low, close, vol))
                    }
                }
                out.sortedBy { it.t }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
