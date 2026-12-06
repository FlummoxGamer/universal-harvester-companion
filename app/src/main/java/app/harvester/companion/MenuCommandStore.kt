package app.harvester.companion

import java.util.concurrent.CopyOnWriteArrayList

object MenuCommandStore {

    data class Command(
        val script: String,
        val id: String,
        val name: String,
        val accessKey: String,
        val checked: Boolean? = null,
        val autoClose: Boolean = true,
        val title: String = "",
    )

    private val list = CopyOnWriteArrayList<Command>()

    @Volatile var listener: (() -> Unit)? = null

    private val ON_STATE_RE = Regex("""(?:\[\s*ON\s*]|\(\s*ON\s*\)|^[\s]*[✅☑✓✔🟢]|\bON\s*$)""", RegexOption.IGNORE_CASE)
    private val OFF_STATE_RE = Regex("""(?:\[\s*OFF\s*]|\(\s*OFF\s*\)|^[\s]*[❌☐✗✘🔴⚪]|\bOFF\s*$)""", RegexOption.IGNORE_CASE)

    fun register(
        script: String,
        id: String,
        name: String,
        accessKey: String,
        checked: Boolean? = null,
        autoClose: Boolean = true,
        title: String = "",
    ) {
        val inferredChecked = checked ?: inferCheckedState(name)
        val existingIdx = list.indexOfFirst { it.script == script && it.id == id }
        val cmd = Command(
            script = script,
            id = id,
            name = name,
            accessKey = accessKey,
            checked = inferredChecked,
            autoClose = autoClose,
            title = title,
        )
        if (existingIdx >= 0) {
            list[existingIdx] = cmd
        } else {
            list.add(cmd)
        }
        listener?.invoke()
    }

    private fun inferCheckedState(label: String): Boolean? {
        val trimmed = label.trim()
        if (trimmed.isEmpty()) return null
        if (ON_STATE_RE.containsMatchIn(trimmed)) return true
        if (OFF_STATE_RE.containsMatchIn(trimmed)) return false
        return null
    }

    fun unregister(script: String, id: String) {
        list.removeAll { it.script == script && it.id == id }
        listener?.invoke()
    }

    fun clearScript(script: String) {
        list.removeAll { it.script == script }
        listener?.invoke()
    }

    fun clear() {
        list.clear()
        listener?.invoke()
    }

    fun all(): List<Command> = list.toList()

    fun forScript(script: String): List<Command> = list.filter { it.script == script }

    fun countForScript(script: String): Int = list.count { it.script == script }

    fun isEmpty(): Boolean = list.isEmpty()
}
