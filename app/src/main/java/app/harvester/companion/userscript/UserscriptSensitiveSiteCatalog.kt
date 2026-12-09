package app.harvester.companion.userscript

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
