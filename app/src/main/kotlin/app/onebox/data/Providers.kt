package app.onebox.data

/**
 * Server presets and the in-app guide for making an app password. Onebox signs in with IMAP/SMTP and a password
 * (no "Sign in with Google": that needs a verified Google Cloud project), so each provider's guide explains how to
 * create an app password on an Android phone.
 */
data class Provider(
    val id: String,
    val label: String,
    val domains: List<String>,
    val imapHost: String,
    val imapPort: Int = 993,
    val smtpHost: String,
    val smtpPort: Int = 465,
    val smtpSsl: Boolean = true,
    /** Where the app password is made. Opened in the browser. */
    val appPasswordUrl: String?,
    val steps: List<String>,
    /** Shown in a warning box above the steps. */
    val warning: String? = null,
    /**
     * The server files mail sent over SMTP in the Sent folder by itself (Gmail, Outlook.com / Microsoft 365). Onebox then
     * doesn't append its own copy, which would show up twice.
     */
    val savesSent: Boolean = false,
)

object Providers {
    val gmail = Provider(
        id = "gmail", label = "Gmail", domains = listOf("gmail.com", "googlemail.com"),
        imapHost = "imap.gmail.com", smtpHost = "smtp.gmail.com",
        appPasswordUrl = "https://myaccount.google.com/apppasswords",
        steps = listOf(
            "App passwords need 2-Step Verification. On your phone open Settings → Google → Manage your Google Account → Security, and turn on 2-Step Verification if it is off.",
            "Tap \"Open the app passwords page\" below (or search \"App passwords\" at the top of Manage your Google Account). Sign in again if asked.",
            "Type a name such as Onebox and tap Create.",
            "Google shows a 16-letter password in a yellow box. Copy it, come back here and paste it into App password. Spaces don't matter.",
            "You won't see that password again, but you can always make a new one. Revoking it on the same page signs Onebox out.",
        ),
        warning = "Use the app password, not your normal Google password. Work or school accounts may have app passwords turned off by their admin.",
        savesSent = true,
    )
    val yahoo = Provider(
        id = "yahoo", label = "Yahoo", domains = listOf("yahoo.com", "yahoo.co.uk", "ymail.com", "rocketmail.com"),
        imapHost = "imap.mail.yahoo.com", smtpHost = "smtp.mail.yahoo.com",
        appPasswordUrl = "https://login.yahoo.com/account/security/app-passwords",
        steps = listOf(
            "Tap \"Open the app passwords page\" below and sign in to Yahoo.",
            "Under App passwords tap Generate app password (or Get started).",
            "Name it Onebox and tap Generate password.",
            "Copy the password, come back here and paste it into App password.",
        ),
    )
    val icloud = Provider(
        id = "icloud", label = "iCloud", domains = listOf("icloud.com", "me.com", "mac.com"),
        imapHost = "imap.mail.me.com", smtpHost = "smtp.mail.me.com", smtpPort = 587, smtpSsl = false,
        appPasswordUrl = "https://account.apple.com/account/manage",
        steps = listOf(
            "Your Apple Account must have two-factor authentication on (it is for almost everyone).",
            "Tap \"Open the app passwords page\" below and sign in to your Apple Account.",
            "Go to Sign-In and Security → App-Specific Passwords and tap +.",
            "Name it Onebox, tap Create and confirm with your Apple Account password.",
            "Copy the password (xxxx-xxxx-xxxx-xxxx), come back here and paste it into App password.",
        ),
    )
    val fastmail = Provider(
        id = "fastmail", label = "Fastmail", domains = listOf("fastmail.com", "fastmail.fm"),
        imapHost = "imap.fastmail.com", smtpHost = "smtp.fastmail.com",
        appPasswordUrl = "https://app.fastmail.com/settings/security/apps",
        steps = listOf(
            "Tap \"Open the app passwords page\" below and sign in to Fastmail.",
            "Under Apps & passwords tap Manage app passwords and access → New app password.",
            "Name it Onebox, choose access to Mail (IMAP/POP/SMTP) and tap Generate password.",
            "Copy the password, come back here and paste it into App password.",
        ),
    )
    val aol = Provider(
        id = "aol", label = "AOL", domains = listOf("aol.com", "aim.com"),
        imapHost = "imap.aol.com", smtpHost = "smtp.aol.com",
        appPasswordUrl = "https://login.aol.com/account/security/app-passwords",
        steps = listOf(
            "Tap \"Open the app passwords page\" below and sign in to AOL.",
            "Tap Generate app password, name it Onebox and tap Generate password.",
            "Copy the password, come back here and paste it into App password.",
        ),
    )
    val outlook = Provider(
        id = "outlook", label = "Outlook", domains = listOf("outlook.com", "hotmail.com", "live.com", "msn.com", "hotmail.co.uk", "outlook.co.uk"),
        imapHost = "outlook.office365.com", smtpHost = "smtp-mail.outlook.com", smtpPort = 587, smtpSsl = false,
        appPasswordUrl = "https://account.live.com/proofs/manage/additional",
        steps = listOf(
            "Turn on two-step verification for your Microsoft account if it is off.",
            "Tap \"Open the app passwords page\" below, sign in, and under App passwords choose Create a new app password.",
            "Copy the password, come back here and paste it into App password.",
        ),
        warning = "Microsoft has switched off password sign-in for most Outlook.com and Hotmail accounts, so this may be refused even with an app password. Work accounts on your own domain may still work.",
        savesSent = true,
    )
    val other = Provider(
        id = "other", label = "Other", domains = emptyList(),
        imapHost = "", smtpHost = "", appPasswordUrl = null,
        steps = listOf(
            "Enter your mail provider's IMAP and SMTP servers below (they are usually in its help pages, under \"IMAP settings\" or \"use another mail app\").",
            "If your provider offers app passwords, make one for Onebox and use it instead of your normal password.",
        ),
    )

    val all = listOf(gmail, icloud, yahoo, fastmail, aol, outlook, other)

    fun byId(id: String) = all.firstOrNull { it.id == id } ?: other

    /** Preset for an email address by its domain, or [other] with guessed imap./smtp. host names. */
    fun detect(email: String): Provider {
        val domain = email.substringAfterLast('@', "").trim().lowercase()
        if (domain.isEmpty()) return other
        return all.firstOrNull { domain in it.domains } ?: other
    }

    fun guessHosts(email: String): Pair<String, String> {
        val domain = email.substringAfterLast('@', "").trim().lowercase()
        return if (domain.isEmpty()) "" to "" else "imap.$domain" to "smtp.$domain"
    }

    /** Which preset an existing account uses. */
    fun of(account: Account): Provider = all.firstOrNull { it.imapHost.equals(account.imapHost, ignoreCase = true) } ?: other
}
