package com.filex.app.core.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Apps the phone needs to keep working. Freezing, hiding or removing one of them can leave a black screen, no home
 * screen or no keyboard, or take away the root or Shizuku access that would undo it, and then only a computer
 * fixes the phone. Those actions are refused with the reason, for one app or a whole selection.
 * Clear data is refused where the data is the user's own (texts, contacts, calendar) or the phone's settings.
 */
object CorePackages {
    enum class Action { FREEZE, HIDE, REMOVE, CLEAR_DATA }

    @Volatile private var app: Context? = null

    /** Lets the checks see the current home screen and keyboard. Called once at start. */
    fun init(c: Context) { app = c.applicationContext }

    private const val ROOT = "filex needs it for root, and root is what would undo this"
    private const val PERMS = "apps get their permissions through it"
    private const val INSTALL = "apps are installed and updated through it"
    private const val MEDIA = "apps reach your photos, music and files through it"
    private const val NETWORK = "Wi-Fi and mobile data need it"

    /** Never frozen, hidden or removed. */
    private val SYSTEM: Map<String, String> = mapOf(
        "android" to "it's Android itself",
        "com.android.systemui" to "the phone needs it for the status bar, navigation and lock screen",
        "com.android.settings" to "it's where the phone is set up and repaired",
        "com.android.providers.settings" to "it holds the phone's settings",
        "com.android.phone" to "the phone needs it for calls and mobile data",
        "com.android.server.telecom" to "the phone needs it for calls",
        "com.android.providers.telephony" to "it holds your text messages and mobile network settings",
        "com.android.permissioncontroller" to PERMS,
        "com.google.android.permissioncontroller" to PERMS,
        "com.android.packageinstaller" to INSTALL,
        "com.google.android.packageinstaller" to INSTALL,
        "com.android.shell" to "it's how the phone is repaired from a computer",
        "com.android.externalstorage" to "apps reach phone storage through it",
        "com.android.providers.media" to MEDIA,
        "com.android.providers.media.module" to MEDIA,
        "com.google.android.providers.media.module" to MEDIA,
        "com.android.networkstack" to NETWORK,
        "com.google.android.networkstack" to NETWORK,
    )

    /** Root managers and Shizuku: never frozen or hidden (they can still be uninstalled on purpose). */
    private val ACCESS: Map<String, String> = mapOf(
        "com.topjohnwu.magisk" to ROOT,
        "io.github.vvb2060.magisk" to ROOT,
        "io.github.huskydg.magisk" to ROOT,
        "me.weishu.kernelsu" to ROOT,
        "com.rifsxd.ksunext" to ROOT,
        "me.bmax.apatch" to ROOT,
        "moe.shizuku.privileged.api" to "filex needs it to make changes like this one",
    )

    /** Data that is yours or the phone's setup: never cleared from here. */
    private val DATA: Map<String, String> = mapOf(
        "com.android.providers.settings" to "it holds the phone's settings",
        "com.android.providers.telephony" to "it holds your text messages",
        "com.android.providers.contacts" to "it holds your contacts and call history",
        "com.android.providers.calendar" to "it holds your calendar",
        "com.android.permissioncontroller" to "it holds which app does what (phone, messages, browser)",
        "com.google.android.permissioncontroller" to "it holds which app does what (phone, messages, browser)",
        "com.android.providers.media" to "it holds your albums, favourites and media library",
        "com.android.providers.media.module" to "it holds your albums, favourites and media library",
        "com.google.android.providers.media.module" to "it holds your albums, favourites and media library",
        "com.android.phone" to "it holds your SIM and mobile network settings",
        "com.android.keychain" to "it holds your certificates",
        "com.android.providers.blockednumber" to "it holds your blocked numbers",
        "com.android.providers.userdictionary" to "it holds your own dictionary",
    )

    /** Why [pkg] must not get [action], or null when it may. */
    fun reason(pkg: String, action: Action): String? {
        val c = app
        if (c != null && pkg == c.packageName) {
            return if (action == Action.CLEAR_DATA) "it's filex itself: clearing it here would delete the vault and every setting"
            else "it's filex itself"
        }
        if (action == Action.CLEAR_DATA) return DATA[pkg]
        SYSTEM[pkg]?.let { return it }
        if (action != Action.REMOVE) ACCESS[pkg]?.let { return it }
        if (c != null) {
            if (pkg == defaultHome(c)) return "it's your home screen. Pick another home app first"
            if (pkg == defaultKeyboard(c)) return "it's your keyboard. Pick another keyboard first"
        }
        return null
    }

    /** The home screen app: the default one, or the only one there is. */
    private fun defaultHome(c: Context): String? = runCatching {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val pm = c.packageManager
        val chosen = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        // No default yet: Android answers with its own chooser ("android").
        if (chosen != null && chosen != "android") chosen
        else pm.queryIntentActivities(home, 0).map { it.activityInfo.packageName }
            .filter { it != "com.android.settings" }.distinct().singleOrNull()
    }.getOrNull()

    private fun defaultKeyboard(c: Context): String? = runCatching {
        Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/')?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
