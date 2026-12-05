package com.example

import com.example.data.Candle
import com.example.data.Formatters
import com.example.data.Mql5Feed
import com.example.data.ScannerSettings
import com.example.data.SignalStatus
import com.example.engine.SweepEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class GoldSweepEngineTest {

    private val dayMs = 86_400_000L
    private val minMs = 60_000L
    private val d = 20250L

    private fun dayStartUtc(dayIdx: Long, offsetH: Int = 2): Long =
        dayIdx * dayMs - offsetH * 3_600_000L

    private fun osc(m: Int): Double = ((m % 10) - 5) * 0.2

    private fun prevDay(dayIdx: Long): List<Candle> {
        val s = dayStartUtc(dayIdx)
        return (0 until 1440).map { m ->
            val p = 2400.0 + osc(m)
            Candle(s + m * minMs, p, p, p, p, 1L)
        }
    }

    private fun addRange(out: MutableList<Candle>, dayIdx: Long, from: Int, to: Int, base: Double) {
        val s = dayStartUtc(dayIdx)
        for (m in from until to) {
            val p = base + osc(m)
            out.add(Candle(s + m * minMs, p, p, p, p, 1L))
        }
    }

    private fun longSetup(): MutableList<Candle> {
        val all = prevDay(d - 1).toMutableList()
        val s = dayStartUtc(d)
        addRange(all, d, 0, 120, 2400.0)
        // Dawn sweep below PDL (2399.0) down to 2395.0 (depth = 4.0)
        all.add(Candle(s + 120 * minMs, 2399.5, 2400.0, 2395.0, 2399.8, 1L))
        addRange(all, d, 121, 360, 2398.0)
        addRange(all, d, 360, 600, 2397.5)
        // 5M trigger candle 10:00-10:04 closes at 2400.5 (> PDL 2399.0), minute 605 (10:05) closes it
        for (m in 600..605) {
            all.add(Candle(s + m * minMs, 2400.5, 2400.5, 2400.5, 2400.5, 1L))
        }
        return all
    }

    @Test
    fun parserSupportsStandardAndQuotedFormatsWithWordBoundaries() {
        val jsLiteral = """var x = {symbolData:{name:'XAUUSD',prev_last:9999.0,last:3657.99,bid:3657.99,ask:3658.29}};"""
        val q1 = Mql5Feed.parseSymbolData(jsLiteral)
        assertNotNull(q1)
        assertEquals(3657.99, q1!!.bid, 1e-6)
        assertEquals(3658.29, q1.ask, 1e-6)
        assertEquals(3657.99, q1.last, 1e-6)

        val jsonQuoted = """"symbolData": { "last": 2650.50, "bid": 2650.40, "ask": 2650.80 }"""
        val q2 = Mql5Feed.parseSymbolData(jsonQuoted)
        assertNotNull(q2)
        assertEquals(2650.40, q2!!.bid, 1e-6)
        assertEquals(2650.80, q2.ask, 1e-6)

        assertNull(Mql5Feed.parseSymbolData("<html>no quote</html>"))
        assertNull(Mql5Feed.parseSymbolData("symbolData:{last:abc,bid:1,ask:2}"))
    }

    @Test
    fun weekendGuardSkipsSaturdayAndAllowsWeekday() {
        val saturday = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli()
        val fridayLate = Instant.parse("2026-12-04T22:30:00Z").toEpochMilli()
        val sundayLate = Instant.parse("2026-12-06T22:05:00Z").toEpochMilli()
        val wednesday = Instant.parse("2026-12-02T14:00:00Z").toEpochMilli()

        assertTrue(Mql5Feed.isWeekendClosedUtc(saturday))
        assertTrue(Mql5Feed.isWeekendClosedUtc(fridayLate))
        assertFalse(Mql5Feed.isWeekendClosedUtc(sundayLate))
        assertFalse(Mql5Feed.isWeekendClosedUtc(wednesday))

        val tmp = File.createTempFile("mql5_wknd_", ".txt").apply { delete(); deleteOnExit() }
        val feed = Mql5Feed(tmp)
        assertFalse(feed.feedTick(2650.0, 2650.3, saturday))
        assertEquals(0, feed.series1m().size)
        assertTrue(feed.feedTick(2650.0, 2650.3, wednesday))
        assertEquals(1, feed.series1m().size)
    }

    @Test
    fun serverClockHasNoDoubleTimezoneOffset() {
        val utcNoon = LocalDate.of(2026, 12, 2).atTime(12, 30, 45).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals("14:30:45", Formatters.serverClock(utcNoon, offsetHours = 2, withSeconds = true))
        assertEquals("15:30", Formatters.serverClock(utcNoon, offsetHours = 3, withSeconds = false))
    }

    @Test
    fun strictPost0600Rejects0555Candle() {
        val engine = SweepEngine().apply { configure(2, 0.0) }
        val all = prevDay(d - 1).toMutableList()
        val s = dayStartUtc(d)
        addRange(all, d, 0, 120, 2400.0)
        all.add(Candle(s + 120 * minMs, 2399.5, 2400.0, 2395.0, 2399.8, 1L))
        addRange(all, d, 121, 355, 2398.0)
        // 05:55-05:59 candle reclaims above PDL, closed by 06:00 candle — MUST NOT trigger!
        for (m in 355..360) {
            all.add(Candle(s + m * minMs, 2400.2, 2400.2, 2400.2, 2400.2, 1L))
        }
        val evs = engine.onData(all, 2400.2, s + 361 * minMs)
        assertEquals(0, evs.count { it.type == SweepEngine.EV_SIGNAL })
        assertNull(engine.activeSignal())
    }

    @Test
    fun firstCandleAfterTriggerBucketIsImmediatelyTracked() {
        val engine = SweepEngine().apply { configure(2, 0.0) }
        val all = prevDay(d - 1).toMutableList()
        val s = dayStartUtc(d)
        addRange(all, d, 0, 120, 2400.0)
        all.add(Candle(s + 120 * minMs, 2399.5, 2400.0, 2395.0, 2399.8, 1L))
        addRange(all, d, 121, 360, 2398.0)
        addRange(all, d, 360, 600, 2397.5)
        for (m in 600..604) {
            all.add(Candle(s + m * minMs, 2400.5, 2400.5, 2400.5, 2400.5, 1L))
        }
        // Minute 605 (10:05) closes the 10:00-10:04 bucket AND spikes way below SL immediately!
        all.add(Candle(s + 605 * minMs, 2400.5, 2400.5, 2380.0, 2385.0, 1L))
        val evs = engine.onData(all, 2385.0, s + 606 * minMs)
        assertEquals(1, evs.count { it.type == SweepEngine.EV_SIGNAL })
        assertEquals(1, evs.count { it.type == SweepEngine.EV_SL })
        assertNull(engine.activeSignal())
    }

    @Test
    fun brokerOffsetChangeMidTradeDoesNotCorruptTracking() {
        val engine = SweepEngine().apply { configure(2, 0.0) }
        val all = longSetup()
        val s = dayStartUtc(d)
        engine.onData(all, 2400.5, s + 610 * minMs)
        val sig = engine.activeSignal()
        assertNotNull(sig)

        // User changes brokerOffset dramatically (+25.0) while trade is ACTIVE
        engine.configure(2, 25.0)

        // Feed a calm candle at 2400.5 (raw) — MUST NOT falsely trigger TP2!
        all.add(Candle(s + 615 * minMs, 2400.5, 2400.8, 2400.2, 2400.6, 1L))
        val evs = engine.onData(all, 2400.6, s + 616 * minMs)
        assertTrue(evs.isEmpty())
        assertNotNull(engine.activeSignal())
    }

    @Test
    fun dualBreakevenTrackingAfterTp1() {
        val engine = SweepEngine().apply { configure(2, 0.0) }
        val all = longSetup()
        val s = dayStartUtc(d)
        engine.onData(all, 2400.5, s + 610 * minMs)
        val sig = engine.activeSignal()!!

        // Hit TP1 first
        all.add(Candle(s + 620 * minMs, 2400.5, sig.rawTp1 + 0.5, 2400.4, 2401.0, 1L))
        val ev1 = engine.onData(all, 2401.0, s + 621 * minMs)
        assertEquals(1, ev1.count { it.type == SweepEngine.EV_TP1 })

        // Reverse all the way down to hit SL (crossing entry first -> BE = 0.0R, raw = -1.0R)
        all.add(Candle(s + 630 * minMs, 2400.6, 2400.6, sig.rawSl - 1.0, sig.rawSl - 0.5, 1L))
        val ev2 = engine.onData(all, sig.rawSl - 0.5, s + 631 * minMs)
        assertEquals(1, ev2.count { it.type == SweepEngine.EV_SL })

        val done = engine.history().first()
        assertEquals(SignalStatus.SL, done.status)
        assertEquals(-1.0, done.resultR, 1e-6)
        assertEquals("BE", done.beStatus)
        assertEquals(0.0, done.beResultR, 1e-6)
        assertEquals(-1.0, engine.stats().totalR, 1e-6)
        assertEquals(0.0, engine.stats().totalBeR, 1e-6)

        // Journal v2 round-trip preserves BE fields
        val text = engine.journalToText()
        val engine2 = SweepEngine()
        engine2.journalFromText(text)
        assertEquals(0.0, engine2.history().first().beResultR, 1e-6)
        assertTrue(engine2.exportCsv().contains("be_result_r"))
    }

    @Test
    fun manualPdhPdlBootstrapArmsEngineImmediately() {
        val engine = SweepEngine()
        engine.configure(
            ScannerSettings(
                serverOffsetHours = 2,
                manualPdh = 2660.0,
                manualPdl = 2640.0,
                manualDayIdx = d
            )
        )
        assertTrue(engine.armed())
        assertTrue(engine.isManualBootstrapActive())
        assertEquals(2660.0, engine.pdh()!!, 1e-6)
        assertEquals(2640.0, engine.pdl()!!, 1e-6)
    }

    @Test
    fun dateStrMatchesJavaTime() {
        assertEquals("1970-01-01", SweepEngine.dateStrOf(0L))
        assertEquals(LocalDate.ofEpochDay(d).toString(), SweepEngine.dateStrOf(d))
    }
}
