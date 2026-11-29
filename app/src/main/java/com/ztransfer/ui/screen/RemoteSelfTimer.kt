package com.ztransfer.ui.screen

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val REMOTE_SELF_TIMER_UNLIMITED = -1

internal fun isRemoteSelfTimerSeries(shotCount: Int): Boolean =
    shotCount > 1 || shotCount == REMOTE_SELF_TIMER_UNLIMITED

/**
 * One countdown, focus and capture operation, owned by the remote screen's main-thread scope.
 * Call [start] and [cancel] on that same thread. The focus callback must have a bounded timeout:
 * cancelling a request drains an already-started camera response before allowing another shot.
 */
@Stable
internal class RemoteSelfTimer(
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** Includes a cancelled focus operation until its camera response has drained. */
    var active by mutableStateOf(false)
        private set
    var remainingSeconds by mutableIntStateOf(0)
        private set
    var focusing by mutableStateOf(false)
        private set

    var totalShots by mutableIntStateOf(0)
        private set
    var processedShots by mutableIntStateOf(0)
        private set

    private var generation = 0L
    private var worker: Job? = null

    fun start(
        seconds: Int,
        isValid: () -> Boolean,
        focus: suspend () -> Boolean,
        capture: suspend () -> Unit,
        onFailure: (Throwable) -> Unit = {},
        shotCount: Int = 1,
        intervalSeconds: Int = 1,
    ): Boolean {
        require(seconds >= 0 && intervalSeconds >= 1)
        require(shotCount >= 1 || shotCount == REMOTE_SELF_TIMER_UNLIMITED)
        if (active || !scope.isActive || !isValid()) return false

        // Reserve synchronously, before launch can dispatch, so two shutter taps cannot queue shots.
        active = true
        remainingSeconds = seconds
        totalShots = shotCount
        processedShots = 0
        val request = ++generation
        val deadline = nowMillis() + seconds * 1_000L
        val task = scope.launch(start = CoroutineStart.LAZY) {
            fun requestIsValid() = generation == request && isValid()
            suspend fun awaitDeadline(targetMillis: Long): Boolean {
                while (requestIsValid()) {
                    currentCoroutineContext().ensureActive()
                    val remainingMillis = targetMillis - nowMillis()
                    if (remainingMillis <= 0L) {
                        remainingSeconds = 0
                        return true
                    }
                    remainingSeconds = ((remainingMillis + 999L) / 1_000L).toInt()
                    sleep(remainingMillis - (remainingSeconds - 1) * 1_000L)
                }
                return false
            }
            try {
                if (!awaitDeadline(deadline)) return@launch
                val unlimited = shotCount == REMOTE_SELF_TIMER_UNLIMITED
                while (unlimited || processedShots < shotCount) {
                    if (!requestIsValid()) return@launch
                    currentCoroutineContext().ensureActive()
                    focusing = true
                    val focused = withContext(NonCancellable) { focus() }
                    currentCoroutineContext().ensureActive()
                    focusing = false
                    if (!requestIsValid()) return@launch
                    if (focused) capture()
                    currentCoroutineContext().ensureActive()
                    if (!requestIsValid()) return@launch
                    processedShots++
                    if ((unlimited || processedShots < shotCount) &&
                        !awaitDeadline(nowMillis() + intervalSeconds * 1_000L)
                    ) return@launch
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (generation == request && currentCoroutineContext().isActive) {
                    onFailure(failure)
                }
            }
        }
        worker = task
        task.invokeOnCompletion {
            if (worker === task) {
                worker = null
                remainingSeconds = 0
                focusing = false
                totalShots = 0
                processedShots = 0
                active = false
            }
        }
        task.start()
        return true
    }

    fun cancel() {
        ++generation
        remainingSeconds = 0
        focusing = false
        totalShots = 0
        worker?.cancel()
    }

    /** Drain camera I/O before the caller releases the remote-control session. */
    suspend fun cancelAndJoin() {
        val task = worker
        cancel()
        task?.join()
    }
}
