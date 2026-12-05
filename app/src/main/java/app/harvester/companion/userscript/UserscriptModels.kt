package app.harvester.companion.userscript

import app.harvester.companion.UserscriptManager

enum class UserscriptLogLevel {
    INFO,
    WARN,
    ERROR,
}

data class UserscriptLogEntry(
    val id: Long,
    val scriptName: String,
    val level: UserscriptLogLevel,
    val message: String,
    val pageUrl: String,
    val timestampMs: Long,
)

data class UserscriptUpdateResult(
    val scriptName: String,
    val displayName: String,
    val currentVersion: String,
    val latestVersion: String,
    val updated: Boolean,
    val error: String? = null,
)

data class PendingUserscriptInstall(
    val sourceUrl: String,
    val rawCode: String,
    val parsed: UserscriptManager.Script,
    val existingScript: UserscriptManager.Script?,
)
