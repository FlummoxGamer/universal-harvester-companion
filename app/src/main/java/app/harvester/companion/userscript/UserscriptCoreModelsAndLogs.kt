package app.harvester.companion.userscript

import android.content.Context
import app.harvester.companion.UserscriptManager
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// --- Section: UserscriptModels ---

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

// --- Section: UserscriptInstallCoordinator ---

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

// --- Section: UserscriptLogStore ---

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

// --- Section: UserscriptSensitiveSiteCatalog ---

enum class SensitiveSiteCategory(
    val id: String,
    val title: String,
    val subtitle: String,
) {
    BANKING_PAYMENTS(
        id = "banking_payments",
        title = "Banking, Payments & Finance",
        subtitle = "Banks, UPI, cards, brokers, payment gateways",
    ),
    CRYPTO_WALLETS(
        id = "crypto_wallets",
        title = "Crypto Wallets & Exchanges",
        subtitle = "Exchanges, DeFi apps, custody & wallet portals",
    ),
    AUTH_PASSWORDS(
        id = "auth_passwords",
        title = "Password Managers & Identity SSO",
        subtitle = "Vaults, account sign-in portals, OAuth & 2FA pages",
    ),
    GOV_HEALTH_TAX(
        id = "gov_health_tax",
        title = "Government, Tax & Healthcare",
        subtitle = "Official .gov/.mil portals, tax filings, medical records",
    ),
    CHECKOUT_BILLING(
        id = "checkout_billing",
        title = "Checkout & Billing Pages",
        subtitle = "Payment checkout, card entry, and billing portals",
    ),
    CUSTOM(
        id = "custom",
        title = "Custom Protected Site",
        subtitle = "Manually added to your protected sites list",
    ),
}

/**
 * Curated high-precision domain, TLD, subdomain, and path catalog for pausing
 * user-added scripts on sensitive financial, identity, crypto, government, and checkout pages.
 */
object UserscriptSensitiveSiteCatalog {

    val toggleableCategories: List<SensitiveSiteCategory> = listOf(
        SensitiveSiteCategory.BANKING_PAYMENTS,
        SensitiveSiteCategory.CRYPTO_WALLETS,
        SensitiveSiteCategory.AUTH_PASSWORDS,
        SensitiveSiteCategory.GOV_HEALTH_TAX,
        SensitiveSiteCategory.CHECKOUT_BILLING,
    )

    val bankingDomains: Set<String> = setOf(
        // Global payment gateways & wallets
        "paypal.com", "stripe.com", "checkout.stripe.com", "wise.com", "revolut.com",
        "venmo.com", "cash.app", "squareup.com", "klarna.com", "adyen.com",
        "razorpay.com", "paytm.com", "phonepe.com", "billdesk.com", "ccavenue.com",
        "payu.in", "payu.com", "cashfree.com", "juspay.in", "instamojo.com",
        "skrill.com", "neteller.com", "payoneer.com", "westernunion.com", "remitly.com",
        "alipay.com", "pay.google.com", "payments.google.com", "wallet.google.com",
        "appleid.apple.com", "card.apple.com",
        // Major US / UK / EU / Global banks & brokers
        "chase.com", "bankofamerica.com", "wellsfargo.com", "citi.com", "citibank.com",
        "capitalone.com", "usbank.com", "pnc.com", "truist.com", "tdbank.com",
        "americanexpress.com", "discover.com", "ally.com", "sofi.com", "chime.com",
        "fidelity.com", "vanguard.com", "schwab.com", "robinhood.com", "etrade.com",
        "interactivebrokers.com", "hsbc.com", "hsbc.co.uk", "barclays.co.uk",
        "lloydsbank.co.uk", "natwest.com", "monzo.com", "starlingbank.com", "santander.co.uk",
        "ing.com", "bnpparibas.com", "deutsche-bank.de", "ubs.com", "commbank.com.au",
        "anz.com", "westpac.com.au", "rbcroyalbank.com", "scotiabank.com", "bmo.com",
        "dbs.com", "ocbc.com", "uob.com.sg", "nubank.com.br", "mercadopago.com",
        // Major Indian banks & brokers
        "onlinesbi.sbi", "sbi.co.in", "hdfcbank.com", "icicibank.com", "axisbank.com",
        "kotak.com", "kotakbank.com", "indusind.com", "yesbank.in", "idfcfirstbank.com",
        "pnbindia.in", "bankofbaroda.in", "canarabank.com", "unionbankofindia.co.in",
        "federalbank.co.in", "rblbank.com", "zerodha.com", "kite.zerodha.com",
        "groww.in", "upstox.com", "angelone.in", "cred.club",
    )

    val bankingHostTokens: List<String> = listOf(
        "netbanking.", "ibanking.", "onlinebanking.", "ebanking.", "mobilebanking.",
        "retailbanking.", "corpbanking.", "mybank.", "securepay.", "payments.",
    )

    val cryptoDomains: Set<String> = setOf(
        "coinbase.com", "binance.com", "binance.us", "kraken.com", "okx.com",
        "bybit.com", "kucoin.com", "bitget.com", "gate.io", "htx.com",
        "crypto.com", "gemini.com", "bitstamp.net", "bitfinex.com", "uphold.com",
        "blockchain.com", "metamask.io", "phantom.app", "trustwallet.com", "ledger.com",
        "trezor.io", "rabby.io", "exodus.com", "safe.global", "uniswap.org",
        "app.uniswap.org", "aave.com", "app.aave.com", "pancakeswap.finance",
        "jup.ag", "opensea.io", "coindcx.com", "wazirx.com", "zebpay.com",
    )

    val authPasswordDomains: Set<String> = setOf(
        "1password.com", "bitwarden.com", "vault.bitwarden.com", "dashlane.com",
        "lastpass.com", "keepersecurity.com", "nordpass.com", "proton.me", "account.proton.me",
        "accounts.google.com", "myaccount.google.com", "login.microsoftonline.com",
        "login.live.com", "account.microsoft.com", "id.apple.com", "icloud.com",
        "okta.com", "auth0.com", "duosecurity.com", "login.yahoo.com",
        "account.amazon.com", "signin.aws.amazon.com", "dash.cloudflare.com",
    )

    val authHostPrefixes: List<String> = listOf(
        "accounts.", "login.", "signin.", "sign-in.", "auth.", "oauth.", "sso.", "id.", "vault.",
    )

    val govHealthTaxDomains: Set<String> = setOf(
        "irs.gov", "ssa.gov", "login.gov", "healthcare.gov", "va.gov",
        "gov.uk", "service.gov.uk", "hmrc.gov.uk", "nhs.uk", "my.gov.au",
        "canada.ca", "cra-arc.gc.ca", "incometax.gov.in", "uidai.gov.in",
        "myaadhaar.uidai.gov.in", "digilocker.gov.in", "epfindia.gov.in",
        "gst.gov.in", "parivahan.gov.in", "passportindia.gov.in",
        "turbotax.intuit.com", "intuit.com", "hrblock.com", "cleartax.in",
        "mychart.org", "epic.com", "practo.com", "1mg.com",
    )

    val govTldSuffixes: List<String> = listOf(
        ".gov", ".gov.in", ".gov.uk", ".gov.au", ".gov.ca", ".gov.sg", ".gov.br",
        ".gov.za", ".gov.nz", ".gov.my", ".gov.ph", ".gov.pk", ".gov.bd",
        ".nic.in", ".mil", ".gouv.fr", ".gob.mx", ".gob.es", ".go.jp", ".go.kr",
    )

    val checkoutPathHints: List<String> = listOf(
        "/checkout", "/payment", "/payments", "/pay/", "/billing", "/card-payment",
        "/order/pay", "/securepay", "/3ds", "/acs/", "/upi/",
    )

    val bankingTldSuffixes: List<String> = listOf(
        ".bank", ".sbi", ".finance",
    )
}
