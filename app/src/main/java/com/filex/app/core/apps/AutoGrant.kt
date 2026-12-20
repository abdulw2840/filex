package com.filex.app.core.apps

/**
 * Permissions filex needs, granted silently through root or Shizuku when one is available, so the user isn't
 * sent through Settings screens. Without either, the caller falls back to asking in the normal way.
 * (The ADB shell user that Shizuku runs as is allowed to set these app-ops and grant runtime permissions.)
 */
object AutoGrant {
    enum class Key { ALL_FILES, INSTALL_APPS, USAGE_ACCESS, BATTERY, NOTIFICATIONS, MICROPHONE }

    private fun command(pkg: String, key: Key): String {
        val p = RootShell.q(pkg)
        return when (key) {
            Key.ALL_FILES -> "appops set $p MANAGE_EXTERNAL_STORAGE allow"
            Key.INSTALL_APPS -> "appops set $p REQUEST_INSTALL_PACKAGES allow"
            Key.USAGE_ACCESS -> "appops set $p GET_USAGE_STATS allow"
            Key.BATTERY -> "dumpsys deviceidle whitelist ${RootShell.q("+$pkg")}"
            Key.NOTIFICATIONS -> "pm grant $p android.permission.POST_NOTIFICATIONS"
            Key.MICROPHONE -> "pm grant $p android.permission.RECORD_AUDIO"
        }
    }

    /** True if the command went through (the caller re-checks the permission itself). Blocking: call from IO. */
    fun grant(pkg: String, key: Key): Boolean {
        if (!RootShell.privileged()) return false
        if (pkg.isEmpty() || !pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }) return false
        return runCatching {
            val r = RootShell.run(command(pkg, key))
            // Some tools print the error with exit code 0.
            r.ok && (r.out + r.err).none { it.contains("Error", true) || it.contains("Failure", true) || it.contains("Exception", true) }
        }.getOrDefault(false)
    }

    /** Which permission an onboarding row stands for. */
    fun keyFor(title: String): Key? = when (title) {
        "All files access" -> Key.ALL_FILES
        "Install apps" -> Key.INSTALL_APPS
        "Usage access" -> Key.USAGE_ACCESS
        "Run in background" -> Key.BATTERY
        "Notifications" -> Key.NOTIFICATIONS
        "Microphone" -> Key.MICROPHONE
        else -> null
    }
}
