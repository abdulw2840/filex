package com.filex.app.core.apps

/**
 * Permissions filex needs, granted silently through root or Shizuku when one is available, so the user isn't
 * sent through Settings screens. Without either, the caller falls back to asking in the normal way.
 * (The ADB shell user that Shizuku runs as is allowed to set these app-ops and grant runtime permissions.)
 */
object AutoGrant {
    enum class Key { ALL_FILES, INSTALL_APPS, USAGE_ACCESS, BATTERY, NOTIFICATIONS, MICROPHONE }

    private fun command(pkg: String, key: Key): String = when (key) {
        Key.ALL_FILES -> "appops set $pkg MANAGE_EXTERNAL_STORAGE allow"
        Key.INSTALL_APPS -> "appops set $pkg REQUEST_INSTALL_PACKAGES allow"
        Key.USAGE_ACCESS -> "appops set $pkg GET_USAGE_STATS allow"
        Key.BATTERY -> "dumpsys deviceidle whitelist +$pkg"
        Key.NOTIFICATIONS -> "pm grant $pkg android.permission.POST_NOTIFICATIONS"
        Key.MICROPHONE -> "pm grant $pkg android.permission.RECORD_AUDIO"
    }

    /** True if the command went through (the caller re-checks the permission itself). Blocking: call from IO. */
    fun grant(pkg: String, key: Key): Boolean {
        if (!RootShell.privileged()) return false
        return runCatching { RootShell.run(command(pkg, key)).ok }.getOrDefault(false)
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
