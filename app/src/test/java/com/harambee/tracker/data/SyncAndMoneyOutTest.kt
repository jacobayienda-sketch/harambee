package com.harambee.tracker.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harambee.tracker.core.OutgoingParser
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Repository behaviour on real SQLite (Robolectric): money out, triggers, and live sharing between two phones. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SyncAndMoneyOutTest {
    private fun phone() = HarambeeRepository(HarambeeDatabase.inMemory(ApplicationProvider.getApplicationContext()))

    /** Same rules as server/src/worker.js: latest edit wins, deletions win over older copies, per-Harambee change counter. */
    private class FakeServer {
        data class Item(val kind: String, val c: RemoteContribution?, val e: RemoteExpense?, val updatedAt: Long, val deleted: Boolean, val seq: Long)
        val items = mutableMapOf<String, Item>()
        var info: RemoteCampaignInfo? = null
        var seq = 0L
        var clock = 1_000_000_000_000L

        fun sync(req: SyncRequest, admin: Boolean): SyncResponse {
            if (admin) req.campaign?.let { info = it }
            fun put(id: String, item: (Long) -> Item, updatedAt: Long, deleted: Boolean) {
                val old = items[id]
                if (old == null || updatedAt > old.updatedAt || (deleted && !old.deleted)) items[id] = item(++seq)
            }
            req.contributions.forEach { c -> put(c.remoteId, { s -> Item("c", c, null, c.updatedAt, false, s) }, c.updatedAt, false) }
            req.expenses.forEach { e -> put(e.remoteId, { s -> Item("e", null, e, e.updatedAt, false, s) }, e.updatedAt, false) }
            val now = System.currentTimeMillis() + 1
            req.deletions.forEach { d -> put(d.remoteId, { s -> Item(d.kind, null, null, now, true, s) }, now, true) }
            val fresh = items.entries.filter { it.value.seq > req.cursor }.sortedBy { it.value.seq }
            return SyncResponse(
                cursor = fresh.maxOfOrNull { it.value.seq } ?: req.cursor,
                contributions = fresh.mapNotNull { if (!it.value.deleted) it.value.c else null },
                expenses = fresh.mapNotNull { if (!it.value.deleted) it.value.e else null },
                deletions = fresh.filter { it.value.deleted }.map { RemoteDeletion(it.key, it.value.kind) },
                campaign = info,
            )
        }
    }

    private suspend fun HarambeeRepository.sync(campaignId: Long, server: FakeServer, device: String): HarambeeRepository.SyncOutcome {
        val started = System.currentTimeMillis()
        val req = syncPrepare(campaignId, device, null)!!
        val c = getCampaign(campaignId)!!
        return syncApply(campaignId, req, server.sync(req, c.isShareOwner), started)
    }

    @Test
    fun moneyOutFromMpesaMessageRecordsChargeOnce() = runBlocking {
        val repo = phone()
        val id = repo.saveCampaign(Campaign(name = "Burial", startAt = 0))
        val payment = OutgoingParser.parse("UJ3AB12CDF Confirmed. Ksh45,000.00 sent to MOI TEACHING AND REFERRAL HOSPITAL for account 556677 on 3/10/26 at 11:00 AM New M-PESA balance is Ksh5,000.00. Transaction cost, Ksh108.00.")!!
        val first = repo.addExpenseFromMpesa(id, payment, ExpenseKind.EXPENSE, "Hospital bill", "", recordFee = true)
        assertTrue(first is HarambeeRepository.ExpenseResult.Saved)
        assertEquals(HarambeeRepository.ExpenseResult.DuplicateCode, repo.addExpenseFromMpesa(id, payment, ExpenseKind.EXPENSE, "Hospital bill", "", recordFee = true))
        val expenses = repo.expenses(id).first()
        assertEquals(2, expenses.size)
        assertEquals(4_500_000L, expenses.single { it.kind == ExpenseKind.EXPENSE }.amountCents)
        assertEquals(10_800L, expenses.single { it.kind == ExpenseKind.FEE }.amountCents)
        assertTrue("updatedAt stamped by trigger", expenses.all { it.updatedAt > 0 })
    }

    @Test
    fun twoTreasurersShareOneHarambee() = runBlocking {
        val server = FakeServer()
        val organiser = phone()
        val coTreasurer = phone()

        // Organiser records a cash contribution, a pledge, an M-Pesa payment and an expense, then starts sharing.
        val a = organiser.saveCampaign(Campaign(name = "Burial", startAt = 0, targetCents = 10_000_000))
        organiser.addManual(a, "Grace Achieng", null, 100_000, Source.CASH, null, 1, "", pledged = false)
        organiser.addManual(a, "Samuel Kamau", null, 100_000, Source.OTHER, null, 2, "", pledged = true)
        val sms = organiser.ingestSms(
            "UJ1C68SPRQ Confirmed. You have received Ksh2,000.00 from MTRH RSPO on 1/10/26 at 3:33 PM. New M-PESA balance is Ksh5,297.82.",
            3, autoConfirm = true, forcedCampaignId = a,
        )
        assertTrue(sms is IngestResult.Recorded)
        organiser.saveExpense(Expense(campaignId = a, category = "Transport", amountCents = 50_000, paidAt = 4))
        organiser.setSharing(a, "share1", "a_admin", "pub1")
        organiser.sync(a, server, "Organiser")
        assertEquals(3, server.items.values.count { it.kind == "c" })
        assertNotNull("M-Pesa rows get a code-based id", server.items["mpesa:UJ1C68SPRQ"])

        // Co-treasurer joins: gets everything, including the details.
        val b = coTreasurer.saveCampaign(Campaign(name = "?", startAt = 0))
        coTreasurer.setSharing(b, "share1", "t_team", "pub1")
        val joined = coTreasurer.sync(b, server, "Jane")
        assertEquals(3, joined.newFromOthers)
        assertEquals("Burial", coTreasurer.getCampaign(b)!!.name)
        assertEquals(1, coTreasurer.expenses(b).first().size)
        assertEquals(300_000L, coTreasurer.totalFor(b))

        // Co-treasurer adds cash, corrects Grace's amount, and deletes the expense.
        coTreasurer.addManual(b, "Peter Mwangi", null, 50_000, Source.CASH, null, 5, "", pledged = false)
        val grace = coTreasurer.contributions(b).first().single { it.displayName == "Grace Achieng" }.contribution
        coTreasurer.updateContribution(grace.copy(amountCents = 150_000), "Typo")
        coTreasurer.deleteExpense(coTreasurer.expenses(b).first().single(), "Duplicate")
        coTreasurer.sync(b, server, "Jane")

        // Organiser sees all three changes.
        val back = organiser.sync(a, server, "Organiser")
        assertEquals(1, back.newFromOthers)
        assertEquals(setOf("Jane"), back.by)
        val rows = organiser.contributions(a).first()
        assertEquals(150_000L, rows.single { it.displayName == "Grace Achieng" }.contribution.amountCents)
        assertEquals("Jane", rows.single { it.displayName == "Peter Mwangi" }.contribution.addedBy)
        assertTrue(organiser.expenses(a).first().isEmpty())
        assertEquals(400_000L, organiser.totalFor(a))

        // Nothing left to send, and team members can't change the Harambee's details.
        val again = organiser.syncPrepare(a, "Organiser", null)!!
        assertTrue(again.deletions.isEmpty())
        coTreasurer.saveCampaign(coTreasurer.getCampaign(b)!!.copy(name = "Renamed by Jane"))
        coTreasurer.sync(b, server, "Jane")
        assertEquals("Burial", server.info!!.name)
        assertEquals("Burial", coTreasurer.getCampaign(b)!!.name)
    }

    @Test
    fun restoringABackupNeverDeletesForTheTeam() = runBlocking {
        val repo = phone()
        val id = repo.saveCampaign(Campaign(name = "X", startAt = 0))
        repo.addManual(id, "A", null, 100, Source.CASH, null, 1, "", false)
        repo.setSharing(id, "s", "a_k", "p")
        repo.syncPrepare(id, "me", null) // assigns shared ids
        repo.deleteEverything()
        val fresh = repo.saveCampaign(Campaign(name = "Y", startAt = 0))
        repo.setSharing(fresh, "s2", "a_k", "p")
        assertTrue(repo.syncPrepare(fresh, "me", null)!!.deletions.isEmpty())
        assertNull(repo.getCampaign(id))
    }
}
