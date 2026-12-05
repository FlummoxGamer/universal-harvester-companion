package app.harvester.companion.startup

import android.content.Context
import app.harvester.companion.UHLog
import com.google.mlkit.common.sdkinternal.MlKitContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lazily initializes ML Kit off the cold-start critical path since MlKitInitProvider is disabled
 * in AndroidManifest.xml. Safe to call repeatedly from any thread before OCR or Language ID.
 */
object MlKitLazyInit {
    private val initialized = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    fun registerAppContext(context: Context) {
        appContext = context.applicationContext
    }

    fun ensureInitialized(context: Context? = null): Boolean {
        if (initialized.get()) return true
        val ctx = context?.applicationContext ?: appContext ?: return false
        synchronized(this) {
            if (initialized.get()) return true
            return try {
                MlKitContext.initializeIfNeeded(ctx)
                initialized.set(true)
                true
            } catch (t: Throwable) {
                UHLog.w("startup", "ML Kit lazy init failed: ${t.message}")
                false
            }
        }
    }
}
