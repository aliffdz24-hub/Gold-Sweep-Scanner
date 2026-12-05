package com.example.engine

import com.example.data.StrategyStat
import com.example.data.StrategyType
import com.example.data.SweepSnapshot
import java.util.Locale

data class StrategyAdvice(
    val strategy: StrategyType,
    val score: Int,
    val badgeAr: String,
    val reasonAr: String,
    val resolvedTrades: Int,
    val winRate: Double,
    val totalR: Double
)

data class AdvisorReport(
    val engineTitleAr: String,
    val sessionLabelAr: String,
    val regimeLabelAr: String,
    val summaryAr: String,
    val rankings: List<StrategyAdvice>,
    val recommendedSet: Set<StrategyType>
)

/**
 * Clean advisor abstraction — backed by a 100% free, offline, on-device
 * quantitative market-regime & forward-test scoring engine (no API keys, no fees).
 */
interface StrategyAdvisor {
    fun analyze(snapshot: SweepSnapshot, nowUtcMs: Long = System.currentTimeMillis()): AdvisorReport
}

class LocalQuantitativeAdvisor : StrategyAdvisor {

    override fun analyze(snapshot: SweepSnapshot, nowUtcMs: Long): AdvisorReport {
        val utcHour = (Math.floorMod(nowUtcMs, 86_400_000L) / 3_600_000L).toInt()
        val sessionLabel = when (utcHour) {
            in 0..6 -> "الجلسة الآسيوية (00:00–07:00 UTC)"
            in 7..11 -> "جلسة لندن / كيل زون (07:00–12:00 UTC)"
            in 12..16 -> "تداخل لندن–نيويورك ⭐ ذروة (12:00–17:00 UTC)"
            in 17..20 -> "أواخر نيويورك (17:00–21:00 UTC)"
            else -> "إغلاق / سيولة هادئة"
        }

        val eff = snapshot.trendEfficiency
        val atr = snapshot.atr15m ?: 0.0
        val rsi = snapshot.rsi5m ?: 50.0
        val isTrending = eff >= 0.38
        val isRanging = eff in 0.001..0.24
        val highVol = atr >= 2.8
        val statsMap = snapshot.stats.byStrategy.associateBy { it.strategy }

        val ranked = StrategyType.entries.map { st ->
            val stat = statsMap[st] ?: StrategyStat(st)
            scoreStrategy(st, stat, utcHour, isTrending, isRanging, highVol, rsi, snapshot)
        }.sortedByDescending { it.score }

        val top3 = ranked.take(3).map { it.strategy }.toSet()
        val best = ranked.first()
        val totalResolved = snapshot.stats.resolved

        val summary = buildString {
            append("الأفضل حالياً: ${best.strategy.emoji} ${best.strategy.labelAr} (${best.score}/100). ")
            when {
                isTrending -> append("السوق في حالة اتجاه واضح (كفاءة ${String.format(Locale.US, "%.0f%%", eff * 100)})، لذلك تتفوّق استراتيجيات الاختراق والارتداد مع الاتجاه.")
                isRanging -> append("السوق يتحرك عرضياً (كفاءة ${String.format(Locale.US, "%.0f%%", eff * 100)})، لذلك تتفوّق استراتيجيات صيد السيولة والارتداد من حدود VAH/VAL.")
                else -> append("السيولة متوازنة حالياً؛ يُفضَّل الجمع بين صيد السيولة والارتداد الانتقائي.")
            }
            if (totalResolved >= 5) {
                append(" (مُعايَر تلقائياً بنتائج $totalResolved صفقة فعلية من سجلك).")
            } else {
                append(" (سيزداد ذكاء الترتيب تلقائياً كلما اكتملت صفقات أكثر في السجل التجريبي).")
            }
        }

        return AdvisorReport(
            engineTitleAr = "المحلل الذكي المحلي (مجاني 100% · بدون API)",
            sessionLabelAr = sessionLabel,
            regimeLabelAr = snapshot.marketRegimeAr,
            summaryAr = summary,
            rankings = ranked,
            recommendedSet = top3
        )
    }

    private fun scoreStrategy(
        st: StrategyType,
        stat: StrategyStat,
        utcHour: Int,
        isTrending: Boolean,
        isRanging: Boolean,
        highVol: Boolean,
        rsi: Double,
        snap: SweepSnapshot
    ): StrategyAdvice {
        var score = 58
        var reason: String

        when (st) {
            StrategyType.GOLD_PRIME -> {
                score = 68
                if (utcHour in 7..17) score += 10
                if (highVol) score += 6
                if (snap.cvdBiasAr.contains("↑") || snap.cvdBiasAr.contains("↓")) score += 6
                reason = "متعددة التأكيدات (سيولة + تباعد RSI + EMA200 + CVD)"
            }
            StrategyType.SESSION_ORB -> {
                score = 60
                if (utcHour in 7..10 || utcHour in 12..16) score += 18 else score -= 12
                if (isTrending) score += 10
                if (highVol) score += 4
                reason = if (utcHour in 7..10 || utcHour in 12..16) {
                    "داخل نافذة افتتاح لندن/نيويورك المثالية للاختراق"
                } else {
                    "خارج ذروة الافتتاح حالياً — تنتظر الجلسة القادمة"
                }
            }
            StrategyType.TREND_PULLBACK -> {
                score = 62
                if (isTrending) score += 16
                if (isRanging) score -= 10
                if (utcHour in 7..17) score += 8
                reason = if (isTrending) "ممتازة الآن مع اتجاه واضح حول EMA21 و VWAP" else "أفضل عند تشكل اتجاه أوضح على 5m/15m"
            }
            StrategyType.ASIAN_SWEEP -> {
                score = 60
                if (utcHour in 7..9 || utcHour in 12..14) score += 18 else score -= 10
                if (snap.asiaHigh != null && snap.asiaLow != null) score += 5
                reason = if (utcHour in 7..9 || utcHour in 12..14) {
                    "وقت الكيل زون المثالي لضرب قمة/قاع آسيا"
                } else {
                    "بانتظار كيل زون لندن (07–10 UTC) أو نيويورك (12–15 UTC)"
                }
            }
            StrategyType.MEAN_REVERSION -> {
                score = 58
                if (isRanging) score += 18
                if (isTrending) score -= 14
                if (rsi <= 32.0 || rsi >= 68.0) score += 8
                reason = if (isRanging) "مثالية للسوق العرضي عند حدود بروفايل السيولة VAH/VAL" else "أقل ملاءمة أثناء الاتجاهات القوية"
            }
            StrategyType.SMC_SD -> {
                score = 64
                if (utcHour in 6..18) score += 10
                if (isTrending) score += 8
                if (highVol) score += 4
                reason = "دخول دقيق (1:3 R) عند لمس 1m لمنطقة طلب/عرض بعد BOS 5m"
            }
            StrategyType.DAWN_SWEEP -> {
                score = 52
                if (snap.sweepDown || snap.sweepUp) score += 20
                if (snap.armed) score += 6
                reason = if (snap.sweepDown || snap.sweepUp) "كنس فجر مسجّل اليوم — جاهزة للاسترداد" else "إشارة واحدة يومياً (أداؤها التاريخي الخام محايد)"
            }
        }

        // Self-adapting Bayesian weight from actual user demo forward-test journal!
        if (stat.resolved >= 3) {
            val avgR = stat.totalR / stat.resolved.toDouble()
            val perfAdjust = (avgR * 18.0).toInt().coerceIn(-18, 22)
            score += perfAdjust
            if (perfAdjust >= 6) reason += " · أداء فعلي ممتاز"
            else if (perfAdjust <= -6) reason += " · تراجع في سجلك الأخير"
        }

        val finalScore = score.coerceIn(15, 99)
        val badge = when {
            finalScore >= 80 -> "ممتازة الآن"
            finalScore >= 65 -> "مناسبة"
            finalScore >= 50 -> "متوسطة"
            else -> "تجنّب مؤقتاً"
        }
        return StrategyAdvice(
            strategy = st,
            score = finalScore,
            badgeAr = badge,
            reasonAr = reason,
            resolvedTrades = stat.resolved,
            winRate = stat.winRate,
            totalR = stat.totalR
        )
    }
}
