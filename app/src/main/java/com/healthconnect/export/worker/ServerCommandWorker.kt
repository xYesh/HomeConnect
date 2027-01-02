package com.healthconnect.export.worker

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.healthconnect.export.data.ExportConfig
import com.healthconnect.export.data.SmsOtpMode
import com.healthconnect.export.repository.HealthConnectRepository
import com.healthconnect.export.repository.LocalExportRepository
import com.healthconnect.export.repository.ServerCommandRepository
import com.healthconnect.export.repository.SmsRepository
import com.healthconnect.export.repository.SmsRulesRepository
import com.healthconnect.export.repository.UsageRepository
import com.healthconnect.export.repository.WebhookRepository
import com.healthconnect.export.repository.WebhookResult
import com.healthconnect.export.util.ExportForegroundNotifier
import com.healthconnect.export.util.ExportSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Polls the configured command URL for export requests from the user's server
 * and executes them: export the requested date range (health + SMS with the
 * command's or the app's OTP mode/rules), save it locally and POST it to the
 * webhook with the command id so the server can close the request. An empty
 * range is posted too — the server needs to know those days really have no data.
 */
class ServerCommandWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    companion object {
        const val WORK_NAME = "server_commands"
        private const val TAG = "ServerCommandWorker"
        private const val POLL_MINUTES = 30L
        private const val MAX_COMMANDS_PER_RUN = 10
        private const val MAX_RANGE_DAYS = 400L

        fun schedule(
            context: Context,
            config: ExportConfig,
        ) {
            if (config.commandUrl.isBlank() || config.webhookUrl.isBlank()) {
                cancel(context)
                return
            }
            val request =
                PeriodicWorkRequestBuilder<ServerCommandWorker>(POLL_MINUTES, TimeUnit.MINUTES)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
                    .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }

    internal var healthRepo = HealthConnectRepository(applicationContext)
    internal var localRepo = LocalExportRepository(applicationContext)
    internal var smsRepo = SmsRepository(applicationContext)
    internal var usageRepo = UsageRepository(applicationContext)
    internal var webhookRepo = WebhookRepository(applicationContext)
    internal var commandRepo = ServerCommandRepository(applicationContext)

    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val config = ExportSettings.loadConfig(applicationContext)
            if (config.commandUrl.isBlank() || config.webhookUrl.isBlank()) return@withContext Result.success()

            val commands =
                try {
                    commandRepo.fetch(config.commandUrl, config.webhookAuthToken)
                } catch (e: Exception) {
                    Log.w(TAG, "poll failed: ${e.message}")
                    return@withContext Result.success()
                }
            val pending = commands.filterNot { commandRepo.isHandled(it.id) }.take(MAX_COMMANDS_PER_RUN)
            if (pending.isEmpty()) return@withContext Result.success()

            ExportForegroundNotifier.promoteToForeground(this@ServerCommandWorker)

            for (cmd in pending) {
                val start = parseDate(cmd.start) ?: continue
                val end = parseDate(cmd.end) ?: continue
                if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) >= MAX_RANGE_DAYS) continue

                val includeSms = cmd.includeSms ?: config.includeSms
                val otpMode = cmd.otpMode?.let { name -> SmsOtpMode.entries.firstOrNull { it.name == name } } ?: config.smsOtpMode
                val effective = config.copy(includeSms = includeSms, smsOtpMode = otpMode)
                try {
                    val rules = SmsRulesRepository.rulesFor(applicationContext, effective)
                    val records =
                        usageRepo.attach(
                            smsRepo.attach(
                                healthRepo.readPeriodInBatch(
                                    startDate = start,
                                    endDate = end,
                                    types = config.enabledTypes,
                                    selectedSourcePackage = config.selectedSourcePackage,
                                ),
                                start,
                                end,
                                includeSms,
                                otpMode,
                                rules,
                            ),
                            start,
                            end,
                            config.includeUsage,
                        )
                    val withData = records.filter { it.hasAnyData() }
                    if (withData.isNotEmpty()) localRepo.saveRecords(withData, config)
                    val result = webhookRepo.sendRecords(config.webhookUrl, withData, config.webhookAuthToken, cmd.id)
                    if (result is WebhookResult.Success) {
                        commandRepo.markHandled(cmd.id)
                    } else {
                        Log.w(TAG, "upload for command ${cmd.id} failed: ${(result as WebhookResult.Error).message}")
                        return@withContext Result.retry()
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "no permission for command ${cmd.id}: ${e.message}")
                    return@withContext Result.retry()
                } catch (e: Exception) {
                    Log.w(TAG, "command ${cmd.id} failed: ${e.message}")
                    return@withContext Result.retry()
                }
            }
            Result.success()
        }

    private fun parseDate(raw: String?): LocalDate? =
        try {
            raw?.let { LocalDate.parse(it.take(10)) }
        } catch (_: Exception) {
            null
        }
}
