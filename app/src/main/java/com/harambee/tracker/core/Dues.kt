package com.harambee.tracker.core

import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Regular member contributions (chama / welfare dues): who is up to date and who is behind. */
object Dues {
    const val MONTHLY = "MONTHLY"
    const val WEEKLY = "WEEKLY"

    /** Periods due from [start] up to and including the one containing [now] (at least 1). */
    fun periodsDue(start: Long, now: Long, period: String): Int {
        val s = date(start)
        val n = date(now)
        if (n.isBefore(s)) return 0
        return when (period) {
            WEEKLY -> ChronoUnit.WEEKS.between(s, n).toInt() + 1
            else -> ChronoUnit.MONTHS.between(s.withDayOfMonth(1), n.withDayOfMonth(1)).toInt() + 1
        }
    }

    data class MemberDues(val expectedCents: Long, val paidCents: Long) {
        val balanceCents: Long get() = paidCents - expectedCents
        val inArrears: Boolean get() = balanceCents < 0
    }

    fun status(paidCents: Long, duesCents: Long, periodsDue: Int) = MemberDues(duesCents * periodsDue, paidCents)

    /** "Paid up to Mar 2026" — the last period fully covered by what the member has paid. */
    fun paidUpTo(start: Long, paidCents: Long, duesCents: Long, period: String): String? {
        if (duesCents <= 0) return null
        val covered = (paidCents / duesCents).toInt()
        if (covered == 0) return null
        val s = date(start)
        return when (period) {
            WEEKLY -> "week of " + s.plusWeeks((covered - 1).toLong()).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US))
            else -> s.plusMonths((covered - 1).toLong()).format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))
        }
    }

    fun periodLabel(period: String) = if (period == WEEKLY) "week" else "month"

    private fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(MpesaParser.NAIROBI).toLocalDate()
}
