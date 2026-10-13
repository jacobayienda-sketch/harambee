package com.harambee.tracker.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.harambee.tracker.container
import com.harambee.tracker.core.MpesaParser
import com.harambee.tracker.data.Status
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Once a day, at the treasurer's chosen time: "N new contributions since your last update — share them". */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = applicationContext.container
        if (!container.settings.dailyReminder.value.value) return Result.success()
        for (campaign in container.repository.campaigns.first().filter { it.isActive }) {
            val since = campaign.lastSharedAt ?: 0L
            val fresh = container.repository.contributions(campaign.id).first()
                .filter { it.contribution.status == Status.COUNTED && (it.contribution.countedAt ?: it.contribution.createdAt) > since }
            if (fresh.isNotEmpty()) container.notifier.showShareReminder(campaign, fresh.size, fresh.sumOf { it.contribution.amountCents })
        }
        return Result.success()
    }

    companion object {
        private const val WORK = "harambee-daily-reminder"

        /** (Re)schedules the reminder for [minutesOfDay] (Nairobi time), or cancels it. */
        fun schedule(context: Context, enabled: Boolean, minutesOfDay: Long) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK)
                return
            }
            val now = ZonedDateTime.now(MpesaParser.NAIROBI)
            var next = now.toLocalDate().atStartOfDay(MpesaParser.NAIROBI).plusMinutes(minutesOfDay)
            if (!next.isAfter(now)) next = next.plusDays(1)
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(Duration.between(now, next).toMillis(), TimeUnit.MILLISECONDS)
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
