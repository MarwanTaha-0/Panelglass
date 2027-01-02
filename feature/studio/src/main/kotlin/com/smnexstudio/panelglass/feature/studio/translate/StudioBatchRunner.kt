package com.smnexstudio.panelglass.feature.studio.translate

import androidx.annotation.VisibleForTesting
import android.util.Log
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.feature.studio.glossary.AutoGlossaryBuilder
import com.smnexstudio.panelglass.core.model.BatchProblem
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.PageFailure
import com.smnexstudio.panelglass.core.model.ProblemKind
import com.smnexstudio.panelglass.core.model.SaveFailure
import com.smnexstudio.panelglass.core.model.StudioStage
import com.smnexstudio.panelglass.core.engine.KeyBlocks
import com.smnexstudio.panelglass.core.model.BatchQueue
import com.smnexstudio.panelglass.core.model.BatchSource
import com.smnexstudio.panelglass.core.model.BatchStatus
import com.smnexstudio.panelglass.feature.studio.source.ChapterCopier
import com.smnexstudio.panelglass.core.model.RunLog
import com.smnexstudio.panelglass.feature.studio.source.ChapterSave
import com.smnexstudio.panelglass.feature.studio.source.SourceGone
import com.smnexstudio.panelglass.feature.studio.batch.BatchHold
import com.smnexstudio.panelglass.feature.studio.source.ChapterWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Translates a list of chapters one after another, in the order they were picked.
 *
 * It owns no translation work of its own: each chapter is handed to [StudioTranslator], which already runs one chapter
 * at a time behind its own mutex, and the runner only waits for that chapter's run to leave the active phases before
 * starting the next. That is what keeps a batch from starting a second run behind the editor's back and from holding
 * the translator's mutex itself, which would starve the editor's own actions ([StudioTranslator.retranslateBubble],
 * [StudioTranslator.cleanPage]) for as long as a whole batch lasted.
 *
 * The queue lives in [SettingsRepository] (DataStore, JSON), so a batch survives a crash, a process kill or a reboot:
 * it comes back at the same chapter, and that chapter's run resumes at the first page missing a stage. Pause is the
 * translator's own gate (effective at the next page), so a batch pauses inside a page's work and never mid-page.
 */
@Singleton
class StudioBatchRunner @Inject constructor(
    private val translator: StudioTranslator,
    private val repo: StudioRepository,
    private val settings: SettingsRepository,
    private val saver: ChapterWriter = ChapterWriter.None,
    private val copier: ChapterCopier = ChapterCopier.None,
    /** What an export asks before it starts: the chapters this runner holds, live rather than from the record. */
    private val hold: BatchHold = BatchHold(),
    /**
     * The series' automatic glossary, run once a series has enough finished chapters; null where nothing asks for it (a
     * test that only drives chapters), and never in the way of the batch itself.
     */
    private val glossaryBuild: AutoGlossaryBuilder? = null,
    /** Which of his keys may not be tried. A new run gives every key its chance again. */
    private val blocks: KeyBlocks = KeyBlocks(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Cancels the work this runner started and waits for it to be gone.
     *
     * The app never calls it: a runner lives as long as the process does. A test that closes the database the runner
     * was reading calls it first, because a drive still writing its bookkeeping when the database goes fails on its own
     * thread, after the test has ended, and Gradle reports that failure against whichever test is running by then.
     */
    internal suspend fun shutdown() {
        (scope.coroutineContext[Job] ?: return).cancelAndJoin()
    }

    private val _queue = MutableStateFlow<BatchQueue?>(null)

    /** The batch as it is going: the run service reads it to stay up between chapters, the UI to show progress. */
    val queue: StateFlow<BatchQueue?> = _queue.asStateFlow()

    private val _cancelAsked = MutableStateFlow(false)

    /**
     * Whether the cancel question is up.
     *
     * It is kept here rather than on a screen because the notification's own Cancel asks the same question, and a
     * notification has no screen behind it: the sheet that carries the two answers reads this, whichever asked.
     */
    val cancelAsked: StateFlow<Boolean> = _cancelAsked.asStateFlow()

    /** Raises the cancel question for the batch that is going. Nothing stops until it is answered. */
    fun askCancel() {
        if (_queue.value?.active == true) _cancelAsked.value = true
    }

    /** The question answered with "keep it running": nothing is stopped. */
    fun keepRunning() {
        _cancelAsked.value = false
    }

    /**
     * Takes the cancel question down because the batch it was asked about is no longer the one on screen.
     *
     * The question is about one batch and is asked before anything is stopped, so it stays up while that batch ends and
     * the one behind it takes the room. Left up it is a question about a batch that is gone, drawn over the batch he is
     * now looking at, and the answer stops that one - the batch he never asked about. It ends where the batch does.
     */
    private fun endCancelQuestion() {
        _cancelAsked.value = false
    }

    private val _waiting = MutableStateFlow<List<BatchQueue>>(emptyList())

    /**
     * The batches started while another was going, oldest first. Each runs when the one before it ends, whether that end
     * was a finish, a failure or a cancel: a batch he started is work he asked for, and it used to be dropped instead.
     */
    val waiting: StateFlow<List<BatchQueue>> = _waiting.asStateFlow()

    /**
     * Runs between reading the head of the waiting list and claiming the room for it, so a test can land a cancel in
     * that window instead of hoping to catch it. Nothing in the app sets it.
     */
    internal var beforeClaim: (() -> Unit)? = null

    /**
     * Runs between [cancel]'s read of the queue and the driver it stops, so a test can end the drive in that window
     * instead of hoping to catch it. Nothing in the app sets it.
     */
    internal var beforeCancelStops: (() -> Unit)? = null

    /**
     * Runs just before [start] adds a batch to the waiting list, so a test can hold one start there while another
     * finishes. Nothing in the app sets it.
     */
    internal var beforeWaitingAdd: (() -> Unit)? = null

    /**
     * Runs between a removal's read of the waiting list and the write that replaces it, so a test can land a start in
     * that window. Nothing in the app sets it.
     */
    internal var beforeWaitingRemove: (() -> Unit)? = null

    /** Opens the final publish window for the cancellation ordering test. Nothing in the app sets it. */
    @VisibleForTesting
    internal var beforeFinishPublish: (() -> Unit)? = null

    /** Runs between reading the stamps in use and returning one. Nothing in the app sets it. */
    internal var beforeUniqueStamp: (() -> Unit)? = null

    /** Serializes the writes of the waiting list, so the record ends at the last list rather than at the last writer. */
    private val waitingWrites = Mutex()

    /**
     * Serializes every write of the batch record, so the record ends at the newest queue rather than at the last writer.
     *
     * Some writes wait for the record and some are fired from a launched coroutine, and a fired one could land after a
     * write that came later with an older queue: the record a killed process comes back to was then one the app had
     * already moved past.
     */
    private val recordWrites = Mutex()
    private var waitingRestored = false

    /**
     * Publishes the waiting list and writes it down beside the running batch's record.
     *
     * The record is written from the flow rather than from the list the caller passed: two changes in a row then end at
     * the last one instead of racing to write an older list over it.
     */
    private fun setWaiting(list: List<BatchQueue>) {
        _waiting.value = list
        writeWaiting()
    }

    /** Writes the waiting list as it is now; the write is serialised so the last change is the one on disk. */
    private fun writeWaiting() {
        scope.launch { waitingWrites.withLock { settings.setStudioBatchWaiting(_waiting.value) } }
    }

    /**
     * Brings back the batches a killed process left waiting, once.
     *
     * Once, and only into an empty list: a list he has changed since in memory is never written over by the record it
     * came from. Nothing is started here - a batch spends the engine's time, so [pendingResume] offers it and he decides.
     */
    private suspend fun restoreWaiting() {
        if (waitingRestored) return
        waitingRestored = true
        if (_waiting.value.isNotEmpty()) return
        val saved = settings.studioBatchWaiting()
        if (saved.isNotEmpty()) _waiting.value = saved
    }

    /** Guards starting and stopping; the translator's own mutex is never taken here. */
    private val one = Mutex()
    private var job: Job? = null

    private val _driveEnds = MutableStateFlow(0)

    /**
     * How many drives have ended.
     *
     * A cancel is a request, not a wait: [queue] reads inactive while the driver is still finishing and the record is
     * still being written, so anything that asks whether a batch is waiting has to hear when the drive is really gone
     * rather than when it was asked to stop.
     */
    val driveEnds: StateFlow<Int> = _driveEnds

    /**
     * The driver in the field, so a test can say which batch's drive a press stopped. Nothing in the app reads it, and
     * it is the field itself rather than a copy: a test compares the instance before a handover with the one after.
     */
    internal val driverForTest: Job? get() = job

    /** The clock, so a test can place the batch's start and read its estimate. */
    internal var now: () -> Long = System::currentTimeMillis

    /** The waits before a refused batch carries on by itself, so a test does not sit through sixty seconds. */
    internal var autoRetrySeconds: List<Int> = AUTO_RETRY_SECONDS

    /**
     * How long a page-level press waits for the running batch to reach a page boundary before it stops it anyway.
     *
     * A page is seconds, and the boundary is what makes the stop free: the page it was on is finished and saved rather
     * than dropped in the middle of a request he paid for. A run that has not parked by the end of this is one that
     * cannot, and the press is not worth the wait.
     */
    internal var yieldParkMs: Long = 30_000

    /** Told when a paused batch carries on, so the run service comes back with it. */
    private var host: RunHost = RunHost.NONE

    /** A wait before a batch the provider refused carries on by itself. */
    data class AutoRetry(
        /** Which refusal this is: the first wait, or the second. The third refusal stops for good. */
        val attempt: Int,
        /** Seconds still to wait, counting down. The sheet draws it and can stop it. */
        val secondsLeft: Int,
        /** The chapters the refusal left behind, which is what the retry carries on. */
        val chapterIds: List<Long>,
    )

    private val _autoRetry = MutableStateFlow<AutoRetry?>(null)

    /**
     * The wait in progress, or null. A provider that refused the batch is waited out rather than left for the user to
     * press: 60 seconds, then 240, then the row he presses himself. The wait lives in this process - closing the app
     * ends it, and the problem row is what is left, with Try again on it.
     */
    val autoRetry: StateFlow<AutoRetry?> = _autoRetry.asStateFlow()

    private var autoRetryJob: Job? = null

    /** How many times in a row the provider has refused this batch. A chapter that translates a page resets it. */
    private var refusals = 0

    @Inject fun bindRun(host: RunHost) {
        this.host = host
    }

    /**
     * The chapters the batch is working through, in order; empty when there is no batch. [folder] is the series folder
     * to write into when the gate sent the batch to the " trans" folder beside an existing one.
     */
    fun start(
        chapterIds: List<Long>,
        folder: String? = null,
        sources: Map<Long, BatchSource> = emptyMap(),
        sourceSeries: String? = null,
        beside: List<String> = emptyList(),
        replace: List<String> = emptyList(),
        pageTargets: Map<Long, List<Long>> = emptyMap(),
        /** The sheet's seam answer for this batch; null leaves it to the stored setting. */
        seams: Boolean? = null,
    ) {
        if (chapterIds.isEmpty()) return
        val queue = BatchQueue.of(chapterIds, uniqueStamp(), sources, pageTargets)
            .copy(folder = folder, sourceSeries = sourceSeries, beside = beside, replace = replace, seams = seams)
        try {
            // A batch started while another is going waits its turn instead of replacing it. Replacing it used to cancel
            // the running batch's driver and write the new queue over its record, which lost the rest of that batch
            // outright.
            //
            // The room check and the claim are one step, for the same reason [finish] is: they used to be a [busy] read
            // and then a write, and two starts - a batch from the screen and a retry read back from the record, say -
            // could both find the room empty, the second replacing the first. [updateAndGet] decides on the value it is
            // replacing and is retried if another writer got there first, so only one of them claims the empty queue
            // and the other waits.
            if (_queue.updateAndGet { cur -> if (cur?.active != true && job?.isActive != true) queue else cur } !== queue) {
                // Added against the value it replaces, not to a copy read a moment earlier: two starts that overlapped
                // each wrote back the list it had read, and the second one's batch went out of the queue, the waiting
                // list and the record together. The hook is kept where that read used to be, and is now only a place
                // for a test to stand; nothing can be lost there.
                beforeWaitingAdd?.invoke()
                _waiting.update { it + queue }
                writeWaiting()
                return
            }
            launchDrive(queue, resume = false)
        } finally {
            // The stamp is in a list now, so it is taken by the queue itself; until here it was only reserved.
            synchronized(stampLock) { reserved.remove(queue.startedAt) }
        }
    }

    /**
     * The lock the room is claimed under.
     *
     * [startNextWaiting] has two callers, and they run on different threads: the end of a drive, and a cancel that has
     * just published its stopped queue. Without the lock both could read the same head of the waiting list, and the one
     * that lost the claim would then find the list already emptied of that batch and take the room back off the batch
     * that had just claimed it, leaving a batch nobody drives holding it. Nothing under this lock suspends, so no other
     * work is held up by it.
     */
    private val claimLock = Any()

    /**
     * The lock a start takes: the stamp and the batch that carries it are one step under it.
     *
     * A lock of its own, not [claimLock]. The claim lock is held while [beforeClaim] runs, and one test stands there to
     * cancel a batch - so a start that took the same lock would wait for a claim that is waiting for it. Two locks, and
     * neither is taken while the other is held.
     */
    private val stampLock = Any()

    /** Stamps handed out that are not in a queue yet, so two starts in the same window cannot take the same one. */
    private val reserved = ArrayList<Long>()

    /**
     * Tells [hold] what this runner is holding, so an export asks the live queue instead of the record that lags it.
     *
     * Called wherever [_queue] is published. With no queue this feeds an empty set rather than leaving the last answer
     * in place: the process has run a batch, so "nothing is held" is the true answer and the record is not needed.
     */
    private fun publishHold() {
        val held = _queue.value?.items?.filter { it.status != BatchStatus.DONE }?.map { it.chapterId }?.toSet() ?: emptySet()
        hold.feed(held)
    }

    /**
     * Starts the batch that has waited longest, if any. Called when a drive ends for any reason, and by a cancel once
     * its stopped queue is published, so a batch queued behind a cancel or a failure still runs rather than sitting
     * there forever.
     */
    private fun startNextWaiting() {
        synchronized(claimLock) {
            while (true) {
                val next = _waiting.value.firstOrNull() ?: return
                beforeClaim?.invoke()
                // The room is claimed, not overwritten: a batch started while this drive was unwinding has already put
                // itself on [_queue], and writing [next] over it dropped that batch out of the queue, the waiting list
                // and the record all at once. The same compare-and-set [start] uses answers for both.
                if (_queue.updateAndGet { cur -> if (cur?.active == true) cur else next } !== next) return
                // The list is read again rather than assumed. This runs on the runner's own thread while a cancel comes
                // from the screen, so between the read above and this line the batch that was read can be gone and the
                // head of the list a different batch: dropping by position then removed the one behind it and started
                // the one he cancelled - the wrong batch on both sides of the same race. Dropped by the instance that
                // was claimed, the cancel takes the batch he pressed and nothing else, and the loop takes the next one.
                if (_waiting.value.none { it === next }) {
                    // Claimed and cancelled in the same window: the room is given back before the loop looks again, so
                    // a batch nobody wants is not left holding it.
                    _queue.compareAndSet(next, null)
                    continue
                }
                // Removed against the list it replaces, not from a copy read a moment earlier: a start that landed
                // between the read and the write had its batch written and then overwritten, gone from the queue, the
                // waiting list and the record together. The hook is kept where that read used to be; nothing can be
                // lost there now.
                beforeWaitingRemove?.invoke()
                _waiting.update { cur -> cur.filterNot { it === next } }
                writeWaiting()
                launchDrive(next, resume = false)
                return
            }
        }
    }

    /**
     * A stamp no batch on screen already carries.
     *
     * The stamp is a millisecond, and it is also the name a row cancels its batch by: two batches started inside the same
     * millisecond made one press of one row cancel the other batch as well. Raised past every stamp the queue and the
     * waiting list already hold, so it stays unique among the batches he can see.
     */
    /**
     * A stamp no other batch of this runner carries, reserved before it is used.
     *
     * The read of the stamps in use and the choice of a new one are one step, and the chosen stamp is reserved there so
     * a second start landing in the window before the first is queued still sees it as taken. The clock alone cannot
     * tell two starts made in the same millisecond apart. A press names its batch by this stamp, so a shared one makes
     * one press stop the wrong batch.
     *
     * [beforeUniqueStamp] runs after the lock is released: a test stands there to open the window, and a test that
     * paused while holding the lock would deadlock a start against a claim.
     */
    private fun uniqueStamp(): Long {
        val stamp = synchronized(stampLock) {
            val taken = (listOfNotNull(_queue.value) + _waiting.value).map { it.startedAt } + reserved
            val next = maxOf(now(), (taken.maxOrNull() ?: 0L) + 1)
            reserved += next
            next
        }
        beforeUniqueStamp?.invoke()
        return stamp
    }

    /** Drops the batches that are waiting, leaving the one that is running alone. */
    fun clearWaiting() {
        setWaiting(emptyList())
    }

    /**
     * Drops the batch that has been waiting since [startedAt], leaving the one that is running and the rest of the queue.
     *
     * By the stamp the batch was created with rather than by its place in the list: the list shifts as batches start,
     * and the row he pressed has to keep pointing at the batch he saw.
     */
    fun cancelWaiting(startedAt: Long) {
        val list = _waiting.value
        // One batch, not every batch with that stamp: the stamp is a millisecond, and two batches started inside the
        // same one - a tap and a batch read back from the record, say - would both go out from one press of one row.
        val at = list.indexOfFirst { it.startedAt == startedAt }
        if (at < 0) return
        beforeWaitingRemove?.invoke()
        // By the instance the row pointed at, against the list being replaced: a start landing in this window kept its
        // batch, and a second batch carrying the same stamp was never the one he pressed.
        _waiting.update { cur -> cur.filterNot { it === list[at] } }
        writeWaiting()
    }

    /**
     * Carries out the gate's "delete it for good" answers, before a batch copies or writes anything, and returns the
     * first folder that is still there, or null when they are all gone.
     *
     * Asked of the runner rather than done where the sheet is answered, because the answer is about his library and not
     * about the list: a removal that did not happen has to stop the run before a page is copied, and the batch has to
     * say which folder it was rather than start and then write where that folder still is.
     */
    suspend fun remove(series: String, delete: List<String>): String? {
        if (delete.isEmpty()) return null
        val stillThere = delete.firstOrNull { name -> !saver.deleteForever(series, name) }
        if (stillThere != null) recordDeleteFailed(series, stillThere)
        return stillThere
    }

    /**
     * The folder that refused to go, on the problem list, so the batch that did not start has a word for why.
     *
     * One entry, replaced rather than piled up: the same folder failing again says the same thing, and the row's name is
     * in [BatchProblem.detail] because that is the one thing he needs to find it himself.
     */
    private suspend fun recordDeleteFailed(series: String, folder: String) {
        val problem = BatchProblem(
            chapterId = 0,
            chapter = folder,
            series = series,
            kind = ProblemKind.DELETE_FAILED,
            detail = folder,
            at = now(),
        )
        // The same folder in the same series failing again says the same thing, so it is replaced. A different folder is a
        // different thing still waiting for him, and dropping it because it carries the same kind would leave a batch he
        // was told about with nothing left to start it again from.
        val sameFolder = { other: BatchProblem ->
            other.kind == ProblemKind.DELETE_FAILED && other.series == series && other.detail == folder
        }
        settings.addProblem(problem, sameFolder)
    }

    private fun launchDrive(queue: BatchQueue, resume: Boolean) {
        // The service is asked for once, here, while the app is still in the foreground, rather than only when the first
        // chapter of the batch starts: a batch that reaches a chapter boundary in the background asks Android for a
        // foreground service from the background, which Android refuses, and a refused start leaves the batch with no
        // notification and no wake lock - the state in which the system stops the app and the batch reads back as one
        // that was cut short. Asking now costs nothing when the service is already up.
        queue.items.firstOrNull()?.chapterId?.let { host.started(it) }
        // A batch already going is replaced, never run beside: two drivers would hand the translator two chapters.
        // The question belonged to whichever batch was on screen, and a new drive is a different one.
        endCancelQuestion()
        job?.cancel()
        job = scope.launch {
            // The queue this drive read, kept for the end to settle against: the finally runs after the lock is released
            // and cannot see a name the lock's own block declared, which is how the settle that belongs there was
            // written and did not compile.
            var read: BatchQueue? = null
            try {
                one.withLock {
                    val saved = if (resume) settings.studioBatch() else null
                    val from = saved?.takeIf { it.active } ?: queue
                    read = from
                    _queue.value = from
                    publishHold()
                    writeRecord { _queue.value }
                    // The batch's own pause decides, both ways: a fresh batch must not inherit a pause left on the gate by
                    // a chapter he started by hand, or by a batch that was put away while it was paused.
                    if (from.paused) translator.pauseBatch() else translator.resumeBatch()
                    // A new run starts with every key given its chance again: a key that refused in an earlier run is
                    // not banned until the app restarts. A resume is the same run carried on, so a key it already
                    // rejected stays rejected instead of being asked again for the rest of the batch.
                    if (!resume) blocks.clear()
                    // His key, kept for the whole batch: the run moves the tick to the key that is answering, and this is
                    // what the end puts back. Kept once, so a resumed batch still restores the key he picked before it.
                    settings.rememberCustomSelectionForTheRun()
                    try {
                        drive(from)
                    } finally {
                        // Whatever ended this drive - finished, failed or cancelled - his own key comes back here, under
                        // the same lock a start takes. Outside it, the restore could land after the next batch had
                        // already remembered its own starting point: the old drive would put his key back in the middle
                        // of the new run, and the new run's own end would find nothing left to restore. Inside, a batch
                        // can only remember after this restore is written, so the room is handed over with his key
                        // already his again and the next run keeps its own until its own end.
                        withContext(NonCancellable) { settings.restoreCustomSelection() }
                    }
                }
            } catch (e: CancellationException) {
                // A cancel is the user's, and it has already written the queue it wants: it goes on, not through [stop].
                throw e
            } catch (t: Throwable) {
                // Nothing in [drive] may end a batch by throwing. A driver that died on an unexpected error used to leave
                // the record saying "running" with no job behind it: the run service kept its notification and its wake
                // lock up for a batch that was doing nothing, every batch started afterwards waited behind a driver that
                // would never come, and the resume prompt never appeared because a batch was "still going".
                Log.w(TAG, "batch stopped by an unexpected error", t)
                stop(t)
            } finally {
                // Whatever ended the drive, no chapter of this batch is left saying "waiting its turn": the turn it was
                // waiting for was this drive's, and the drive is over. A row left there reads on the chapter's card as a
                // batch that is about to run it, with nothing anywhere about to run it.
                read?.let { settleQueued(it) }
                // And the batch behind it gets its turn. In a finally so a failure cannot leave a queued batch waiting
                // on a drive that will never run again.
                startNextWaiting()
            }
        }.also { ended ->
            // Said when the driver is really gone: only then can the record be read back as the batch that is waiting.
            ended.invokeOnCompletion { _driveEnds.update { it + 1 } }
        }
    }

    /** The batch a killed process left part-done, held back for the user to decide on; null when there is nothing. */
    private var pending: BatchQueue? = null

    /**
     * The batch the system stopped (the app killed, the phone rebooted), for the prompt on app open. It only reads:
     * nothing is started, nothing is written, and the batch stays exactly where it stopped until [resumePending]. Null
     * when no batch was cut short, or when one is already going.
     */
    suspend fun pendingResume(): BatchQueue? {
        restoreWaiting()
        val saved = settings.studioBatch()
        if (_queue.value?.active == true || job?.isActive == true) return null
        // A batch the user stopped himself is offered too: the chapters he did not reach are still his to run, and a
        // cancel that quietly threw them away would be the same complaint as a batch that dropped the rest of a series.
        val left = saved != null && saved.items.any { it.status == BatchStatus.CANCELLED }
        if (saved == null || (!saved.active && !left)) {
            // Nothing was cut short, but a batch that was waiting its turn when the process died is still his to run.
            // It is offered rather than started, for the same reason the batch above is.
            val queued = _waiting.value.firstOrNull() ?: return null
            pending = queued
            return queued
        }
        pending = saved
        return saved
    }

    /**
     * Whether a batch the system stopped is still waiting for an answer, without holding anything. The chapter prompt
     * asks this first: a batch's chapter is offered by the batch's own prompt, never twice.
     */
    suspend fun waitingForAnswer(): Boolean {
        if (_queue.value?.active == true || job?.isActive == true) return true
        restoreWaiting()
        // A batch waiting its turn is offered by the batch's own prompt, so the chapter prompt stays quiet for it too.
        if (_waiting.value.isNotEmpty()) return true
        val saved = settings.studioBatch() ?: return false
        return saved.active || saved.items.any { it.status == BatchStatus.CANCELLED }
    }

    /**
     * The batch a stop left behind, when [chapterId] is one of its chapters.
     *
     * A chapter screen is opened on one chapter, and the work a stop left behind is the whole batch: this is what the
     * card's own Continue acts on, so a press there carries every chapter the batch had left instead of only the pages
     * of the one he happened to open. Null when no batch is waiting, or when this chapter is not part of it.
     */
    suspend fun pendingResumeFor(chapterId: Long): BatchQueue? =
        pendingResume()?.takeIf { q -> q.items.any { it.chapterId == chapterId } }

    /**
     * Carries on the stopped batch [chapterId] belongs to, from the chapter it stopped on.
     *
     * False, and nothing started, when this chapter has no batch behind it: the caller then keeps its own resume of the
     * one chapter rather than pretending a batch is there.
     */
    suspend fun resumeStoppedBatch(chapterId: Long): Boolean {
        if (pendingResumeFor(chapterId) == null) return false
        resumePending()
        return true
    }

    /**
     * Carries on the batch [pendingResume] offered, and only after the user said yes. It starts at the record's first
     * unfinished chapter, whose own run resumes at the first page missing a stage, so no finished page is done twice.
     */
    fun resumePending() {
        val saved = pending ?: return
        pending = null
        // A batch that was only waiting its turn is still on the list, and it has no part-done record to resume from:
        // it leaves the queue here and starts at its first chapter, not at the record of the batch that was killed.
        val queued = _waiting.value.any { it.startedAt == saved.startedAt }
        if (queued) {
            // The third removal, and the same window as the other two: against the list being replaced, not from a copy
            // read a moment earlier, or a start that landed in between lost its batch here.
            _waiting.update { list -> list.filterNot { it.startedAt == saved.startedAt } }
            writeWaiting()
        }
        _queue.value = saved
        when {
            !saved.active -> carryOn()
            queued -> launchDrive(saved, resume = false)
            else -> launchDrive(saved, resume = true)
        }
    }

    /** Leaves the batch where it stopped (the user said not now); it can be picked up again from the studio. */
    fun dismissPending() {
        pending = null
    }

    /**
     * Carries on a batch that is not running but still has chapters left: the ones a cancel or a shared failure stopped.
     *
     * A cancel marks the chapters it did not reach as cancelled, which is honest about what happened, and this is the way
     * back: they are put back in the queue and the batch starts at the first of them. A chapter already done is skipped,
     * and the one that was interrupted resumes at its first page without a translation, so nothing is translated twice.
     */
    /**
     * Writes one chapter the way the end of a batch writes it, and runs nothing.
     *
     * A unit retried on its own has its line read, translated, stored and its canvas cleaned by that press
     * ([StudioTranslator.retryUnit]), so a chapter whose only unfinished work was units has nothing left to run - it has
     * to be written. Running it instead re-read the pages its units join (a boundary is judged from both pages read in
     * one pass), and a re-read clears the page's later stages, so the same thirteen pages were read and cleaned again on
     * every retry: the chapter the user paid for twice. This is the writer the drive uses, with the same gate answers
     * from the queue, so the file is the one a full run writes - not a second way of saving.
     *
     * False when there is nothing to write it from (no queue and no record), or the writer did not save.
     */
    suspend fun writeOnly(chapterId: Long): Boolean = one.withLock {
        val queue = _queue.value ?: settings.studioBatch() ?: return@withLock false
        val item = queue.items.firstOrNull { it.chapterId == chapterId } ?: return@withLock false
        val source = item.source
        val beside = source?.name?.let { it in queue.beside } == true
        val replace = source?.name?.let { it in queue.replace } == true
        val saved = runCatching {
            saver.prepareSummary(chapterId, source?.uri, queue.sourceSeries)
            saver.save(
                chapterId, queue.folder, queue.sourceSeries, beside = beside, replace = replace,
                sourceChapter = source?.uri,
            )
        }.getOrElse { error ->
            RunLog.add("batch: chapter $chapterId could not be written without a run (${error.javaClass.simpleName})")
            return@withLock false
        }
        RunLog.add(
            "batch: chapter $chapterId written without a run: " +
                if (saved is ChapterSave.Saved) "saved" else "the writer answered ${saved.javaClass.simpleName}",
        )
        saved is ChapterSave.Saved
    }

    fun carryOn(retry: Collection<Long> = emptyList()) {
        val current = _queue.value
        if (current != null) {
            carryOn(current, retry)
            return
        }
        // The record outlives the queue: a batch the process dropped is still the batch a problem row is about. It is
        // read back rather than a new one started, because the record is what carries the folder, the sources and the
        // answers the gate took. No record at all means there is nothing left to carry on.
        scope.launch {
            val saved = settings.studioBatch() ?: return@launch
            if (job?.isActive == true) return@launch
            // The check and the write are one step here too: a batch started while the record was being read must not be
            // replaced by the one coming back from it, and the read that made the room look empty is not a claim on it.
            if (_queue.updateAndGet { cur -> cur ?: saved } !== saved) return@launch
            carryOn(saved, retry)
        }
    }

    /**
     * Whether a batch holds [chapterId] and is not running: the state in which the chapter has to be run by the batch.
     *
     * A chapter is written into the save folder by the batch that owns it and by nothing else ([drive] saves on a
     * finished run), so a chapter a stopped batch is holding and that he finishes on its own - a page retried, the
     * remaining pages run - ends finished and stays in the Studio, with the batch's record still saying it was never
     * written. Run through the batch, the same pages are not paid for twice and the chapter is written.
     */
    suspend fun writesFor(chapterId: Long): Boolean {
        // A batch that stood aside for a press is still the batch that writes its chapters, and it is not on [_queue]
        // while the press runs: without this, a chapter it holds read as one no batch owns, and a press on it ran it
        // outside the batch that would have written it out.
        restoreWaiting()
        if (_waiting.value.any { q -> q.items.any { it.chapterId == chapterId && it.status != BatchStatus.DONE } }) return true
        val live = _queue.value
        if (live != null) return !live.active && live.items.any { item -> item.chapterId == chapterId }
        return settings.studioBatch()?.items?.any { item -> item.chapterId == chapterId } == true
    }

    /**
     * Carries [current] on, putting back the cancelled chapters and the [retry] ones.
     *
     * [retry] names the chapters the problem row that asked for this is about. The chapter a batch *stopped on* is
     * FAILED rather than cancelled, so the rule above does not reach it: without it, the row that says "these chapters
     * were left" would start every one of them except the first.
     */
    private fun carryOn(current: BatchQueue, retry: Collection<Long>) {
        if (current.active) return
        val again = retry.toSet()
        val ready = current.copy(
            items = current.items.map { item ->
                when {
                    item.status == BatchStatus.CANCELLED -> item.copy(status = BatchStatus.QUEUED)
                    item.status == BatchStatus.FAILED && item.chapterId in again -> item.copy(status = BatchStatus.QUEUED)
                    else -> item
                }
            },
        )
        if (ready.resumeIndex() == null) return
        _queue.value = ready
        // resume = false: a cancelled batch put back is a new run, so the keys it refused in the run that stopped are
        // asked again rather than staying blocked for a run that is over.
        launchDrive(ready, resume = false)
    }

    /**
     * Runs [chapterIds] again as a batch of their own, keeping the answers the batch they came from was given.
     *
     * A retry used to start a bare queue: no folder, no sources, and none of the gate's beside/replace answers. A chapter
     * that could not be written was then written into the series' own folder the second time, or refused a second time,
     * because the answer that let it write into a folder this tool did not make had been dropped with the queue.
     */
    fun retry(chapterIds: List<Long>, now: Boolean = false) {
        if (chapterIds.isEmpty()) return
        val from = _queue.value
        if (from != null) {
            if (now && standsAside(from)) {
                runAfterStoppingTheBatch(from, chapterIds, emptyMap())
                return
            }
            startRetry(chapterIds, from)
            return
        }
        scope.launch {
            val saved = settings.studioBatch()
            if (_queue.value != null || job?.isActive == true) return@launch
            // No record either: the chapters are still in the Studio, so they run as a plain batch, which is what a
            // retry has always been able to do.
            if (saved == null) start(chapterIds) else startRetry(chapterIds, saved)
        }
    }

    /**
     * Runs a selection of pages again: [pageTargets] names, per chapter, exactly the pages to attempt.
     *
     * The same batch path as [retry] - the run service, the notification, the progress, the save folder the batch was
     * given - with the selection carried on each chapter so that a page he did not tick is not attempted and a page that
     * worked is never paid for twice.
     */
    fun retryPages(pageTargets: Map<Long, Set<Long>>, now: Boolean = false) {
        val targets = pageTargets.filterValues { it.isNotEmpty() }
        if (targets.isEmpty()) return
        val chapterIds = targets.keys.toList()
        val asLists = targets.mapValues { (_, ids) -> ids.toList() }
        val from = _queue.value
        if (from != null) {
            if (now && standsAside(from)) {
                runAfterStoppingTheBatch(from, chapterIds, asLists)
                return
            }
            startRetry(chapterIds, from, asLists)
            return
        }
        scope.launch {
            val saved = settings.studioBatch()
            if (_queue.value != null || job?.isActive == true) return@launch
            if (saved == null) start(chapterIds, pageTargets = asLists) else startRetry(chapterIds, saved, asLists)
        }
    }

    /**
     * Runs [chapterIds] again with [pageTargets] naming, per chapter, the pages to attempt - a chapter absent from the map
     * runs whole.
     *
     * One press is one queue entry: a press that ticked a page in one chapter and a unit in another used to be two
     * launches, and the second either found the room taken or stopped the batch the first had just started. Returns
     * nothing; the queue says what runs.
     */
    fun retryBoth(chapterIds: List<Long>, pageTargets: Map<Long, Set<Long>>, now: Boolean = false) {
        val asLists = pageTargets.filterValues { it.isNotEmpty() }.mapValues { (_, ids) -> ids.toList() }
        val chapters = (chapterIds + asLists.keys).distinct()
        if (chapters.isEmpty()) return
        val from = _queue.value
        if (from != null) {
            if (now && standsAside(from)) {
                runAfterStoppingTheBatch(from, chapters, asLists)
                return
            }
            startRetry(chapters, from, asLists)
            return
        }
        scope.launch {
            val saved = settings.studioBatch()
            if (_queue.value != null || job?.isActive == true) return@launch
            if (saved == null) start(chapters, pageTargets = asLists) else startRetry(chapters, saved, asLists)
        }
    }

    /**
     * Whether a press that runs now has a batch to stand aside first: one that still has work and is being driven.
     *
     * A batch that is not running - stopped, finished, or waiting its turn - needs no stopping: the press takes the room
     * by the ordinary path and the batch behind it is where it already was.
     */
    private fun standsAside(from: BatchQueue): Boolean = from.active && job?.isActive == true

    /**
     * Runs a page-level press now instead of after the batch: the batch stops at its next page boundary, stands aside in
     * the waiting list with the pause it already had, the press runs as its own batch with that batch's folder and
     * answers, and the batch is carried on as soon as the press's drive ends - whatever ended it.
     *
     * The two never work at the same time. A page-level press used to wait its turn behind the whole batch, which for a
     * series of sixty chapters is not what pressing Retry on one page asks for.
     */
    private fun runAfterStoppingTheBatch(from: BatchQueue, chapterIds: List<Long>, pageTargets: Map<Long, List<Long>>) {
        // A second press landing while the first is still standing the batch aside queues behind it: two presses both
        // stopping the same batch put it in the waiting list twice, and it would run twice for nothing.
        if (yielding) {
            startRetry(chapterIds, from, pageTargets)
            return
        }
        yielding = true
        val wasPaused = from.paused
        val chapterId = from.items.getOrNull(from.current)?.chapterId
        // A refusal the batch was being waited out for is about that batch's own run, and this press replaces it: the
        // wait would otherwise fire behind the press and take the room from it, which is what cancelling the driver of a
        // batch that is going looks like from the outside.
        cancelAutoRetry()
        scope.launch {
            try {
                // 1. The boundary. Paused first, so the page in flight is finished and saved rather than dropped.
                pause()
                if (chapterId != null) withTimeoutOrNull(yieldParkMs) { parkedOrDone(chapterId) }
                // 2. The batch stands aside. Its driver is stopped and waited for here, so nothing behind this call can
                //    claim the room in the window between the stop and the press.
                val driver = job
                if (chapterId != null) translator.cancel(chapterId)
                driver?.cancel()
                driver?.join()
                val stood = from.copy(
                    // His own pause travels with it, not the one this press just set: a batch he had paused is still paused
                    // when it comes back, and one he had not is not left asking for a press he never made.
                    paused = wasPaused,
                    items = from.items.map { item ->
                        if (item.status == BatchStatus.RUNNING) item.copy(status = BatchStatus.QUEUED) else item
                    },
                    updatedAt = now(),
                )
                _queue.value = null
                // The chapters it is holding are still its own, so an export does not read them as free.
                hold.feed(stood.items.filter { it.status != BatchStatus.DONE }.map { it.chapterId }.toSet())
                // At the head, and in the waiting record with its own pause: a process killed during the press offers this
                // batch back as what it was, and the press's own drive is what hands the room back to it when it ends.
                _waiting.update { listOf(stood) + it }
                writeWaiting()
                // 3. The press takes the room and runs with that batch's folder and the answers the gate gave it.
                startRetry(chapterIds, stood, pageTargets)
            } finally {
                // Cleared however the press ended, so a press that never took the room cannot block every press after it.
                yielding = false
            }
        }
    }

    /**
     * Leaves no chapter of [batch] saying it is waiting its turn, once nothing is waiting for it.
     *
     * The row is the translator's, and it is written when a run is enqueued and settled when the run ends. A batch's
     * chapter whose run never got the one run slot - the drive ended first, or the batch was stopped - has a job that is
     * gone and a row that still reads as a queue: the card then offers to pause a batch and nothing else, and the
     * chapter is never started by hand either, because it belongs to a batch that is not running.
     */
    /**
     * Settles the rows this batch left saying "waiting its turn" - and only the rows it wrote.
     *
     * [ChapterRun.batchOwned] is the whole of the condition. A chapter of this batch can also be running because he
     * started it himself: that row is not this batch's to end, and cancelling it would kill a run he pressed for while
     * the batch happened to be finishing. The same chapter id is not the same run.
     */
    private fun settleQueued(batch: BatchQueue) {
        batch.items.map { it.chapterId }.forEach { id ->
            val row = translator.runs.value[id]
            if (row != null && row.phase == RunPhase.QUEUED && row.batchOwned) translator.cancel(id)
        }
    }

    /** Set while a press is standing a batch aside, so a press landing in that window queues instead of yielding. */
    private var yielding = false

    /** Returns once the chapter's run is parked at a page boundary, or has stopped: nothing left to stop mid-page. */
    private suspend fun parkedOrDone(chapterId: Long) {
        translator.runs.map { it[chapterId] }.first { run -> run == null || !run.active || run.paused != null }
    }

    private fun startRetry(chapterIds: List<Long>, from: BatchQueue, pageTargets: Map<Long, List<Long>> = emptyMap()) {
        val sources = chapterIds
            .mapNotNull { id -> from.items.firstOrNull { it.chapterId == id }?.source?.let { id to it } }
            .toMap()
        // Only the answers that belong to the chapters being run again: a name this batch does not hold says nothing
        // about what may be replaced, or written beside, on its behalf.
        val names = sources.values.map { it.name }.toSet()
        start(
            chapterIds,
            folder = from.folder,
            sources = sources,
            sourceSeries = from.sourceSeries,
            beside = from.beside.filter { it in names },
            replace = from.replace.filter { it in names },
            pageTargets = pageTargets,
            // A chapter run again keeps the batch's own seam answer: it is the same batch, and a retry is not a place to
            // re-read the setting.
            seams = from.seams,
        )
    }

    /** The user's pause: the chapter in progress stops before its next page, and the batch stays where it is. */
    fun pause() {
        translator.pauseBatch()
        write { it.copy(paused = true) }
    }

    /**
     * Carries on a batch the user paused: the run picks up at the page it stopped on, and the run service starts again,
     * because pausing stopped it - a paused batch keeps no service, no notification and no wake lock alive.
     */
    fun resume() {
        translator.resumeBatch()
        write { it.copy(paused = false) }
        val current = _queue.value ?: return
        current.items.getOrNull(current.current)?.chapterId?.let { host.started(it) }
    }

    /**
     * Stops the batch the press was drawn for, which is [startedAt]: the chapter in progress is cancelled at its next
     * suspension point, the rest are not started.
     *
     * The stamp is the whole of it. A press and the batch it was about can come apart - he presses Cancel as the last
     * chapter finishes, and the batch behind it has taken the room by the time the press lands - and a cancel that
     * acted on whatever is current would stop the batch he did not press about. A press whose batch is gone does
     * nothing, because there is nothing left for it to stop.
     *
     * With [removeSaved] set it also takes the batch's own writing back out of the library, and only that: each chapter
     * remembers the entry its save created, so a chapter that was already in the library, one that was never saved and
     * one whose record is missing are all left exactly where they are. A chapter taken back goes back in the queue, so
     * carrying on redoes it instead of skipping something that is no longer on disk.
     */
    fun cancel(startedAt: Long, removeSaved: Boolean = false) {
        val queue = _queue.value ?: return
        // The question is answered by the call itself: whichever sheet asked it comes down with the batch, whether or
        // not there is anything left for the answer to stop.
        _cancelAsked.value = false
        // Another batch holds the room: the one he pressed for has ended, and this press is not about this one.
        if (queue.startedAt != startedAt) return
        // The driver is read here, with the queue and before anything can hand the room over, so the one stopped is the
        // one the queue above belongs to. Read after this line it could be the batch behind it: the drive that ends
        // installs its successor's driver in the field, and a press that landed in that window stopped a batch it was
        // not about and left it running with nothing driving it.
        val driver = job
        beforeCancelStops?.invoke()
        driver?.cancel()
        // Every chapter of it that still has a run, not only the one it was on: a chapter whose run was waiting for the
        // run slot when the batch was stopped kept saying "waiting its turn" with nothing left to give it one. The
        // chapter in progress is one of them, and the record below and the removal after it still happen when there is
        // none, because a cancel that leaves the record saying otherwise is worse than a no-op stop.
        // Only the runs this batch wrote. A chapter of it can also be running because he pressed it himself: the same
        // chapter id is not the same run, and a stop he pressed on the batch is not a stop of his own chapter.
        // Only the runs this batch wrote, and only the ones still going: a chapter of it can also be running because he
        // pressed it himself, and a row that already finished must not be rewritten as cancelled by a stop that came
        // after it.
        queue.items.map { it.chapterId }
            .filter { translator.runs.value[it]?.let { row -> row.batchOwned && row.active } == true }
            .forEach { translator.cancel(it) }
        val stopped = queue.items.indices.fold(queue) { q, i ->
            when (q.items[i].status) {
                // NEEDS_COPY belongs here with the other two: a batch the user stopped has nothing left to do, and a
                // queue that still reads as active with no driver behind it makes [busy] refuse every batch started
                // afterwards (it waits its turn behind a driver that will never come). Carry on turns these back into
                // chapters to run, and a chapter whose copy is gone is copied in again before it is started.
                BatchStatus.QUEUED, BatchStatus.RUNNING, BatchStatus.NEEDS_COPY -> q.withStatus(i, BatchStatus.CANCELLED)
                else -> q
            }
        }
        val stoppedQueue = stopped.copy(paused = false, updatedAt = now())
        // Published only while this batch is still the one the app is on. A drive that ended a moment ago has already
        // given the room to the batch behind it, and writing the stopped queue over that one would put a stopped batch
        // back on screen in place of the batch that had just started. The guard is [removeWritten]'s, for the same
        // reason, and by the stamp rather than the instance because every write of a drive publishes a copy of it.
        _queue.updateAndGet { cur -> if (cur != null && cur.startedAt == queue.startedAt) stoppedQueue else cur }
        publishHold()
        // And the batch behind this one gets its turn here, not only from the drive's own end. Cancelling the job above
        // only *asks* the drive to stop: it stops on its own thread, and that end is where the waiting batch is
        // normally started. It can get there before the line above - find the queue still reading as active, decline the
        // room, and never be asked again - and then a batch he asked for sits in the waiting list until some other batch
        // ends. By this line the queue is stopped, so the room is given away here too; whichever of the two gets there
        // second finds the waiting list empty and does nothing.
        startNextWaiting()
        scope.launch {
            // The removal runs before the record is written, so the record that is kept is the one that is true once
            // the chapters are gone, and so a slow or failing record write cannot leave chapters removed on disk and
            // still listed as this batch's own.
            if (removeSaved) removeWritten(stoppedQueue)
            writeRecord { _queue.value }
        }
    }

    /**
     * Takes back every chapter this batch recorded as its own write, and leaves the rest of the record as it was.
     *
     * A chapter whose removal fails keeps its status and its entry: it is still in the library, and saying otherwise
     * would leave the user looking for something that is there. Nothing is removed that the batch did not create.
     */
    private suspend fun removeWritten(stopped: BatchQueue) {
        var next = stopped
        stopped.items.forEachIndexed { index, item ->
            val wrote = item.wrote ?: return@forEachIndexed
            if (saver.remove(wrote)) {
                // A chapter taken back after it was saved has no working copy left to run, and one taken back before
                // its save finished still has one. Both are left cancelled, which is what the rest of the queue says
                // and the one status a cancelled batch may hold: a queue that still reads as active with nothing
                // driving it makes every batch started afterwards wait behind a driver that will never come. Carry on
                // turns them back into chapters to run, and a chapter the Studio no longer holds is copied in again
                // before the batch starts it.
                next = next.withWrote(index, null).withStatus(index, BatchStatus.CANCELLED)
            }
        }
        // Only while this batch is still the one the app is on. A batch that was waiting its turn starts the moment this
        // one is cancelled, and publishing the stopped queue over it put the cancelled batch's record back as the live
        // one - the batch that had just begun lost its queue, and the removal it was asked for was read off the wrong
        // queue in the first place, so nothing was removed either. The removal itself is the user's answer and still runs.
        if (next != stopped && _queue.value?.startedAt == stopped.startedAt) {
            _queue.value = next.copy(updatedAt = now())
            writeRecord { _queue.value }
        }
    }

    /**
     * Drops the working copies a stored batch no longer needs on disk right now, and answers how many it dropped: the
     * chapters already written into the library, and the ones the user stopped.
     *
     * A batch keeps one chapter's pages at a time. The chapter the record is on keeps its copy, because that is where a
     * resume starts page by page; a chapter that failed part-way keeps its own too, so trying it again carries on from
     * the page it stopped on instead of paying the engine for every page a second time; and the rest are copied back in
     * from the tree when the batch reaches them, which is what keeps a whole series from sitting in app storage. Runs on
     * the Studio's first open, where nothing can be running, and only reads what the record says: a chapter it does not
     * name is not touched.
     */
    suspend fun sweepWorkingCopies(): Int {
        if (_queue.value?.active == true || job?.isActive == true) return 0
        val saved = settings.studioBatch() ?: return 0
        // The chapter the record is on keeps its copy: it is where a resume starts, and for a batch he stopped it is the
        // one he interrupted - the pages carrying on would otherwise pay the engine for a second time.
        val current = saved.items.getOrNull(saved.current)
        val onDisk = current?.chapterId?.takeIf { saved.active || current.status == BatchStatus.CANCELLED }
        var removed = 0
        saved.items.forEach { item ->
            if (item.chapterId == onDisk || repo.getChapter(item.chapterId) == null) return@forEach
            // Only a chapter whose work is over loses its copy: one already in the library, and one the user stopped.
            // Anything else is work in progress, and dropping it would make the next attempt start from page one.
            if (item.status != BatchStatus.DONE && item.status != BatchStatus.CANCELLED) return@forEach
            // A chapter the batch was stopped on that still holds translated pages is work he paid for: its copy is
            // what the next attempt carries on from, so it stays whether the record calls it done or stopped. Only one
            // chapter used to be kept - the one the record was on - and a stop that landed between two chapters left
            // the others holding pages that the next open deleted.
            if (item.status == BatchStatus.CANCELLED &&
                repo.pageList(item.chapterId).any { StudioStage.TRANSLATED in it.stages }
            ) {
                return@forEach
            }
            // The record names the entry a save created only when the save itself created it, and only then is the save
            // folder known to hold this chapter. A chapter it names no entry for keeps the old path - through the trash,
            // where it can be put back: it may be one that finished with no save folder picked, and then these pages are
            // the only copy of it rather than a duplicate of the library.
            release(item.chapterId, forGood = item.wrote != null)
            removed++
        }
        return removed
    }

    /**
     * Drops a chapter's working copy: its pages and their files, then the series once its last chapter goes.
     *
     * The same shape as [com.smnexstudio.panelglass.feature.studio.source.ChapterImport]'s rollback, so a batch that
     * finished and a batch that was cancelled leave the Studio the same way. Only a chapter this call was handed is
     * touched; the chapters still queued behind it are not.
     *
     * [forGood] says the save folder already holds this chapter, so what is being dropped is a second copy of it rather
     * than the only one: it goes outright instead of into the trash, which used to fill up with a full copy - every page,
     * its layers, and a rows.json holding every page and bubble row - for every chapter a batch ever finished.
     */
    private suspend fun release(chapterId: Long, forGood: Boolean = false) {
        val chapter = repo.getChapter(chapterId) ?: return
        // The one it drops when the save folder is not known to hold it goes through the trash, and the entry says a
        // batch put it there: without that the row is one he did not delete and cannot account for.
        repo.deleteChapter(chapter, forGood = forGood, fromSweep = !forGood)
        repo.getManga(chapter.mangaId)?.let { manga ->
            if (repo.chapterList(manga.id).isEmpty()) repo.deleteManga(manga)
        }
    }

    /**
     * The chapters of the batch on screen that did not finish: the ones a cancel or a stop left behind, which only the
     * record can bring back. 0 when the batch finished everything it was given.
     */
    fun unfinished(): Int = _queue.value?.items?.count { it.status != BatchStatus.DONE } ?: 0

    /**
     * Forgets a finished batch (the user closed the summary); false when the batch still has chapters to answer for.
     *
     * Putting a stopped batch away used to drop its record with it, and the record is the only thing that knows which
     * chapters were left, where they were copied from and where they were to be written: the problem row that names them
     * was left with nothing to start. The sheet asks, with [unfinished] in the question.
     */
    fun dismiss(): Boolean {
        if (_queue.value?.active == true) return false
        if (unfinished() > 0) return false
        dismissForGood()
        return true
    }

    /** Forgets the batch whatever it holds: the answer to the question [dismiss] asks. */
    fun dismissForGood() {
        if (_queue.value?.active == true) return
        _queue.value = null
        writeRecordSoon { _queue.value }
    }

    /**
     * Works through [queue] chapter by chapter. Each chapter is started and then watched until its run leaves the
     * active phases, so the next one never starts while this one is still reading or translating.
     */
    /**
     * How many pages of [chapterId] are still unfinished: not translated, and not accepted as they are.
     *
     * The one question a selection run has to ask before the chapter is written, because a selection finishing says
     * nothing about the pages outside it.
     */
    private suspend fun unfinishedPages(chapterId: Long): Int {
        val ignored = settings.studioIgnoredPages().of(chapterId)
        return repo.pageList(chapterId).count { StudioStage.TRANSLATED !in it.stages && it.id !in ignored }
    }

    private suspend fun drive(queue: BatchQueue) {
        // The estimate starts over here: a batch that carries on after a stop was loaded and warmed again, and the phone
        // it resumes on is not the phone it stopped on, so the pages before the stop are not a base for what is left.
        var q = queue.withFreshEstimate()
        // The engine the batch will actually run on, by name, before it runs: the app shows one choice and the run can
        // be on another - the batch choice falls back to Google when nothing is written - so a batch whose pages came
        // back from the wrong engine had nothing in the log that said which engine it was.
        runCatching {
            val now = settings.current()
            RunLog.add(
                "batch: starting on ${now.batchEngineId.name} for ${q.items.size} chapter(s), " +
                    "reader ${now.readerEngineId.name}",
            )
        }
        val start = q.resumeIndex() ?: return finish(q)
        for (index in start until q.items.size) {
            if (q.items[index].status == BatchStatus.DONE) continue
            var chapterId = q.items[index].chapterId
            // A chapter the record names but the Studio no longer holds is copied in from the tree again: a batch keeps
            // one chapter at a time, so reaching a chapter means copying it rather than finding it still there.
            if (repo.getChapter(chapterId) == null) {
                val source = q.items[index].source
                val series = q.items.firstNotNullOfOrNull { repo.getChapter(it.chapterId)?.mangaId }
                val fresh = source?.let {
                    try {
                        copier.copy(it, series)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SourceGone) {
                        // The folder the chapter is copied from cannot be read any more: the grant was revoked, the card
                        // was taken out, another app deleted it. Nothing behind this chapter can be copied either, so it
                        // is the same stop as a copy that answered nothing - a row naming the chapter - rather than the
                        // drive dying on an exception that reads as an unknown error.
                        null
                    }
                }
                if (fresh == null) {
                    // Nothing to run and nothing to say the chapter was ever read: it is recorded and the batch stops,
                    // because a tree that cannot be read fails every chapter behind this one the same way.
                    record(chapterId, ProblemKind.CHAPTER_COPY_FAILED)
                    recordStopped(q.items.drop(index).map { it.chapterId }, ProblemKind.RUN_STOPPED)
                    break
                }
                chapterId = fresh
                q = q.withChapter(index, fresh).withStatus(index, BatchStatus.QUEUED)
                write(q)
            }
            val chapterPages = repo.pageList(chapterId)
            val pages = chapterPages.size
            // A chapter that holds no page cannot be run, and must not read as one that was: nothing is read, nothing
            // is paid for, and the save would refuse it ("no pages") and say the chapter could not be *saved*, which
            // names the wrong thing and hides that there was nothing to translate at all. It goes on the problem list
            // as the empty chapter it is - the kind the copy-in already uses for one - and the chapters behind it still
            // run.
            if (pages == 0) {
                q = q.withStatus(index, BatchStatus.FAILED)
                write(q)
                record(chapterId, ProblemKind.CHAPTER_EMPTY)
                continue
            }
            // A chapter run for a selection counts the pages of that selection: the batch's progress is about the work
            // it was asked for, not about the pages it was told to leave alone.
            val targets = q.items.getOrNull(index)?.pageIds?.toSet()?.takeIf { it.isNotEmpty() }
            // What the chapter already holds before this pass starts. A chapter is picked up again when a page of it
            // failed, and the run's own count is only what that pass did: the sheet's counter used to start at zero
            // again, so a chapter of 77 pages with 76 of them translated read as "page 1 of 77" - the chapter starting
            // over, which it was not.
            val alreadyTranslated = chapterPages.count {
                StudioStage.TRANSLATED in it.stages && (targets == null || it.id in targets)
            }
            q = q.copy(
                current = index, pagesInCurrent = alreadyTranslated, pagesInChapter = targets?.size ?: pages,
                updatedAt = now(),
            )
                .withStatus(index, BatchStatus.RUNNING)
            q = q.copy(pagesTotal = q.pagesBefore + pages + pagesAfter(q, index))
            write(q)

            // A batch's chapter, which is the run that takes the pause between pages he set (Settings › Studio). A
            // chapter the batch was given a selection for runs those pages and no others.
            // The batch's own seam answer travels with it to the run: a switch set in the sheet is a choice about this
            // batch, and the stored setting must not override it.
            val batchSeams = q.seams
            if (targets != null) translator.startPages(chapterId, targets, seams = batchSeams)
            else translator.start(chapterId, batch = true, seams = batchSeams)
            // A run's start no longer clears a pause of its own for a batch (see [StudioTranslator.start]), so the
            // batch's pause is put back for the chapter that just began: pausing at the moment one chapter ended used to
            // be dropped and the batch carried on through the next chapter.
            if (_queue.value?.paused == true) translator.pauseBatch()
            // Watch the chapter's run: report its page progress and the work it has really done, then take its last
            // state once it is no longer active.
            //
            // The work is taken as a delta of the run's own totals, which are timed inside the run between the gate
            // letting a page through and its work ending: the waits (a hot phone, the network, the reader, his pause) and
            // the breather between two pages are not in them, so a batch that waited an hour does not estimate one.
            var takenPages = 0
            var takenMs = 0L
            val end = translator.runs
                .map { it[chapterId] }
                .onEach { run ->
                    if (run != null && run.active) {
                        val freshPages = run.workPages - takenPages
                        if (freshPages > 0) {
                            q = q.withWork(freshPages, run.workMs - takenMs).copy(updatedAt = now())
                            takenPages = run.workPages
                            takenMs = run.workMs
                            // The drive's copy of the queue is the one it started the chapter with; a pause pressed
                            // while this page was in flight lives on [_queue] and not on [q]. Publishing [q] whole
                            // overwrote it, and the next page carried on as if nothing had been pressed.
                            q = publishProgress(q)
                        }
                        // The pages this pass did, on top of the ones the chapter came in with: the counter reads the
                        // chapter's own progress and not the pass's.
                        val shown = alreadyTranslated + run.done
                        if (shown != q.pagesInCurrent) {
                            q = q.copy(pagesInCurrent = shown, updatedAt = now())
                            q = publishProgress(q)
                        }
                    }
                }
                .first { it != null && !it.active } ?: break

            // A run counts the pages it did, and a resumed chapter's run skips the ones already translated: after a
            // kill, [end.done] is short by everything the stopped run had finished, so the batch's page total came out
            // below what the chapters hold and "pages done" below what he was shown. A chapter that came out whole
            // counts its own pages; one that stopped part-way still counts only what it translated.
            val chapterDone = if (end.phase == RunPhase.DONE) pages else end.done
            q = q.copy(pagesBefore = q.pagesBefore + chapterDone, pagesInCurrent = 0, updatedAt = now())
                .withStatus(index, statusOf(end.phase))
            // The series' own wording is filed here, while this chapter's bubbles still exist: a chapter that is saved
            // is written out and its working copy deleted, and then the text the app translated is nowhere to read. The
            // glossary itself is built off this thread once the series has enough chapters to be worth reading back, so
            // a chapter boundary never waits on a network call.
            if (end.phase == RunPhase.DONE) {
                val mangaId = repo.getChapter(chapterId)?.mangaId
                runCatching { repo.captureLines(chapterId) }
                if (mangaId != null && glossaryBuild != null) {
                    scope.launch {
                        runCatching {
                            // His switch, read at the moment the chapter ends: off means no build runs by itself. The
                            // Studio's own press is not gated by it, and nothing already stored is touched.
                            if (buildsGlossaryAutomatically(settings.current().autoGlossary, glossaryBuild.worthBuilding(mangaId))) {
                                glossaryBuild.build(mangaId, automatic = true)
                            }
                        }
                    }
                }
            }
            // A run given a selection finishes when those pages are done, and that is not the same as the chapter being
            // finished: the pages he did not tick are still untranslated. Only a chapter with nothing left unfinished is
            // written out - the same rule a whole-chapter run meets by attempting every page - so a selection can never
            // put a half-translated chapter into his library.
            val unfinished = if (end.phase == RunPhase.DONE && targets != null) unfinishedPages(chapterId) else 0
            if (end.phase == RunPhase.DONE && targets != null && unfinished > 0) {
                q = q.withStatus(index, BatchStatus.FAILED)
                write(q)
                // ENGINE rather than SOURCE: these pages are not unreadable, they were simply not part of the selection,
                // so ticking them and pressing again is exactly what finishes the chapter.
                record(chapterId, ProblemKind.PAGES_FAILED, pages = unfinished, pageFailure = PageFailure.ENGINE)
                continue
            }
            // A chapter that was read and translated is written back before it counts as done: a chapter the library
            // never got is not finished, however well its pages came out.
            if (end.phase == RunPhase.DONE) {
                // Beside his chapter rather than over it, when that is the answer the gate took for this one; and over
                // it only when the answer was "run it anyway", which is the one answer that allows replacing it.
                val source = q.items.getOrNull(index)?.source
                val beside = source?.name?.let { it in q.beside } == true
                val replace = source?.name?.let { it in q.replace } == true
                // The chapter in the source tree, so its own ComicInfo is copied rather than rebuilt: a saved chapter
                // keeps every field the source file had, changed only where translating made it wrong.
                // The series' description is translated once, before the chapter that needs it, and the save reuses it.
                saver.prepareSummary(chapterId, source?.uri, q.sourceSeries)
                val saved = saver.save(
                    chapterId, q.folder, q.sourceSeries, beside = beside, replace = replace,
                    sourceChapter = source?.uri,
                )
                q = q.withStatus(index, statusOf(saved))
                // The batches waiting their turn are told too: one of them was stood aside for this press and is still
                // holding this chapter as work to do. Left that way, the drive would find no chapter in the Studio to
                // run - this save wrote it and released its copy - and copy it in from the source tree again, translating
                // it a second time from page one.
                settleWaiting(chapterId, saved)
                // What this save created is remembered against the chapter while it is still the same chapter: a
                // cancel that removes may take back this batch's own writing, and needs to know which entries those are.
                if (saved is ChapterSave.Saved && saved.wrote != null) q = q.withWrote(index, saved.wrote)
                // Whether anything was written at all is kept apart from the entry: a save into a folder that was already
                // there records no entry, and a batch that finished with no save folder picked records neither. Only this
                // can tell "written" from "nothing was written anywhere".
                if (saved is ChapterSave.Saved) q = q.withWritten(index, true)
                // The record says the chapter is done before its working copy goes: a copy dropped under a record that
                // still called the chapter unfinished is a chapter the next attempt copies in from the source tree and
                // translates from page one, paid for twice. What is not done here is telling the queue: it reads as
                // done only once the copy is actually gone, which is what the screen and the sheet have always been
                // given, and what a test of a finished chapter waits on.
                val settled = q.copy(paused = _queue.value?.paused ?: q.paused)
                writeRecord { settled }
                // The save folder holds this chapter now, so the working copy goes: the app keeps no second copy of a
                // chapter it has already written out. Unless he stopped the batch while it was being saved - then the
                // record he wants is his, and this copy is the only one left of a chapter that record does not call
                // done. A chapter that finished with no save folder picked keeps its pages either way, because there
                // they are the only copy, not a duplicate of anything.
                if (saved is ChapterSave.Saved && stillWanted(_queue.value?.items?.getOrNull(index)?.status)) {
                    release(chapterId, forGood = true)
                }
                publish(settled)
                // A chapter that could not be written is recorded and the batch carries on: the user asked for the rest
                // of the series, and one chapter he has to deal with should not cost him the others. The record stays
                // until he opens it, which is why it is kept apart from the queue that a finished batch drops.
                if (saved is ChapterSave.Failed) {
                    record(
                        chapterId, ProblemKind.SAVE_FAILED, detail = saved.path.ifEmpty { saved.reason },
                        chapter = saved.chapter, series = saved.series, failure = saved.failure,
                    )
                }
                // Nothing later would go differently: the save folder's access is gone for every chapter, so the batch
                // stops here rather than failing each remaining chapter the same way. A full disk is the same wall for
                // the same reason - every chapter behind this one fails at the same byte - and it is the one stop the
                // row can fix by pointing the batch at a folder with room.
                val noRoom = (saved as? ChapterSave.Failed)?.failure == SaveFailure.NO_SPACE
                if (saved == ChapterSave.FolderGone || noRoom) {
                    // The chapters behind this one are not abandoned, and not left unexplained: the batch stops because
                    // the destination is gone for all of them, and they go on the problem list as one entry that names
                    // the cause. Starting it again once the folder is back resumes each chapter where it was, so the
                    // pages already translated are not paid for twice.
                    recordStopped(q.items.drop(index).map { it.chapterId }, ProblemKind.SAVE_STOPPED)
                    break
                }
                continue
            }
            write(q)
            // A chapter that translated a page is the progress a refusal is waited out for: the count starts again, so
            // a batch that is making headway is never stopped by refusals from hours ago.
            if (end.done > 0) refusals = 0
            if (end.phase == RunPhase.CANCELLED) break
            // A chapter that went wrong on its own content (a page that cannot be decoded, a reply the engine could not
            // read) is recorded and the batch carries on with the next one, which is what the user asked for. A failure
            // the whole batch shares (no key, no quota, no network) would fail every remaining chapter the same way, so
            // the batch stops instead of walking the rest of the series into it.
            if (end.phase == RunPhase.FAILED) {
                val failure = end.failure
                // The phone ran out of room: every chapter behind this one would fail at the same byte, and the fix is
                // space rather than the engine. The chapter is recorded with the reason that has a fix, and the batch
                // stops on a save failure the folder picker can answer.
                val noRoom = (failure as? EngineFailure.Unavailable)?.takeIf { StudioTranslator.outOfRoom(it) }
                if (noRoom != null) {
                    record(chapterId, ProblemKind.SAVE_FAILED, detail = noRoom.reason, failure = SaveFailure.NO_SPACE)
                    recordStopped(q.items.drop(index).map { it.chapterId }, ProblemKind.SAVE_STOPPED)
                    break
                }
                if (failure != null && StudioTranslator.stopsTheRun(failure)) {
                    // The chapters behind this one are not abandoned: the whole remainder goes on the problem list as
                    // one entry that can be started again, so fixing the key or the connection brings them back.
                    val left = q.items.drop(index).map { it.chapterId }
                    recordStopped(left, ProblemKind.RUN_STOPPED, failure::class.simpleName.orEmpty())
                    // A provider that refused is waited out twice before he is asked to press anything. Nothing else
                    // is: a bad reply, a save that could not write and three pages failing in a row fail the same way
                    // again, and a retry of those spends his money to reproduce a known red.
                    if (failure is EngineFailure.QuotaExceeded || failure is EngineFailure.RateLimited) {
                        scheduleAutoRetry(left)
                    }
                    break
                }
                if (end.failedPages > 0) {
                    // With no engine failure behind it, the pages are what could not be read: that is the one case where
                    // "try again" cannot help, so the record keeps the difference for the row to act on. The pages are
                    // named by their number on the chapter, which is what he is looking for when he opens the row.
                    val cause = if (failure == null) PageFailure.SOURCE else PageFailure.ENGINE
                    val numbers = chapterPages.filter { it.id in end.failedPageIds }.map { it.index + 1 }.sorted()
                    val where = when {
                        numbers.isEmpty() -> ""
                        numbers.size == 1 -> "page ${numbers.first()}"
                        else -> "pages " + numbers.joinToString(", ")
                    }
                    val why = reasonOf(failure)
                    record(
                        chapterId, ProblemKind.PAGES_FAILED, pages = end.failedPages, pageFailure = cause,
                        detail = listOf(where, why).filter { it.isNotEmpty() }.joinToString(": "),
                    )
                } else {
                    // The chapter stopped with no page counted as failed: the run's own last failure is what says why,
                    // and without it the row reads the same whether the engine was refused or a page could not be read.
                    record(chapterId, ProblemKind.CHAPTER_FAILED, detail = reasonOf(failure))
                }
            }
        }
        finish(q)
    }

    /**
     * Puts the chapters a copy-in could not read on the problem list.
     *
     * A chapter that opens and holds no page is not a chapter that was run and finished: the copy-in drops it, and
     * leaving it out in silence is how a series came back one chapter short with nothing said about it. They have no
     * chapter in the Studio, so the record carries their own name and no id.
     */
    suspend fun recordUnread(series: String, names: List<String>) {
        if (names.isEmpty()) return
        val rows = names.map { name ->
            BatchProblem(chapterId = 0, chapter = name, series = series, kind = ProblemKind.CHAPTER_EMPTY, at = now())
        }
        // The same chapter unreadable again says the same thing, so it is replaced rather than piled up; rows about other
        // chapters, and about other things entirely, are left where they are.
        settings.addProblems(rows) { other -> rows.any { it.sameAs(other) } }
    }

    /**
     * Puts a copy-in that threw on the problem list, naming the chapter it was on.
     *
     * The copy-in runs before the runner holds the queue: it copies each chapter into the Studio and asks the folder for
     * its pages, so a chapter the importer refuses - no room on the phone, an archive it cannot open, a file it cannot
     * read - throws where there is no batch record yet to carry the word. The batch does not start, and this row is the
     * one thing that says why: the same kind the runner uses for a chapter it cannot copy back in from the tree, because
     * the fix is the same one, the folder and the file the row names.
     */
    suspend fun recordCopyFailed(series: String, chapter: String, detail: String) {
        val row = BatchProblem(
            chapterId = 0,
            chapter = chapter,
            series = series,
            kind = ProblemKind.CHAPTER_COPY_FAILED,
            detail = detail,
            at = now(),
        )
        // The same chapter failing the same way again says the same thing, so it is replaced rather than piled up - in
        // the store's own edit, as the other writers here do: the list read before it is a list something else may have
        // changed since (a batch recording a failure, the sheet answering a row).
        settings.addProblem(row) { other -> row.sameAs(other) }
    }

    /**
     * Keeps a chapter that went wrong in front of the user, beside any earlier one, newest first.
     *
     * The chapter's own name and series are read here rather than at the point of failure, so a record made from a run
     * that had no save to fail still reads as the chapter the user picked.
     */
    private suspend fun record(
        chapterId: Long,
        kind: ProblemKind,
        pages: Int = 0,
        detail: String = "",
        chapter: String = "",
        series: String = "",
        failure: SaveFailure? = null,
        pageFailure: PageFailure? = null,
    ) {
        val row = repo.getChapter(chapterId)
        val manga = row?.let { repo.getManga(it.mangaId) }
        val problem = BatchProblem(
            chapterId = chapterId,
            // The name the sheet showed him, then the chapter's own title, then the name its source gave it. Never the
            // id: "Chapter 137" on a row is a database key wearing a chapter's clothes, and it is not a name he has seen.
            chapter = chapter.ifEmpty { row?.title?.ifEmpty { null } ?: sourceName(chapterId).orEmpty() },
            series = series.ifEmpty { manga?.title?.ifEmpty { null } ?: sourceSeries(chapterId).orEmpty() },
            kind = kind,
            pages = pages,
            detail = detail,
            failure = failure,
            pageFailure = pageFailure,
            at = now(),
        )
        // One record per chapter: a chapter that fails again replaces what was said about it before.
        settings.addProblem(problem) { it.chapterId == chapterId }
    }

    /**
     * Waits out a provider refusal, then carries the same batch on: 60 seconds, then 240, then nothing.
     *
     * The wait is a countdown the sheet draws, and stopping it leaves the problem row he already has. It carries on the
     * batch rather than starting one - the same queue, folder, sources and gate answers - so the pages already done are
     * skipped and nothing is paid for twice.
     */
    private fun scheduleAutoRetry(chapterIds: List<Long>) {
        if (chapterIds.isEmpty()) return
        // Two waits, then he decides: a third refusal is not a blip.
        val seconds = waitFor(refusals + 1) ?: return
        refusals++
        arm(until = now() + seconds * 1000L, attempt = refusals, chapterIds = chapterIds)
    }

    /**
     * The wait before refusal number [attempt] carries the batch on, in seconds; null when that refusal stops for good.
     *
     * The rule itself, in one place a test can read without a clock: two waits, then nothing.
     */
    internal fun waitFor(attempt: Int): Int? = autoRetrySeconds.getOrNull(attempt - 1)

    /**
     * Holds the wait itself from a due time that is already written down. Called when a refusal schedules one, and again
     * when the service comes back to a record that says a wait is owed.
     */
    private fun arm(until: Long, attempt: Int, chapterIds: List<Long>) {
        refusals = maxOf(refusals, attempt)
        autoRetryJob?.cancel()
        autoRetryJob = scope.launch {
            // The due time goes into the record as the wait is armed, so a process that dies mid-wait leaves the batch
            // waiting in storage rather than lost: the service reads it back and arms this again.
            _queue.value?.let { write(it.copy(retryAt = until, retryAttempt = attempt)) }
            while (true) {
                val left = ((until - now()) / 1000L).toInt()
                _autoRetry.value = AutoRetry(attempt, left.coerceAtLeast(0), chapterIds)
                if (left <= 0) break
                delay(250)
            }
            _autoRetry.value = null
            _queue.value?.let { write(it.copy(retryAt = null, retryAttempt = attempt)) }
            carryOn(chapterIds)
        }
    }

    /**
     * A wait that was still running when the process died is not carried on at the next start: it is dropped, and the
     * batch stays stopped where it is with its problem row.
     *
     * His call, and it is the cheaper one: if he has opened the app again he is inside it anyway, so pressing Try again
     * costs him nothing - and a batch that starts itself while he is looking at something else is a spend he did not
     * ask for at that moment. The record's due time is cleared here so nothing re-arms it behind his back.
     */
    fun dropStaleAutoRetry() {
        val q = _queue.value ?: return
        if (q.retryAt == null) return
        scope.launch { write(q.copy(retryAt = null, retryAttempt = 0)) }
    }

    /** Stops the wait and leaves the batch where it is: the problem row is still there, with Try again on it. */
    fun cancelAutoRetry() {
        autoRetryJob?.cancel()
        autoRetryJob = null
        _autoRetry.value = null
        // What is left is the problem row he already has, so the record no longer says a wait is owed.
        _queue.value?.let { q ->
            if (q.retryAt != null) scope.launch { write(q.copy(retryAt = null, retryAttempt = 0)) }
        }
    }

    /**
     * Puts the chapters a batch-wide failure left behind on the problem list as one entry.
     *
     * One entry and not one per chapter: what happened is a single thing (the key, the quota, the network), and a
     * series of two hundred chapters would otherwise bury the list under two hundred copies of the same sentence.
     */
    private suspend fun recordStopped(chapterIds: List<Long>, kind: ProblemKind, detail: String = "") {
        val first = chapterIds.firstOrNull() ?: return
        val row = repo.getChapter(first)
        val manga = row?.let { repo.getManga(it.mangaId) }
        val problem = BatchProblem(
            chapterId = first,
            // A stop can leave chapters the Studio never held: their names come from the batch's own record rather than
            // being left empty, and never from an id.
            chapter = row?.title?.ifEmpty { null } ?: sourceName(first).orEmpty(),
            series = manga?.title?.ifEmpty { null } ?: sourceSeries(first).orEmpty(),
            kind = kind,
            pages = chapterIds.size,
            detail = detail,
            chapterIds = chapterIds,
            at = now(),
        )
        // Replaced when it is about the same chapters: starting that batch again and stopping in the same place says the
        // same thing. A stop that left other chapters behind is a separate thing waiting for him, and one entry per kind
        // would erase the earlier one the moment a second series stopped, which is the failure this record exists to
        // prevent.
        // The same set of chapters, not merely one chapter in common: matching on any overlap erased the row about
        // chapters 5-7 when a later stop named 6-9, and the earlier row was the only place those chapters were named.
        val sameChapters = { other: BatchProblem -> other.kind == kind && other.chapterIds.toSet() == chapterIds.toSet() }
        settings.addProblem(problem, sameChapters)
    }

    /** The name a chapter's source gave it, from the batch's own record: the fallback once the Studio no longer holds it. */
    private fun sourceName(chapterId: Long): String? = _queue.value?.items
        ?.firstOrNull { it.chapterId == chapterId }?.source
        ?.let { source -> source.title.ifBlank { source.name } }
        ?.ifBlank { null }

    /** The series a chapter was copied from, for a record made after that series left the Studio. */
    private fun sourceSeries(chapterId: Long): String? = _queue.value?.items
        ?.firstOrNull { it.chapterId == chapterId }?.source?.series?.ifBlank { null }

    /**
     * Why a chapter failed, in the words the record can keep.
     *
     * The row says what happened to the chapter; this says what the failure was, which is the thing a reader can act on.
     * The engine's own reason is used where it has one, and the failure's own kind where it does not: that is what the
     * detail line under the row is for.
     */
    private fun reasonOf(failure: EngineFailure?): String = when (failure) {
        null -> ""
        is EngineFailure.Unavailable -> failure.reason
        is EngineFailure.Overloaded -> failure.reason.ifBlank { failure::class.simpleName.orEmpty() }
        is EngineFailure.Malformed, is EngineFailure.Network, is EngineFailure.MissingKey,
        is EngineFailure.QuotaExceeded, is EngineFailure.RateLimited, is EngineFailure.ModelMissing,
        is EngineFailure.PackMissing,
        -> failure::class.simpleName.orEmpty()
        // Every one of his own keys was tried: the record keeps how many, which is what says the batch cannot go on
        // without a new key. The reader's row names each key and its own reason.
        is EngineFailure.CustomKeysExhausted -> "CustomKeysExhausted(${failure.keys.size})"
    }

    /**
     * Ends a batch whose driver threw: the chapter it was on goes on the problem list, the chapters behind it are marked
     * as not reached, and nothing is left marked as running.
     *
     * Marked cancelled rather than failed so the batch reads as what it is (stopped part-way, with the rest of his series
     * still his to run): [pendingResume] offers a cancelled batch back, and [carryOn] starts it again from the first
     * chapter it did not reach.
     */
    private suspend fun stop(t: Throwable) {
        val q = _queue.value ?: return
        val chapterId = q.items.getOrNull(q.current)?.chapterId
        val next = q.items.indices.fold(q) { acc, i ->
            when (acc.items[i].status) {
                BatchStatus.QUEUED, BatchStatus.RUNNING -> acc.withStatus(i, BatchStatus.CANCELLED)
                else -> acc
            }
        }.copy(paused = false, updatedAt = now())
        _queue.value = next
        publishHold()
        endCancelQuestion()
        // The record is what survives a kill, so it is written even though the run is over. A record write that fails
        // here has nothing left to report to: the queue in memory is already the stopped one.
        runCatching { writeRecord { _queue.value } }
        if (chapterId != null) {
            // The exception's own name is a code, not a reason: the row says what the app can say about it, and the
            // log keeps the rest.
            runCatching { record(chapterId, ProblemKind.CHAPTER_FAILED, detail = StudioTranslator.UNKNOWN_ERROR) }
            // And the chapter it died on is not left working behind a record that says the batch stopped: its run is
            // cancelled, the same answer a cancel from the sheet gives. A row the driver had not reached yet is settled
            // by the drive's own end ([settleQueued]); this one is the chapter the driver was on, and it may be waiting
            // for the one run slot or in the middle of a page. Left alive, it would carry on with nothing above it and
            // write over the stopped record the moment it got the slot.
            // Only a run of this batch's: a chapter he started by hand is his, even when it is the chapter the driver
            // died on, and the row for it carries that in [ChapterRun.batchOwned].
            val row = translator.runs.value[chapterId]
            if (row != null && row.active && row.batchOwned) translator.cancel(chapterId)
        }
    }

    /**
     * Files a chapter's answer in the batches waiting their turn, so work a press has done is not run again by one of them.
     *
     * Only a chapter that was written settles: one that failed is still that batch's to try, and its working copy is
     * where the next attempt carries on from. A save with no folder picked does not settle either, though this batch is
     * finished: the chapter is translated and kept in the Studio only, so the batch waiting on it still has it to do,
     * and filing it done there skipped a chapter the library never got.
     */
    private fun settleWaiting(chapterId: Long, saved: ChapterSave) {
        if (!aSaveSettlesTheWaitingBatches(saved)) return
        var changed = false
        _waiting.update { list ->
            list.map { waiting ->
                val settled = waiting.settledChapter(chapterId)
                if (settled !== waiting) changed = true
                settled
            }
        }
        if (changed) writeWaiting()
    }

    /** A save's outcome as the batch records it: written or nothing to write into is done, a failure is a failure. */
    private fun statusOf(save: ChapterSave): BatchStatus = when (save) {
        is ChapterSave.Saved -> BatchStatus.DONE
        ChapterSave.NotChosen -> BatchStatus.DONE
        ChapterSave.FolderGone -> BatchStatus.FAILED
        is ChapterSave.Failed -> BatchStatus.FAILED
    }

    private fun finish(q: BatchQueue) {
        beforeFinishPublish?.invoke()
        val finishedAt = now()
        val previous = _queue.getAndUpdate { current ->
            // A closed or replaced batch is no longer ours. For the same batch, finalize the live record:
            // a cancel-and-remove can have cleared its saved entries while the driver was finishing.
            if (current == null || current.startedAt != q.startedAt) current
            else closedAtEnd(current).copy(paused = false, updatedAt = finishedAt)
        }
        if (previous?.startedAt != q.startedAt) return
        publishHold()
        // The question was about this batch; a batch that has reached its end is not the one it is about.
        endCancelQuestion()
        // A batch that reached its end has nothing left to run: the record exists so a killed run can carry on, and
        // writing one here would leave every restart reading a finished batch no screen offers to continue. What is
        // left is read when the record is written rather than here, so a chapter started in the meantime keeps it.
        // [BatchQueue.active] is the one answer to "has this batch anything left", and it counts a chapter waiting to be
        // copied in again as work still to do. This predicate was its own copy of the rule and left that chapter out.
        writeRecordSoon { _queue.value?.takeIf { it.active } }
    }

    /**
     * The record a drive leaves behind: every chapter it never finished is closed, whether it was waiting or being
     * worked on.
     *
     * A RUNNING item left in the record keeps the batch reading as one still going ([BatchQueue.active]), so the next
     * app open offers to carry on a batch that has nothing behind it, and the chapter it was on is run again over pages
     * it already paid for. What was done or failed is left exactly as it is: those are answers, not a stop.
     */
    internal fun closedAtEnd(queue: BatchQueue): BatchQueue = queue.items.indices.fold(queue) { acc, i ->
        when (acc.items[i].status) {
            BatchStatus.QUEUED, BatchStatus.RUNNING -> acc.withStatus(i, BatchStatus.CANCELLED)
            else -> acc
        }
    }

    /**
     * Whether a saved chapter's working copy may go: unless the batch was stopped while that chapter was being saved.
     *
     * The status read here is the queue's own, which at this point still reads the chapter as running - the done is
     * published after the copy is gone. A stop is the one answer that arrives in between, and it is the one that must
     * keep the copy.
     */
    internal fun stillWanted(status: BatchStatus?): Boolean = status != BatchStatus.CANCELLED

    /** The pages the chapters after [index] still hold, so the batch's total is known from its first chapter on. */
    private suspend fun pagesAfter(q: BatchQueue, index: Int): Int =
        q.items.drop(index + 1).filter { it.status != BatchStatus.DONE }.sumOf { item ->
            // A chapter the batch has not copied in yet has no pages in the Studio, and its source still says how many.
            repo.pageList(item.chapterId).size.takeIf { it > 0 } ?: item.source?.pages ?: 0
        }

    private fun statusOf(phase: RunPhase): BatchStatus = when (phase) {
        RunPhase.DONE -> BatchStatus.DONE
        RunPhase.FAILED -> BatchStatus.FAILED
        RunPhase.CANCELLED -> BatchStatus.CANCELLED
        else -> BatchStatus.RUNNING
    }

    /**
     * Writes [q] to the record and to the flow: the record is what survives a process kill, the flow is the UI.
     *
     * The pause is taken from the live queue rather than from [q], which is the drive's copy from the start of the
     * chapter: a batch paused while a page was in flight was written back unpaused, so a killed process came back
     * running a batch he had stopped.
     */
    private suspend fun write(q: BatchQueue) {
        publish(q.copy(paused = _queue.value?.paused ?: q.paused))
        writeRecord { _queue.value }
    }

    /** Publishes the page progress this drive measured, and answers [q] with the pause the batch actually holds. */
    private fun publishProgress(q: BatchQueue): BatchQueue {
        val live = q.copy(paused = _queue.value?.paused ?: q.paused)
        publish(live)
        return live
    }

    private fun publish(q: BatchQueue) { _queue.value = q }

    private fun write(change: (BatchQueue) -> BatchQueue) {
        val q = _queue.value ?: return
        val next = change(q)
        publish(next)
        writeRecordSoon { _queue.value }
    }

    /**
     * Writes the batch record while the lock is held, so every write of it goes through one path in the order it was
     * asked for. [value] is asked for at that moment rather than captured by the caller: the queue the caller published
     * may have been replaced by a newer one since, and the record is what a killed process comes back to.
     */
    private suspend fun writeRecord(value: () -> BatchQueue?) {
        recordWrites.withLock { settings.setStudioBatch(value()) }
    }

    /** [writeRecord] for the callers that cannot wait for it; it still lands in order, behind whatever is writing now. */
    private fun writeRecordSoon(value: () -> BatchQueue?) {
        scope.launch { writeRecord(value) }
    }

    private companion object {
        /** The waits before a refused batch carries on by itself. Two of them, then the row he presses. */
        val AUTO_RETRY_SECONDS = listOf(60, 240)

        const val TAG = "StudioBatchRunner"
    }
}

/**
 * Whether a finished chapter builds its series' glossary by itself.
 *
 * Two answers, and the switch comes first: off means no call at all, whatever the build would have found. On, the build
 * asks whether there is anything new to read, so a quiet library still costs nothing.
 */
internal fun buildsGlossaryAutomatically(autoGlossary: Boolean, worthBuilding: Boolean): Boolean =
    autoGlossary && worthBuilding

/**
 * Whether a save's answer settles that chapter in the batches waiting their turn.
 *
 * Only a chapter written into the library settles one. [ChapterSave.NotChosen] finishes the batch that saved it - there
 * is nothing more to do there - but it leaves the chapter out of the library, and a batch that was waiting on it has not
 * got it, so filing it done there skipped a chapter the library never got.
 */
internal fun aSaveSettlesTheWaitingBatches(save: ChapterSave): Boolean = save is ChapterSave.Saved
