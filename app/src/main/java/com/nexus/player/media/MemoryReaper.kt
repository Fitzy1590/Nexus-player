package com.nexus.player.media

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** SPEC §17: after the UI has been stopped for [DELAY_MIN] min, release the player and its buffers. Room resume rows are never touched. */
object MemoryReaper {
    const val DELAY_MIN = 3L
    private const val WORK = "nexus_memory_reaper"

    /** Set by the foreground activity; runs on the main thread. */
    @Volatile var onReap: (() -> Unit)? = null

    fun schedule(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            WORK, androidx.work.ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<NexusMemoryReaperWorker>().setInitialDelay(DELAY_MIN, TimeUnit.MINUTES).build(),
        )
    }

    fun cancel(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
    }
}

class NexusMemoryReaperWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        Handler(Looper.getMainLooper()).post {
            MemoryReaper.onReap?.invoke()
            System.gc() // hint only; the runtime decides
        }
        return Result.success()
    }
}
