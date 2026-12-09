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

enum class UserscriptRiskLevel {
    LOW,
    MEDIUM,
    HIGH,
}

data class UserscriptRiskFinding(
    val title: String,
    val detail: String,
    val level: UserscriptRiskLevel,
)

data class UserscriptCapabilityGroup(
    val id: String,
    val title: String,
    val summary: String,
    val rawGrants: List<String> = emptyList(),
)

data class UserscriptRiskReport(
    val level: UserscriptRiskLevel,
    val findings: List<UserscriptRiskFinding>,
    val capabilityGroups: List<UserscriptCapabilityGroup>,
    val addedCapabilities: List<String> = emptyList(),
    val addedHosts: List<String> = emptyList(),
) {
    val requiresWarning: Boolean
        get() = level != UserscriptRiskLevel.LOW || findings.isNotEmpty() || addedCapabilities.isNotEmpty()
}

data class UserscriptUpdateResult(
    val scriptName: String,
    val displayName: String,
    val currentVersion: String,
    val latestVersion: String,
    val updated: Boolean,
    val error: String? = null,
    val needsConfirmation: Boolean = false,
    val riskReport: UserscriptRiskReport? = null,
    val pendingCode: String? = null,
    val sourceUrl: String = "",
)

data class PendingUserscriptInstall(
    val sourceUrl: String,
    val rawCode: String,
    val parsed: UserscriptManager.Script,
    val existingScript: UserscriptManager.Script?,
    val riskReport: UserscriptRiskReport = UserscriptSecurityScanner.scanInstall(parsed, existingScript),
)

data class UserscriptGlobalSettings(
    val autoUpdateEnabled: Boolean = true,
    val autoUpdateIntervalHours: Int = 24, // 24 = Daily, 168 = Weekly, 0 = Manual only
    val updateOnWifiOnly: Boolean = false,
    val defaultInjectInto: String = "auto", // auto | page | content
    val allowInPrivateTabs: Boolean = false,
    val securityScanEnabled: Boolean = true,
    val warnOnUpdateEscalation: Boolean = true,
    val sensitiveSiteProtectionEnabled: Boolean = true,
    val disabledSensitiveCategories: Set<String> = emptySet(),
    val customSensitiveSites: List<String> = emptyList(),
    val allowedSensitiveSites: List<String> = emptyList(),
    val strictConnectEnforcement: Boolean = true,
    val sensitiveInputGuardEnabled: Boolean = true,
)

data class UserscriptScriptSettings(
    val autoUpdateMode: String = "default", // default | on | off
    val customUpdateUrl: String = "",
    val customDownloadUrl: String = "",
    val runAtOverride: String = "", // "" = script default
    val injectIntoOverride: String = "", // "" = global/script default, auto | page | content
    val frameMode: String = "default", // default | top | all
    val compatHandlerAlias: Boolean = false, // false = "UH Browser", true = "UserscriptManager"
    val useOriginalMatches: Boolean = true,
    val customMatches: List<String> = emptyList(),
    val customExcludes: List<String> = emptyList(),
    val disabledCapabilities: Set<String> = emptySet(),
    val customConnects: List<String> = emptyList(),
)
