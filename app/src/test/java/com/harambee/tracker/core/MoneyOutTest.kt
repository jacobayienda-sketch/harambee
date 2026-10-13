package com.harambee.tracker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MoneyOutTest {
    @Test
    fun sentToPerson() {
        val p = OutgoingParser.parse("UJ3AB12CDE Confirmed. Ksh5,000.00 sent to JOHN KAMAU 0712345678 on 3/10/26 at 10:15 AM. New M-PESA balance is Ksh1,200.00. Transaction cost, Ksh87.00. Amount you can transact within the day is 494,000.00.")!!
        assertEquals("UJ3AB12CDE", p.code)
        assertEquals(500_000L, p.amountCents)
        assertEquals("John Kamau 0712345678", p.recipient)
        assertEquals(8_700L, p.costCents)
        assertEquals(OutgoingPayment.Kind.SEND, p.kind)
        assertNotNull(p.time)
    }

    @Test
    fun paybillTillAndWithdrawal() {
        val bill = OutgoingParser.parse("UJ3AB12CDF Confirmed. Ksh45,000.00 sent to MOI TEACHING AND REFERRAL HOSPITAL for account 556677 on 3/10/26 at 11:00 AM New M-PESA balance is Ksh5,000.00. Transaction cost, Ksh108.00.")!!
        assertEquals(OutgoingPayment.Kind.PAYBILL, bill.kind)
        assertEquals("Moi Teaching And Referral Hospital", bill.recipient)
        assertEquals("556677", bill.account)
        assertEquals(10_800L, bill.costCents)

        val till = OutgoingParser.parse("UJ3AB12CDG Confirmed. Ksh2,500.00 paid to NAIVAS SUPERMARKET. on 3/10/26 at 1:05 PM.New M-PESA balance is Ksh2,500.00. Transaction cost, Ksh0.00.")!!
        assertEquals(OutgoingPayment.Kind.TILL, till.kind)
        assertEquals("Naivas Supermarket", till.recipient)
        assertEquals(0L, till.costCents)

        val cash = OutgoingParser.parse("UJ3AB12CDH Confirmed.on 3/10/26 at 4:40 PMWithdraw Ksh10,000.00 from 123456 - MAMA PIMA AGENCIES New M-PESA balance is Ksh500.00. Transaction cost, Ksh112.00.")!!
        assertEquals(OutgoingPayment.Kind.WITHDRAW, cash.kind)
        assertEquals(1_000_000L, cash.amountCents)
        assertEquals(11_200L, cash.costCents)
    }

    @Test
    fun receivedMessagesAreNotOutgoing() {
        assertNull(OutgoingParser.parse("UIUAB8L07F Confirmed.You have received Ksh1,000.00 from SANDRA SIRMA 0723***873 on 30/9/26 at 3:45 PM New M-PESA balance is Ksh6,103.82."))
    }

    private val statement = """
        M-PESA STATEMENT  Customer Name: TEST TREASURER
        Receipt No Completion Time Details Transaction Status Paid In Withdrawn Balance
        UJ1C68SPRQ 2026-10-01 15:33:12 Funds received from - 0723***873 SANDRA SIRMA Completed 1,000.00 6,103.82
        UJ1C68SPRR 2026-10-01 16:00:00 Customer Transfer to - 0711***222 JOHN
        KAMAU Completed -5,000.00 1,103.82
        UJ1C68SPRS 2026-10-01 16:00:00 Customer Transfer of Funds Charge Completed -87.00 1,016.82
        UJ1C68SPRT 2026-10-02 08:10:05 Funds received from 254712345678 - PETER CHESOS Completed 3,000.00 4,016.82
        UJ1C68SPRU 2026-09-20 09:00:00 Funds received from - 0700***111 OLD PAYMENT Completed 500.00 3,016.82
    """.trimIndent()

    @Test
    fun parsesStatementRows() {
        val rows = StatementParser.parse(statement)
        assertEquals(5, rows.size)
        val transfer = rows.first { it.code == "UJ1C68SPRR" }
        assertEquals(-500_000L, transfer.amountCents)
        assertTrue(transfer.details.contains("JOHN KAMAU"))
        assertTrue(rows.first { it.code == "UJ1C68SPRS" }.isCharge)
        assertEquals("Sandra Sirma" to "0723***873", StatementParser.sender(rows.first().details))
        assertEquals("Peter Chesos" to "0712345678", StatementParser.sender(rows.first { it.code == "UJ1C68SPRT" }.details))
    }

    @Test
    fun reconcilesWithTheApp() {
        val rows = StatementParser.parse(statement)
        val from = LocalDate.of(2026, 10, 1).atStartOfDay(MpesaParser.NAIROBI).toInstant().toEpochMilli()
        val to = LocalDate.of(2026, 10, 3).atStartOfDay(MpesaParser.NAIROBI).toInstant().toEpochMilli()
        val r = Reconciler.compare(rows, from, to, appCodes = setOf("UJ1C68SPRQ", "FAKECODE01"), appCountedSmsCodes = setOf("UJ1C68SPRQ", "FAKECODE01"))
        assertEquals(1, r.matched)
        assertEquals(listOf("UJ1C68SPRT"), r.missing.map { it.code }) // the September one is outside the Harambee's dates
        assertEquals(listOf("FAKECODE01"), r.notOnStatement)
        assertEquals(400_000L, r.statementReceivedCents)
        assertEquals(8_700L, r.chargesCents)
    }

    @Test
    fun dues() {
        val jan = LocalDate.of(2026, 1, 15).atStartOfDay(MpesaParser.NAIROBI).toInstant().toEpochMilli()
        val apr = LocalDate.of(2026, 4, 2).atStartOfDay(MpesaParser.NAIROBI).toInstant().toEpochMilli()
        assertEquals(4, Dues.periodsDue(jan, apr, Dues.MONTHLY)) // Jan, Feb, Mar, Apr
        assertEquals(12, Dues.periodsDue(jan, apr, Dues.WEEKLY))
        val s = Dues.status(paidCents = 250_000, duesCents = 100_000, periodsDue = 4)
        assertTrue(s.inArrears)
        assertEquals(-150_000L, s.balanceCents)
        assertEquals("Feb 2026", Dues.paidUpTo(jan, 250_000, 100_000, Dues.MONTHLY))
        assertNull(Dues.paidUpTo(jan, 50_000, 100_000, Dues.MONTHLY))
        assertFalse(Dues.status(500_000, 100_000, 4).inArrears)
    }

    @Test
    fun templates() {
        val burial = FundraiserTemplates.byId("BURIAL")!!
        assertTrue(burial.expenseCategories.contains("Coffin"))
        assertTrue(FundraiserTemplates.byId("DUES")!!.isDues)
        assertEquals(FundraiserTemplates.all.size, FundraiserTemplates.all.map { it.id }.distinct().size)
    }

    private val spending = Spending(spentCents = 3_000_000, handedOverCents = 1_000_000, chargesCents = 20_000, byCategory = listOf("Hospital bill" to 3_000_000L, "Handed over" to 1_000_000L, "M-Pesa charges" to 20_000L))

    @Test
    fun spendingInUpdates() {
        val text = WhatsAppUpdateBuilder.build(
            UpdateContent("", emptyList(), "", null, spending),
            listOf(UpdateLine("a", "Jane", 5_000_000, true, 1)),
            UpdateOptions(addNextNumber = false),
            0,
        )
        assertTrue(text.contains("*Total received: KES 50,000*\nSpent: KES 30,000\nHanded to the family: KES 10,000\nM-Pesa charges: KES 200\n*Cash in hand: KES 9,800*"))
        val hidden = WhatsAppUpdateBuilder.build(UpdateContent("", emptyList(), "", null, spending), emptyList(), UpdateOptions(showSpending = false), 0)
        assertFalse(hidden.contains("Cash in hand"))
    }

    @Test
    fun spendingInReport() {
        val text = ClosingReport.build(
            ReportData("Burial", null, null, listOf(UpdateLine("a", "Jane", 5_000_000, true, 1)), emptyList(), emptyList(), null, null, null, "", spending),
        )
        assertTrue(text.contains("*Money out*\n• Hospital bill: KES 30,000\n• Handed over: KES 10,000\n• M-Pesa charges: KES 200\n"))
        assertTrue(text.contains("*Cash in hand: KES 9,800*"))
    }
}
