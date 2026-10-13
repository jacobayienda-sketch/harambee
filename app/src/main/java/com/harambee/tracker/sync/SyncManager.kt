package com.harambee.tracker.sync

import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.harambee.tracker.Settings
import com.harambee.tracker.container
import com.harambee.tracker.core.PublicPage
import com.harambee.tracker.core.PublicPageData
import com.harambee.tracker.data.Campaign
import com.harambee.tracker.data.CampaignKind
import com.harambee.tracker.data.HarambeeRepository
import com.harambee.tracker.data.isShareOwner
import com.harambee.tracker.data.toRemoteInfo
import com.harambee.tracker.sms.Notifier
import com.harambee.tracker.ui.CampaignData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/** Keeps shared Harambees in step with the rest of the treasurer team. */
class SyncManager(
    private val context: Context,
    private val repository: HarambeeRepository,
    private val settings: Settings,
    private val notifier: Notifier,
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private var pending: Job? = null

    data class State(val running: Boolean = false, val lastError: String? = null, val lastOk: Long? = null)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private fun client() = ShareClient(settings.shareServer.value.value)
    private val device get() = settings.treasurerName.value.value.ifBlank { Build.MODEL ?: "Phone" }

    /** Called after any local change: waits a moment so a burst of edits goes in one sync. */
    fun requestSync() {
        pending?.cancel()
        pending = scope.launch {
            delay(4_000)
            if (repository.sharedCampaigns().isNotEmpty()) syncAll()
        }
    }

    suspend fun syncAll(notify: Boolean = false): Int {
        var fresh = 0
        for (c in repository.sharedCampaigns()) fresh += runCatching { syncCampaign(c.id, notify) }.getOrDefault(0)
        return fresh
    }

    /** One round trip: send this phone's changes, apply the team's. Returns how many new contributions arrived. */
    suspend fun syncCampaign(campaignId: Long, notify: Boolean = false): Int = mutex.withLock {
        val campaign = repository.getCampaign(campaignId)?.takeIf { it.isShared } ?: return 0
        _state.value = _state.value.copy(running = true)
        try {
            val startedAt = System.currentTimeMillis()
            val html = if (campaign.isShareOwner) publicHtml(campaign) else null
            val request = repository.syncPrepare(campaignId, device, html) ?: return 0
            val response = client().sync(campaign.shareId!!, campaign.shareKey!!, request)
            val outcome = repository.syncApply(campaignId, request, response, startedAt)
            if (notify && outcome.newFromOthers > 0) notifier.showTeamUpdate(campaign, outcome.newFromOthers, outcome.by)
            _state.value = State(lastOk = System.currentTimeMillis())
            outcome.newFromOthers
        } catch (e: Exception) {
            _state.value = State(lastError = e.message ?: "Sync failed", lastOk = _state.value.lastOk)
            throw e
        }
    }

    /** Organiser: put this Harambee on the sharing server. */
    suspend fun startSharing(campaignId: Long) {
        val c = repository.getCampaign(campaignId) ?: return
        val created = client().create(c.toRemoteInfo())
        repository.setSharing(campaignId, created.id, created.adminKey, created.publicId)
        settings.rememberTeamKey(campaignId, created.teamKey)
        syncCampaign(campaignId)
        schedule(context)
    }

    suspend fun stopSharing(campaignId: Long) {
        repository.setSharing(campaignId, null, null, null)
        settings.rememberTeamKey(campaignId, null)
    }

    /** Co-treasurer: join with a team code; creates the Harambee on this phone and pulls everything. */
    suspend fun join(code: String): Long {
        val parsed = ShareClient.parseCode(code) ?: throw ShareException("That doesn't look like a team code")
        parsed.server?.let { if (settings.shareServer.value.value.isBlank()) settings.shareServer.set(it) }
        val server = parsed.server ?: settings.shareServer.value.value
        val joined = ShareClient(server).join(parsed.id, parsed.key)
        repository.sharedCampaigns().firstOrNull { it.shareId == joined.id }?.let { return it.id }
        val info = joined.campaign
        val id = repository.saveCampaign(
            Campaign(
                name = info.name, intro = info.intro, targetCents = info.targetCents, startAt = info.startAt,
                payToName = info.payToName, payToNumber = info.payToNumber, footer = info.footer, nameDisplay = info.nameDisplay,
                showAmounts = info.showAmounts, kind = info.kind.ifBlank { CampaignKind.HARAMBEE }, duesPeriod = info.duesPeriod,
                expectedCents = info.expectedCents, template = info.template,
            ),
        )
        repository.setSharing(id, joined.id, parsed.key, joined.publicId)
        syncCampaign(id)
        schedule(context)
        return id
    }

    fun teamCode(campaign: Campaign): String? {
        val key = if (campaign.isShareOwner) settings.teamKey(campaign.id) else campaign.shareKey
        return key?.let { ShareClient.teamCode(settings.shareServer.value.value, campaign.shareId ?: return null, it) }
    }

    fun publicLink(campaign: Campaign) = campaign.publicId?.let { client().publicLink(it) }

    private suspend fun publicHtml(c: Campaign): String {
        val rows = repository.contributions(c.id).first()
        val collectors = repository.collectors(c.id).first()
        val spending = CampaignData.spending(repository.expenses(c.id).first())
        return PublicPage.html(
            PublicPageData(
                name = c.name, intro = c.intro, payTo = CampaignData.payTo(c, collectors),
                tally = CampaignData.tally(rows, c).copy(spending = spending.takeIf { it.totalOutCents > 0 }),
                lines = CampaignData.lines(rows, c), showAmounts = c.showAmounts, updatedAt = System.currentTimeMillis(), live = true,
            ),
        )
    }

    companion object {
        private const val WORK = "harambee-sync"

        /** Background sync every 15 minutes while any Harambee is shared. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = applicationContext.container.sync
        if (applicationContext.container.repository.sharedCampaigns().isEmpty()) return Result.success()
        return runCatching { sync.syncAll(notify = true) }.fold({ Result.success() }, { Result.retry() })
    }
}
