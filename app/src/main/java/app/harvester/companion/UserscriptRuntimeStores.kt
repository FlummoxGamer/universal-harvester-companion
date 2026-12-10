package app.harvester.companion

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList

// --- Section: UserscriptStore ---

object UserscriptStore {

    private const val NAME = "uh_scripts"
    private const val KEY_ENABLED_PREFIX = "enabled_"
    private const val KEY_DISABLED_HOSTS_PREFIX = "disabled_hosts_"
    private const val KEY_DIRTY = "dirty"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private fun normalizeHost(host: String): String =
        host.trim().lowercase().removePrefix("www.")

    fun isEnabled(ctx: Context, name: String): Boolean =
        prefs(ctx).getBoolean(KEY_ENABLED_PREFIX + name, true)

    fun setEnabled(ctx: Context, name: String, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED_PREFIX + name, on).apply()
        markDirty(ctx)
    }

    fun getDisabledHosts(ctx: Context, name: String): Set<String> =
        prefs(ctx).getStringSet(KEY_DISABLED_HOSTS_PREFIX + name, emptySet())
            ?.map { normalizeHost(it) }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()

    fun isDisabledForHost(ctx: Context, name: String, host: String): Boolean {
        val norm = normalizeHost(host)
        if (norm.isEmpty()) return false
        return norm in getDisabledHosts(ctx, name)
    }

    fun isEnabledForHost(ctx: Context, name: String, host: String): Boolean =
        isEnabled(ctx, name) && !isDisabledForHost(ctx, name, host)

    fun setDisabledForHost(ctx: Context, name: String, host: String, disabled: Boolean) {
        val norm = normalizeHost(host)
        if (norm.isEmpty()) return
        val next = getDisabledHosts(ctx, name).toMutableSet()
        if (disabled) next.add(norm) else next.remove(norm)
        prefs(ctx).edit().putStringSet(KEY_DISABLED_HOSTS_PREFIX + name, next).apply()
        markDirty(ctx)
    }

    fun clearDisabledHosts(ctx: Context, name: String) {
        prefs(ctx).edit().remove(KEY_DISABLED_HOSTS_PREFIX + name).apply()
        markDirty(ctx)
    }

    fun forget(ctx: Context, name: String) {
        prefs(ctx).edit()
            .remove(KEY_ENABLED_PREFIX + name)
            .remove(KEY_DISABLED_HOSTS_PREFIX + name)
            .apply()
        markDirty(ctx)
    }

    fun markDirty(ctx: Context) {
        prefs(ctx).edit().putBoolean(KEY_DIRTY, true).apply()
        GeckoWebExtensionBridge.syncUserscriptsRegistry()
    }

    fun consumeDirty(ctx: Context): Boolean {
        val p = prefs(ctx)
        val was = p.getBoolean(KEY_DIRTY, false)
        if (was) p.edit().putBoolean(KEY_DIRTY, false).apply()
        return was
    }
}

// --- Section: MenuCommandStore ---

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
