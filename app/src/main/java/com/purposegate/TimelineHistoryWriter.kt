package com.purposegate

import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Batches service checkpoints without changing the format of stored records or backups. */
internal object TimelineHistoryWriter {
    private data class Pending<T>(val value: T, val onlyExisting: Boolean, val done: (Boolean) -> Unit)
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val lock = Any()
    private var scheduled = false
    private val activity = mutableListOf<Pending<DailyActivityRecord>>()
    private val screen = mutableListOf<Pending<ScreenUseSession>>()

    fun activity(context: Context, row: DailyActivityRecord, onlyExisting: Boolean, done: (Boolean) -> Unit) {
        synchronized(lock) {
            activity += Pending(row, onlyExisting, done)
            schedule(context.applicationContext)
        }
    }

    fun screen(context: Context, row: ScreenUseSession, onlyExisting: Boolean, done: (Boolean) -> Unit) {
        synchronized(lock) {
            screen += Pending(row, onlyExisting, done)
            schedule(context.applicationContext)
        }
    }

    // The cleanup caller and flusher both hold PurposeGateStore's monitor.
    fun discardCleared(context: Context, from: Long, until: Long) {
        fun removed(at: Long, end: Long = at) = at < until && end >= from
        synchronized(lock) {
            val removedActivity = activity.filter { removed(it.value.at) }.toSet()
            val removedScreen = screen.filter { removed(it.value.start, it.value.end) }.toSet()
            activity.removeAll(removedActivity)
            screen.removeAll(removedScreen)
            removedActivity.forEach { context.mainExecutor.execute { it.done(false) } }
            removedScreen.forEach { context.mainExecutor.execute { it.done(false) } }
        }
    }

    private fun schedule(context: Context) {
        if (scheduled) return
        scheduled = true
        worker.schedule({ flush(context) }, 250L, TimeUnit.MILLISECONDS)
    }

    fun flush(context: Context) {
        synchronized(PurposeGateStore) {
            val (activities, screens) = synchronized(lock) {
                scheduled = false
                val batches = activity.toList() to screen.toList()
                activity.clear()
                screen.clear()
                batches
            }
            if (activities.isEmpty() && screens.isEmpty()) return
            val result = runCatching {
                PurposeGateStore.saveTimelineCheckpoints(context,
                    activities.map { it.value to it.onlyExisting },
                    screens.map { it.value to it.onlyExisting })
            }.onFailure { android.util.Log.e("PurposeGateHistory", "Unable to write timeline checkpoints", it) }.getOrNull()
            activities.forEachIndexed { index, row -> context.mainExecutor.execute { row.done(result?.first?.get(index) == true) } }
            screens.forEachIndexed { index, row -> context.mainExecutor.execute { row.done(result?.second?.get(index) == true) } }
        }
    }
}
