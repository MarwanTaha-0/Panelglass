package com.smnexstudio.panelglass.feature.studio.translate

import com.smnexstudio.panelglass.core.ui.westernDigits
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.text.format.DateUtils
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.engine.local.BackendFallback
import com.smnexstudio.panelglass.core.engine.local.LocalEngines
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.feature.studio.R
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import com.smnexstudio.panelglass.core.ui.R as UiR

/**
 * Keeps a Studio run alive while the app is in the background: a foreground service for as long as a chapter run is
 * active, with its progress in a notification (Pause or Resume, Cancel; a tap opens the chapter). It holds a partial
 * wake lock while the run works, so it goes on with the screen off, and lets it go while the run waits. It only hosts
 * the run: [StudioTranslator] does the work.
 *
 * A batch ([StudioBatchRunner]) is what it stays up for as well: between two chapters of a batch there is a moment with
 * no chapter run at all, and stopping there would drop the notification, the wake lock and the foreground state in the
 * middle of the user's batch. The service therefore stops only when neither a chapter run nor a batch is going.
 */
@AndroidEntryPoint
class StudioRunService : Service() {
    @Inject lateinit var translator: StudioTranslator
    @Inject lateinit var repo: StudioRepository
    @Inject lateinit var batch: StudioBatchRunner
    @Inject lateinit var engines: LocalEngines

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var watching = false
    private val titles = HashMap<Long, String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        RunNotifications.createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every start must be answered with startForeground, the action ones too (Android stops an app that does not).
        val run = translator.runs.value.values.firstOrNull { it.active }
        ServiceCompat.startForeground(
            this, RunNotifications.ID,
            RunNotifications.build(this, run, titles[run?.chapterId].orEmpty(), translator.userPaused.value, batch.queue.value),
            FOREGROUND_TYPE,
        )
        // The note that says the run has no service behind it stops being true here.
        RunNotifications.withdrawRefused(this)
        val chapterId = run?.chapterId
        // A wait that was still running when the process died is not resumed here: the batch stays stopped with its
        // problem row, and he carries it on with Try again when he is ready for it.
        batch.dropStaleAutoRetry()
        // A batch's pause belongs to the batch and not only to the translator: it is written into the record, so a
        // process killed while the batch waits comes back paused instead of reading as a batch that was cut short and
        // asking to be resumed. The screen's own pause already does this; the notification used to leave the record
        // saying "going".
        val inBatch = batch.queue.value?.active == true
        when (intent?.action) {
            ACTION_PAUSE -> if (inBatch) batch.pause() else translator.pause()
            ACTION_RESUME -> if (inBatch) batch.resume() else translator.resume()
            // A batch is not stopped from the notification: he asked to be asked every time, and the question has two
            // answers that do different things to his library. The app comes up on the question instead. A single chapter
            // run has no such question, and stops here as it always did.
            ACTION_CANCEL -> if (inBatch) askCancel() else if (chapterId != null) translator.cancel(chapterId)
        }
        if (!watching) {
            watching = true
            scope.launch {
                combine(translator.runs, translator.userPaused, batch.queue) { runs, paused, queue ->
                    Triple(runs.values.firstOrNull { it.active }, paused, queue)
                }.distinctUntilChanged().collect { (run, paused, queue) -> show(run, paused, queue) }
            }
            // A model that could not load where Settings asked runs elsewhere instead: said once, so a choice that cannot
            // be honoured is never a silent change of where the phone is working.
            scope.launch {
                engines.fallback.collect { why ->
                    if (why == null) return@collect
                    RunNotifications.fellBack(this@StudioRunService, why)
                    engines.fallback.value = null
                }
            }
        }
        return START_NOT_STICKY
    }

    /**
     * The notification's Cancel on a batch: the question comes up in the app.
     *
     * A service cannot draw a sheet, and a batch stopped from the notification is exactly the case he asked to be asked
     * about. The app is brought to the front on the screen that holds the question, which is also where either answer is
     * carried out; the notification stays up, because nothing has stopped yet.
     */
    private fun askCancel() {
        batch.askCancel()
        val open = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_ASK_CANCEL, true)
        }
        if (open != null) runCatching { startActivity(open) }
    }

    private suspend fun show(run: ChapterRun?, userPaused: Boolean, queue: BatchQueue?) {
        // Between two chapters of a batch there is no chapter run, and the batch is exactly what the user asked to keep
        // going: the service stays up for it, with the batch's own progress, instead of stopping and starting again.
        //
        // A batch the user paused is the opposite: nothing is running, nothing is waiting on the network, and a
        // foreground service left up would keep a notification over a device that is doing no work. Pausing therefore
        // takes the service, the notification and the wake lock down; the record in DataStore is what carries the batch
        // across a kill, and resuming starts the service again. The app is in the foreground when he pauses, so
        // stopping here never costs the batch its process.
        if (shouldStopService(userPaused, run, queue)) {
            releaseWakeLock()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            // Nothing is running any more, so a note about a run that had to go on without a service is about work
            // that is over: it is taken down with the progress notification rather than left on the shade for good.
            RunNotifications.withdrawRefused(this)
            stopSelf()
            return
        }
        val working = if (run != null) run.paused == null else queue?.paused != true
        // The lock is held for a batch between its chapters too: the batch exists, the work is not finished, and the gap
        // between one chapter and the next is exactly when the phone would otherwise sleep through the next copy.
        if (working || queue != null) holdWakeLock() else releaseWakeLock()
        val title = if (run != null) titles.getOrPut(run.chapterId) { titleOf(run.chapterId) } else getString(UiR.string.studio_run_channel)
        getSystemService(NotificationManager::class.java)
            .notify(RunNotifications.ID, RunNotifications.build(this, run, title, userPaused, queue))
    }

    private suspend fun titleOf(chapterId: Long): String {
        val chapter = repo.getChapter(chapterId) ?: return ""
        val manga = repo.getManga(chapter.mangaId)?.title.orEmpty()
        val number = chapter.numberLabel?.let { getString(UiR.string.studio_chapter_label, it) }
        return listOfNotNull(manga.takeIf { it.isNotBlank() }, number ?: chapter.title.takeIf { it.isNotBlank() }).joinToString(" · ")
    }

    private fun holdWakeLock() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Panelglass:studio-run").also { it.setReferenceCounted(false); wakeLock = it }
        // Renewed at every page; the timeout only matters if this service were stopped without onDestroy.
        lock.acquire(WAKE_LOCK_MS)
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PAUSE = "com.smnexstudio.panelglass.studio.PAUSE"
        const val ACTION_RESUME = "com.smnexstudio.panelglass.studio.RESUME"
        const val ACTION_CANCEL = "com.smnexstudio.panelglass.studio.CANCEL"
        /** Extra on the launch intent: the chapter whose run the notification shows. */
        const val EXTRA_CHAPTER = "studio_chapter"

        /** Extra on the launch intent: the notification's Cancel, so the app opens on the question it asks. */
        const val EXTRA_ASK_CANCEL = "studio_ask_cancel"
        private const val WAKE_LOCK_MS = 30 * 60 * 1000L
        private val FOREGROUND_TYPE =
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
    }
}

/**
 * Whether [StudioRunService] has something to stay up for: a chapter run, or a batch that is still working through its
 * chapters. A batch outlives each of its chapter runs, and that is the gap the service must not mistake for the end.
 */
internal fun keepsRunning(run: ChapterRun?, batch: BatchQueue?): Boolean = run != null || batch?.active == true

/**
 * Whether the run service takes itself down.
 *
 * A batch that exists at all keeps it up, whether or not a chapter of it is running at this instant: `keepsRunning`
 * asks `batch.active`, and there is a moment at a chapter boundary - the finished chapter marked done, the next not yet
 * queued - where nothing is active while the batch is very much alive. Stopping there took the notification and the
 * wake lock away from a batch that was going, and the next chapter then asked Android for a foreground service from the
 * background, which Android refuses. Only the user's own pause, or no batch and no run at all, takes it down.
 */
internal fun shouldStopService(userPaused: Boolean, run: ChapterRun?, batch: BatchQueue?): Boolean =
    userPaused || (run == null && batch == null)

/** Starts [StudioRunService] when a run starts: the user just tapped Translate, so the app is in the foreground. */
@Singleton
class StudioRunStarter @Inject constructor(@ApplicationContext private val context: Context) : RunHost {
    override fun started(chapterId: Long) {
        // A start can be refused: Android turns a foreground service away from an app in the background, and a batch
        // reaches its next chapter from exactly there. Swallowing that left the batch running with no notification and
        // no wake lock, so the system could stop the app mid-chapter and nothing was said to anyone.
        if (attempt() == null) return
        // One more try: the refusal that matters (the app has just gone to the background) will not clear here, but a
        // start that failed on a one-off - the service being replaced, the system busy - lands the second time.
        val failure = attempt() ?: return
        // Named in full: a refusal here is the one fact that tells a batch stopped by the system apart from a batch that
        // stopped itself, and it is what the next report from a phone has to be able to say.
        Log.w(
            TAG,
            "run service refused chapter=$chapterId error=${failure::class.java.simpleName} message=${failure.message}",
        )
        RunNotifications.refused(context, chapterId)
    }

    /** The start, and why it was refused; null when the service took it. */
    private fun attempt(): Throwable? = runCatching {
        ContextCompat.startForegroundService(context, Intent(context, StudioRunService::class.java))
    }.exceptionOrNull()

    private companion object {
        const val TAG = "StudioRunStarter"
    }
}

/** The run's notification: what it is doing, or why it waits, with its progress and actions. */
internal object RunNotifications {
    const val ID = 4201
    const val CHANNEL = "studio_runs"
    /** The run going on with nothing keeping it alive: its own notification, so it does not read as the run's progress. */
    const val REFUSED_ID = 4202
    /** A model that could not load where Settings asked; one at a time, and it goes when he taps it. */
    const val FALLBACK_ID = 4203

    fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL, context.getString(UiR.string.studio_run_channel), NotificationManager.IMPORTANCE_LOW)
            .apply { description = context.getString(UiR.string.studio_run_channel_note) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** The line under the title: the page in progress, why the run waits, or that it pauses after this page. */
    fun status(
        context: Context, run: ChapterRun?, userPaused: Boolean = false, batch: BatchQueue? = null,
    ): String = westernDigits(when {
        run == null && batch != null && batch.active -> batchText(context, batch)
        // Nothing is queued and no chapter has begun: the run is starting, not waiting for another chapter.
        run == null && batch == null -> context.getString(UiR.string.studio_starting)
        run == null -> context.getString(UiR.string.studio_waiting)
        run.paused != null -> pausedText(context, run.paused)
        userPaused -> context.getString(UiR.string.studio_pausing)
        run.phase == RunPhase.READING -> context.getString(UiR.string.studio_reading_progress, run.done + 1, run.total)
        run.phase == RunPhase.TRANSLATING -> context.getString(UiR.string.studio_translating_progress, run.done + 1, run.total)
        run.phase == RunPhase.CLEANING -> context.getString(UiR.string.studio_cleaning_progress, run.done + 1, run.total)
        else -> context.getString(UiR.string.studio_waiting)
    })

    /**
     * The batch's line: which chapter of how many, the pages done of the batch's pages with the percentage, and a rough
     * time left once a page has been timed. It is the line shown between two chapters of a batch.
     */
    fun batchText(context: Context, batch: BatchQueue): String = buildList {
        add(context.getString(UiR.string.studio_batch_chapter, batch.position, batch.size))
        add(context.getString(UiR.string.studio_batch_pages, batch.pagesDone, batch.pagesTotal, batch.percent()))
        // The estimate comes from the run's own page times, so nothing here needs the clock.
        batch.etaSeconds()?.let { add(context.getString(UiR.string.studio_batch_left, DateUtils.formatElapsedTime(it))) }
    }.joinToString(" · ").let(::westernDigits)

    /** The line under the title for a run that waits, from the one place the words for a pause live. */
    fun pausedText(context: Context, reason: PauseReason): String {
        val id = pauseTextRes(reason)
        return if (reason == PauseReason.BATTERY_LOW) context.getString(id, RunRules.LOW_BATTERY) else context.getString(id)
    }

    fun build(
        context: Context, run: ChapterRun?, title: String, userPaused: Boolean = false, batch: BatchQueue? = null,
    ): Notification {
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.apply { run?.let { putExtra(StudioRunService.EXTRA_CHAPTER, it.chapterId) }; addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP) }
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_studio_run)
            .setContentTitle(title.ifBlank { context.getString(UiR.string.studio_run_channel) })
            .setContentText(status(context, run, userPaused, batch))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        open?.let { builder.setContentIntent(PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) }
        if (run != null) {
            if (run.total > 0) builder.setProgress(run.total, run.done, false) else builder.setProgress(0, 0, true)
            val paused = userPaused || run.paused == PauseReason.USER
            builder.addAction(
                0, context.getString(if (paused) UiR.string.action_resume else UiR.string.action_pause),
                action(context, if (paused) StudioRunService.ACTION_RESUME else StudioRunService.ACTION_PAUSE, 1),
            )
            builder.addAction(0, context.getString(UiR.string.action_cancel), action(context, StudioRunService.ACTION_CANCEL, 2))
        } else if (batch != null && batch.active) {
            if (batch.pagesTotal > 0) builder.setProgress(batch.pagesTotal, batch.pagesDone, false) else builder.setProgress(0, 0, true)
            val paused = batch.paused
            builder.addAction(
                0, context.getString(if (paused) UiR.string.action_resume else UiR.string.action_pause),
                action(context, if (paused) StudioRunService.ACTION_RESUME else StudioRunService.ACTION_PAUSE, 1),
            )
            builder.addAction(0, context.getString(UiR.string.action_cancel), action(context, StudioRunService.ACTION_CANCEL, 2))
        }
        return builder.build()
    }

    /**
     * Says the run is going on with no service behind it, so the user can keep the app open instead of losing the batch
     * to the system halfway through a chapter. Shown when Android refuses to start the service at all.
     */
    fun refused(context: Context, chapterId: Long) {
        createChannel(context)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.apply { putExtra(StudioRunService.EXTRA_CHAPTER, chapterId); addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP) }
        val text = context.getString(R.string.studio_run_refused_text)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_studio_run)
            .setContentTitle(context.getString(R.string.studio_run_refused_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        open?.let { builder.setContentIntent(PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) }
        val manager = context.getSystemService(NotificationManager::class.java)
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        // A user who turned notifications off cannot be told this way; the warning in the log is what is left.
        if (!allowed) return
        manager.notify(REFUSED_ID, builder.build())
    }

    /**
     * Takes the "no service behind it" note down.
     *
     * [refused] is posted when Android turns the service away, and until now nothing ever withdrew it: it stayed on the
     * shade describing a run that had long finished, with no way to tell it from one that is still going.
     */
    fun withdrawRefused(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(REFUSED_ID) }
    }

    /**
     * Says the model ran somewhere other than where Settings › Models asked, once. A chosen backend that cannot load and
     * quietly runs elsewhere is the kind of thing he would only find out from a hotter phone and a slower page.
     */
    fun fellBack(context: Context, why: BackendFallback) {
        createChannel(context)
        val text = context.getString(
            if (why == BackendFallback.FROM_CPU) R.string.studio_backend_fallback_cpu else R.string.studio_backend_fallback_gpu,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_studio_run)
            .setContentTitle(context.getString(R.string.studio_backend_fallback_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        open?.let { builder.setContentIntent(PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) }
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!allowed) return
        context.getSystemService(NotificationManager::class.java).notify(FALLBACK_ID, builder.build())
    }

    private fun action(context: Context, name: String, code: Int): PendingIntent = PendingIntent.getService(
        context, code, Intent(context, StudioRunService::class.java).setAction(name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
