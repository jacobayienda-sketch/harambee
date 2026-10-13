package com.harambee.tracker.core

/** Money that left the number: what a treasurer pays out (hospital, coffin, transport) and its M-Pesa charge. */
data class OutgoingPayment(
    val code: String,
    val amountCents: Long,
    /** "JOHN DOE 0712345678", "KPLC PREPAID", "NAIVAS SUPERMARKET", agent name… */
    val recipient: String,
    val account: String?,
    val time: Long?,
    /** "Transaction cost, Ksh33.00" — what Safaricom charged for this payment. */
    val costCents: Long,
    val kind: Kind,
) {
    enum class Kind(val label: String) { SEND("Sent"), PAYBILL("Pay bill"), TILL("Buy goods"), WITHDRAW("Withdrawal") }
}

/** Reads M-Pesa confirmations for money sent, paid or withdrawn (English messages). */
object OutgoingParser {
    private const val CODE = """[A-Z0-9]{10}"""
    private const val AMOUNT = """Ksh\s?([\d,]+(?:\.\d{1,2})?)"""
    private const val WHEN = """on\s+(\d{1,2}/\d{1,2}/\d{2,4})\s+at\s+(\d{1,2}:\d{2}\s*[AaPp][Mm])"""

    private val paybill = Regex("""\b($CODE)\s+Confirmed\.?\s*$AMOUNT\s+sent\s+to\s+(.+?)\s+for\s+account\s+(\S+?)\s+$WHEN""", RegexOption.IGNORE_CASE)
    private val send = Regex("""\b($CODE)\s+Confirmed\.?\s*$AMOUNT\s+sent\s+to\s+(.+?)\s+$WHEN""", RegexOption.IGNORE_CASE)
    private val till = Regex("""\b($CODE)\s+Confirmed\.?\s*$AMOUNT\s+paid\s+to\s+(.+?)\.?\s+$WHEN""", RegexOption.IGNORE_CASE)
    private val withdraw = Regex("""\b($CODE)\s+Confirmed\.?\s*$WHEN\s*Withdraw\s+$AMOUNT\s+from\s+(.+?)\s+New\s+M-PESA""", RegexOption.IGNORE_CASE)
    private val cost = Regex("""Transaction\s+cost,?\s+$AMOUNT""", RegexOption.IGNORE_CASE)

    fun parse(body: String): OutgoingPayment? {
        val text = body.replace(' ', ' ').replace(Regex("\\s+"), " ").trim()
        val costCents = cost.find(text)?.groupValues?.get(1)?.let { Money.parseToCents(it) } ?: 0L
        paybill.find(text)?.let { m ->
            val (code, amount, to, account, date, time) = m.destructured
            return build(code, amount, to, account, date, time, costCents, OutgoingPayment.Kind.PAYBILL)
        }
        send.find(text)?.let { m ->
            val (code, amount, to, date, time) = m.destructured
            return build(code, amount, to, null, date, time, costCents, OutgoingPayment.Kind.SEND)
        }
        till.find(text)?.let { m ->
            val (code, amount, to, date, time) = m.destructured
            return build(code, amount, to, null, date, time, costCents, OutgoingPayment.Kind.TILL)
        }
        withdraw.find(text)?.let { m ->
            val (code, date, time, amount, from) = m.destructured
            return build(code, amount, from, null, date, time, costCents, OutgoingPayment.Kind.WITHDRAW)
        }
        return null
    }

    private fun build(code: String, amount: String, to: String, account: String?, date: String, time: String, costCents: Long, kind: OutgoingPayment.Kind): OutgoingPayment? {
        val cents = Money.parseToCents(amount) ?: return null
        val recipient = to.trim().trimEnd('.', ',').replace(Regex("\\s+"), " ")
        return OutgoingPayment(code.uppercase(), cents, Names.titleCase(recipient), account?.trimEnd('.'), MpesaParser.parseDateTime(date, time), costCents, kind)
    }
}
