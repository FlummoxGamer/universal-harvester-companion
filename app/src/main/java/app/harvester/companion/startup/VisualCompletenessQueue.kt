package app.harvester.companion.startup

import android.os.Handler
import android.os.Looper
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Defers non-critical startup work until the first Home frame is visually complete,
 * keeping cold launch rendering uncontended.
 */
class VisualCompletenessQueue(
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
) {
    private val lock = Any()
    private val queue = ArrayDeque<() -> Unit>()
    private val visuallyComplete = AtomicBoolean(false)

    fun isVisuallyComplete(): Boolean = visuallyComplete.get()

    fun enqueue(task: () -> Unit) {
        if (visuallyComplete.get()) {
            mainHandler.post(task)
            return
        }
        val runImmediately = synchronized(lock) {
            if (visuallyComplete.get()) {
                true
            } else {
                queue.addLast(task)
                false
            }
        }
        if (runImmediately) {
            mainHandler.post(task)
        }
    }

    fun markVisuallyComplete() {
        if (!visuallyComplete.compareAndSet(false, true)) return
        val pending = synchronized(lock) {
            val copy = ArrayList<() -> Unit>(queue.size)
            while (queue.isNotEmpty()) {
                copy.add(queue.removeFirst())
            }
            copy
        }
        for (task in pending) {
            mainHandler.post(task)
        }
    }
}
