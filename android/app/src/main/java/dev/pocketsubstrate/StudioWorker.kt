package dev.pocketsubstrate

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class StudioWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = serial.withLock {
        val key = inputData.getString("key") ?: return Result.failure()
        withContext(Dispatchers.Main.immediate) {
            HostController.get(applicationContext).runTask(key)
        }
        Result.success()
    }

    companion object {
        // The unique chain preserves submission order. Guard against overlapping retries.
        private val serial = Mutex()
        fun schedule(context: Context, key: String) {
            val request = OneTimeWorkRequestBuilder<StudioWorker>()
                .setInputData(workDataOf("key" to key))
                .apply { if (android.os.Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("studio-queue", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
