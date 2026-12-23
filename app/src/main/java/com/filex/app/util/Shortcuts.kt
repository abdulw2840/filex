package com.filex.app.util

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Home-screen shortcuts made by filex carry a signature. filex's main screen can be started by any app, and a plain
 * path in that request used to be opened like the user's own tap: any app could make filex open (and, with root,
 * copy out and hand over) any file on the phone. Only a shortcut signed with this install's own key opens a file;
 * anything else only opens folders and shows files in their folder.
 */
object Shortcuts {
    /** The path in a shortcut (kept as it was, so shortcuts pinned by older versions still match). */
    const val EXTRA_PATH = "filex.shortcut"
    const val EXTRA_SIG = "filex.shortcut.sig"
    private const val PREFS = "shortcuts"
    private const val ALGO = "HmacSHA256"

    /** 32 random bytes made once per install, kept in filex's private data (never in a settings backup). */
    private fun key(c: Context): ByteArray = synchronized(this) {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = p.getString("key", null)?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
        if (saved != null && saved.size == 32) return saved
        val k = ByteArray(32).also { SecureRandom().nextBytes(it) }
        p.edit().putString("key", Base64.encodeToString(k, Base64.NO_WRAP)).commit()
        k
    }

    fun sign(c: Context, path: String): String = Base64.encodeToString(mac(key(c), path), Base64.NO_WRAP)

    /** True only for a signature this install made for exactly [path]. */
    fun verify(c: Context, path: String, sig: String?): Boolean {
        if (sig.isNullOrEmpty()) return false
        val got = runCatching { Base64.decode(sig, Base64.NO_WRAP) }.getOrNull() ?: return false
        return matches(key(c), path, got)
    }

    internal fun mac(key: ByteArray, path: String): ByteArray =
        Mac.getInstance(ALGO).apply { init(SecretKeySpec(key, ALGO)) }.doFinal(("shortcut:$path").toByteArray(Charsets.UTF_8))

    /** Compared in constant time, so the answer's timing gives nothing away. */
    internal fun matches(key: ByteArray, path: String, sig: ByteArray): Boolean = MessageDigest.isEqual(mac(key, path), sig)

    /**
     * Shortcuts pinned before signing existed are signed once, so they keep opening their file. Safe to trust:
     * Android only lets an app pin shortcuts for itself, so every "path:" shortcut of filex was made by filex.
     * Call while filex is on screen (Android limits shortcut updates from the background). Blocking.
     */
    fun signOldPinned(c: Context) {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getBoolean("oldSigned", false)) return
        val sm = c.getSystemService(ShortcutManager::class.java) ?: return
        val updates = sm.pinnedShortcuts.mapNotNull { s ->
            val intent = s.intent ?: return@mapNotNull null
            val path = intent.getStringExtra(EXTRA_PATH) ?: return@mapNotNull null
            if (!s.id.startsWith("path:") || intent.hasExtra(EXTRA_SIG)) return@mapNotNull null
            ShortcutInfo.Builder(c, s.id).setIntent(Intent(intent).putExtra(EXTRA_SIG, sign(c, path))).build()
        }
        // Not marked done when Android refused (rate limit): tried again at the next start.
        if (updates.isEmpty() || sm.updateShortcuts(updates)) p.edit().putBoolean("oldSigned", true).apply()
    }
}
