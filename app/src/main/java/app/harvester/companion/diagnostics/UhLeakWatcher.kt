package app.harvester.companion.diagnostics

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import app.harvester.companion.UHLog
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight, zero-freeze native retained-object watcher for Stable builds.
 * Monitors destroyed Activities and Fragments via WeakReference + ReferenceQueue
 * without ever performing blocking heap dumps or adding launcher/App-Info UI.
 */
object UhLeakWatcher {

    private const val FIRST_CHECK_DELAY_SEC = 10L
    private const val CONFIRM_CHECK_DELAY_SEC = 6L
    private const val MAX_WATCHED = 64

    private val installed = AtomicBoolean(false)
    private val keySeq = AtomicLong(0L)
    private val refQueue = ReferenceQueue<Any>()
    private val watched = ConcurrentHashMap<Long, KeyedWeakRef>()

    private val scheduler by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "uh-leak-watcher").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
    }

    private class KeyedWeakRef(
        val key: Long,
        val className: String,
        val kind: String,
        val destroyedAtMs: Long,
        referent: Any,
        queue: ReferenceQueue<Any>,
    ) : WeakReference<Any>(referent, queue)

    fun install(application: Application) {
        if (!installed.compareAndSet(false, true)) return

        val fragmentCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentDestroyed(fm: FragmentManager, f: Fragment) {
                if (!f.javaClass.name.startsWith("app.harvester.companion")) return
                watch(f, "Fragment")
            }
        }

        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is FragmentActivity) {
                    runCatching {
                        activity.supportFragmentManager.registerFragmentLifecycleCallbacks(
                            fragmentCallbacks,
                            true,
                        )
                    }
                }
            }

            override fun onActivityDestroyed(activity: Activity) {
                if (!activity.javaClass.name.startsWith("app.harvester.companion")) return
                watch(activity, "Activity")
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        })
    }

    private fun watch(target: Any, kind: String) {
        drainQueue()
        if (watched.size >= MAX_WATCHED) {
            val oldest = watched.entries.minByOrNull { it.value.destroyedAtMs }?.key
            if (oldest != null) watched.remove(oldest)
        }
        val key = keySeq.incrementAndGet()
        val className = target.javaClass.name
        val ref = KeyedWeakRef(
            key = key,
            className = className,
            kind = kind,
            destroyedAtMs = System.currentTimeMillis(),
            referent = target,
            queue = refQueue,
        )
        watched[key] = ref

        scheduler.schedule(
            {
                drainQueue()
                val firstPass = watched[key]
                if (firstPass == null || firstPass.get() == null) {
                    watched.remove(key)
                    return@schedule
                }
                // Wait a second natural GC window before confirming retention (no blocking heap dump)
                scheduler.schedule(
                    {
                        drainQueue()
                        val confirmed = watched.remove(key) ?: return@schedule
                        if (confirmed.get() != null) {
                            val shortName = confirmed.className.substringAfterLast('.')
                            val retainedSec = ((System.currentTimeMillis() - confirmed.destroyedAtMs) / 1000L)
                                .coerceAtLeast(1L)
                            UHLog.reportLeak(
                                source = "UhLeakWatcher",
                                signature = "uw:${confirmed.kind}:${confirmed.className}",
                                summary = "$shortName (${confirmed.kind}) retained ${retainedSec}s after destroy",
                                detail = "Class: ${confirmed.className}\nType: ${confirmed.kind}",
                            )
                        }
                    },
                    CONFIRM_CHECK_DELAY_SEC,
                    TimeUnit.SECONDS,
                )
            },
            FIRST_CHECK_DELAY_SEC,
            TimeUnit.SECONDS,
        )
    }

    private fun drainQueue() {
        while (true) {
            val polled = refQueue.poll() as? KeyedWeakRef ?: break
            watched.remove(polled.key)
        }
    }
}
