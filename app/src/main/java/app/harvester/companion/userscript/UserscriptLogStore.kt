package app.harvester.companion.userscript

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe capped ring buffer of per-script runtime logs and uncaught errors
 * backing the live Script Error Viewer UI.
 */
object UserscriptLogStore {

    private const val MAX_TOTAL_ENTRIES = 240
    private const val MAX_PER_SCRIPT = 60

    private val idGen = AtomicLong(1L)
    private val lock = Any()
    private val entries = ArrayDeque<UserscriptLogEntry>()

    private val _logsFlow = MutableStateFlow<List<UserscriptLogEntry>>(emptyList())
    val logsFlow: StateFlow<List<UserscriptLogEntry>> = _logsFlow.asStateFlow()

    fun record(
        scriptName: String,
        level: UserscriptLogLevel,
        message: String,
        pageUrl: String = "",
    ) {
        val cleanScript = scriptName.ifBlank { "userscript" }
        val cleanMsg = message.trim().take(1500)
        if (cleanMsg.isEmpty()) return

        val entry = UserscriptLogEntry(
            id = idGen.getAndIncrement(),
            scriptName = cleanScript,
            level = level,
            message = cleanMsg,
            pageUrl = pageUrl.take(300),
            timestampMs = System.currentTimeMillis(),
        )

        synchronized(lock) {
            entries.addFirst(entry)
            var countForScript = 0
            val iter = entries.iterator()
            while (iter.hasNext()) {
                val item = iter.next()
                if (item.scriptName == cleanScript) {
                    countForScript++
                    if (countForScript > MAX_PER_SCRIPT) iter.remove()
                }
            }
            while (entries.size > MAX_TOTAL_ENTRIES) {
                entries.removeLast()
            }
            _logsFlow.value = entries.toList()
        }
    }

    fun logsForScript(scriptName: String): List<UserscriptLogEntry> = synchronized(lock) {
        entries.filter { it.scriptName == scriptName }
    }

    fun errorCountForScript(scriptName: String): Int = synchronized(lock) {
        entries.count { it.scriptName == scriptName && it.level == UserscriptLogLevel.ERROR }
    }

    fun clearScript(scriptName: String) {
        synchronized(lock) {
            entries.removeAll { it.scriptName == scriptName }
            _logsFlow.value = entries.toList()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            entries.clear()
            _logsFlow.value = emptyList()
        }
    }
}
