package app.harvester.companion.userscript

import android.content.Context
import app.harvester.companion.UserscriptManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates userscript install & security-review prompts between the GeckoView bridge,
 * manual installers, and the Compose consent/risk-report overlay sheet.
 */
object UserscriptInstallCoordinator {

    private val _pendingInstall = MutableStateFlow<PendingUserscriptInstall?>(null)
    val pendingInstall: StateFlow<PendingUserscriptInstall?> = _pendingInstall.asStateFlow()

    fun buildPendingInstall(ctx: Context, sourceUrl: String, rawCode: String): PendingUserscriptInstall? {
        if (rawCode.isBlank()) return null
        val fallbackName = sourceUrl
            .substringAfterLast('/')
            .substringBefore('?')
            .removeSuffix(".user.js")
            .removeSuffix(".js")
            .ifBlank { "script_${System.currentTimeMillis()}" }

        val parsed = UserscriptParser.parse(fallbackName, rawCode, rawCode.toByteArray().size.toLong())
        val existing = UserscriptManager.loadScripts(ctx).firstOrNull { s ->
            (parsed.namespace.isNotBlank() && s.namespace == parsed.namespace && s.displayName.equals(parsed.displayName, true)) ||
                s.displayName.equals(parsed.displayName, true) ||
                s.name.equals(parsed.name, true)
        }
        val report = UserscriptSecurityScanner.scanInstall(parsed, existing)
        return PendingUserscriptInstall(
            sourceUrl = sourceUrl,
            rawCode = rawCode,
            parsed = parsed,
            existingScript = existing,
            riskReport = report,
        )
    }

    fun requestInstall(ctx: Context, sourceUrl: String, rawCode: String): Boolean {
        if (rawCode.isBlank() || !UserscriptParser.hasUserscriptHeader(rawCode)) {
            return false
        }
        val pending = buildPendingInstall(ctx, sourceUrl, rawCode) ?: return false
        _pendingInstall.value = pending
        return true
    }

    fun dismiss() {
        _pendingInstall.value = null
    }
}
