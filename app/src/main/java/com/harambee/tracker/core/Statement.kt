package com.harambee.tracker.core

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** One row of a Safaricom M-Pesa statement (the PDF from *334# or the M-PESA app). */
data class StatementRow(
    val code: String,
    val time: Long,
    val details: String,
    /** Positive = paid in, negative = withdrawn. */
    val amountCents: Long,
    val balanceCents: Long?,
) {
    val isReceived: Boolean get() = amountCents > 0 && details.contains("receiv", ignoreCase = true)
    val isCharge: Boolean get() = amountCents < 0 && details.contains("charge", ignoreCase = true)
}

/**
 * Reads the text of an M-Pesa statement. Text extracted from the PDF looks like:
 *   UJ1C68SPRQ 2026-10-01 15:33:12 Funds received from - 0723***873 SANDRA SIRMA Completed 1,000.00 6,103.82
 * Details can wrap onto following lines; every row starts with a receipt code and a date.
 */
object StatementParser {
    private val rowStart = Regex("""\b([A-Z0-9]{10})\s+(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2})""")
    private val tail = Regex("""\b(?:Completed|COMPLETED)\s+(-?[\d,]+\.\d{2})(?:\s+(-?[\d,]+\.\d{2}))?(?:\s+(-?[\d,]+\.\d{2}))?""")
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun parse(text: String): List<StatementRow> {
        val flat = text.replace(' ', ' ').replace(Regex("\\s+"), " ")
        val starts = rowStart.findAll(flat).toList()
        return starts.mapIndexedNotNull { i, m ->
            val end = if (i + 1 < starts.size) starts[i + 1].range.first else flat.length
            val segment = flat.substring(m.range.last + 1, end).trim()
            val t = tail.find(segment) ?: return@mapIndexedNotNull null
            val numbers = t.groupValues.drop(1).filter { it.isNotEmpty() }
            // Columns after "Completed": paid in / withdrawn (one of them, signed) and the balance.
            val amount = numbers.first().let { signed(it) } ?: return@mapIndexedNotNull null
            val balance = numbers.getOrNull(numbers.size - 1).takeIf { numbers.size > 1 }?.let { signed(it) }
            val time = runCatching { LocalDateTime.parse(m.groupValues[2].replace(Regex("\\s+"), " "), stamp).atZone(MpesaParser.NAIROBI).toInstant().toEpochMilli() }
                .getOrNull() ?: return@mapIndexedNotNull null
            StatementRow(m.groupValues[1], time, segment.substring(0, t.range.first).trim(), amount, balance)
        }.distinctBy { it.code + it.amountCents }
    }

    private fun signed(s: String): Long? {
        val neg = s.startsWith("-")
        return Money.parseToCents(s.removePrefix("-"))?.let { if (neg) -it else it }
    }

    /** Sender name and phone from "Funds received from - 0723***873 SANDRA SIRMA" or "… from 254712345678 - JOHN DOE". */
    fun sender(details: String): Pair<String, String?> {
        val after = details.substringAfter("from", details).trim().trim('-').trim()
        val phone = Regex("""(\+?\d[\d*]{6,}\d)""").find(after)?.value
        val name = (if (phone != null) after.replace(phone, " ") else after).replace("-", " ").replace(Regex("\\s+"), " ").trim()
        return Names.titleCase(name.ifBlank { "Unknown" }) to phone?.let { Phone.normalize(it) }
    }
}

/** How the app's records compare with Safaricom's statement for a period. */
data class Reconciliation(
    /** Received on the statement and already in the app. */
    val matched: Int,
    /** Received on the statement but not in the app (deleted SMS, missed messages). */
    val missing: List<StatementRow>,
    /** M-Pesa codes counted in the app that the statement doesn't show — check these (fake or forwarded messages). */
    val notOnStatement: List<String>,
    val statementReceivedCents: Long,
    val chargesCents: Long,
)

object Reconciler {
    fun compare(rows: List<StatementRow>, from: Long, to: Long, appCodes: Set<String>, appCountedSmsCodes: Set<String>): Reconciliation {
        val inPeriod = rows.filter { it.time in from..to }
        val received = inPeriod.filter { it.isReceived }
        val statementCodes = rows.map { it.code }.toSet()
        return Reconciliation(
            matched = received.count { it.code in appCodes },
            missing = received.filter { it.code !in appCodes },
            notOnStatement = appCountedSmsCodes.filter { it !in statementCodes }.sorted(),
            statementReceivedCents = received.sumOf { it.amountCents },
            chargesCents = -inPeriod.filter { it.isCharge }.sumOf { it.amountCents },
        )
    }
}
