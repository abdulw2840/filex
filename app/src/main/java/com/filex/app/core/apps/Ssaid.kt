package com.filex.app.core.apps

import android.content.Context
import java.io.File
import java.security.SecureRandom

/**
 * Per-app Android ID (SSAID) changer. Root only.
 *
 * Android keeps every app's Android ID in /data/system/users/0/settings_ssaid.xml (binary "ABX" XML on
 * Android 12+), loaded into memory by the system and written back by it, so the file can't simply be
 * edited while Android runs. Changes are staged in /data/adb/filex/ssaid_pending and copied over the real
 * file either at the next boot (a small post-fs-data script, before the system starts) or right away by
 * restarting the Android framework. The original file is backed up once, for "Restore".
 */
object Ssaid {
    private const val DIR = "/data/adb/filex"
    private const val STORE = "/data/system/users/0/settings_ssaid.xml"
    private const val PENDING = "$DIR/ssaid_pending"
    private const val ORIGINAL = "$DIR/ssaid_original"
    private const val BOOT = "/data/adb/post-fs-data.d/filex_ssaid.sh"
    /** Fingerprint of Android's file when the change was saved; the change is only put in place if it still matches. */
    private const val BASE = "$DIR/ssaid_base"
    /** Android changed its file after the save (apps installed or removed): the staged change was not applied. */
    private const val STALE = "$DIR/ssaid_stale"

    /**
     * Shell lines that put the staged file in place only if Android's file is still the one it was based on.
     * Replacing a newer file would undo Android's own changes (other apps' IDs) made since saving.
     */
    private val APPLY = "P=$PENDING; S=$STORE; B=$BASE; " +
        "if [ -s \"\$P\" ] && [ -f \"\$S\" ]; then " +
        "if [ \"\$(md5sum \"\$S\" | cut -d' ' -f1)\" = \"\$(cat \"\$B\" 2>/dev/null)\" ]; then T=\"\$S.filex-tmp\"; cat \"\$P\" > \"\$T\" && chown \$(stat -c %u:%g \"\$S\") \"\$T\" && chmod \$(stat -c %a \"\$S\") \"\$T\" && " +
        "{ chcon \$(stat -c %C \"\$S\") \"\$T\" 2>/dev/null; " +
        // Android can't read the file under another label and would give every app a new ID: then it's better left alone.
        "[ \"\$(stat -c %C \"\$T\" 2>/dev/null)\" = \"\$(stat -c %C \"\$S\" 2>/dev/null)\" ]; } && mv -f \"\$T\" \"\$S\" && rm -f \"\$P\" \"\$B\" $STALE || rm -f \"\$T\"; " +
        "else touch $STALE; fi; fi"

    data class State(val current: String?, val pending: String?, val original: String?, val hasPending: Boolean, val stale: Boolean = false)

    class SsaidException(msg: String) : Exception(msg)

    private fun q(s: String) = RootShell.q(s)

    fun supported(): Boolean = android.os.Build.VERSION.SDK_INT >= 26 && RootShell.available() &&
        RootShell.run("test -f $STORE").ok

    fun random(): String {
        val b = ByteArray(8).also { SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }.let { if (it == "0000000000000000") random() else it }
    }

    fun valid(id: String) = Regex("^[0-9a-fA-F]{16}$").matches(id) && id != "0000000000000000"

    /** The XML text of a root-only file (binary ABX converted), or null if it doesn't exist. */
    private fun xml(ctx: Context, file: String): String? {
        val tmp = File(ctx.cacheDir, "ssaid_${System.nanoTime()}.xml")
        // In a sub-shell ( … ): an "exit" here must not end filex's shared root shell.
        val r = RootShell.run(
            "( umask 077; f=${q(file)}; [ -f \"\$f\" ] || exit 3; " +
                "if [ \"\$(head -c 3 \"\$f\")\" = ABX ]; then abx2xml \"\$f\" ${q(tmp.path)}; else cp -f \"\$f\" ${q(tmp.path)}; fi && chmod 600 ${q(tmp.path)} && chown ${android.os.Process.myUid()} ${q(tmp.path)} )",
        )
        return try {
            if (r.ok && tmp.isFile) tmp.readText() else null
        } finally {
            RootShell.run("rm -f ${q(tmp.path)}")
        }
    }

    private val settingRx = Regex("<setting\\b[^>]*?/>|<setting\\b[^>]*?>.*?</setting>", RegexOption.DOT_MATCHES_ALL)
    private fun attr(el: String, name: String) = Regex("\\s$name=\"([^\"]*)\"").find(el)?.groupValues?.get(1)

    private fun valueFor(xml: String?, uid: Int): String? =
        xml?.let { settingRx.findAll(it).map { m -> m.value }.firstOrNull { el -> attr(el, "name") == "$uid" }?.let { el -> attr(el, "value") } }

    /** Blocking. */
    fun read(ctx: Context, uid: Int): State {
        val cur = xml(ctx, STORE) ?: throw SsaidException("Couldn't read Android's ID storage")
        val pend = xml(ctx, PENDING)
        val orig = xml(ctx, ORIGINAL)
        val stale = RootShell.run("test -f $STALE").ok
        return State(valueFor(cur, uid), pend?.let { valueFor(it, uid) }, orig?.let { valueFor(it, uid) } ?: valueFor(cur, uid), pend != null, stale)
    }

    /** Stages [id] for [pkg]/[uid]; applied at the next reboot or by [applyNow]. Blocking. */
    fun set(ctx: Context, pkg: String, uid: Int, id: String) {
        if (!valid(id)) throw SsaidException("An Android ID is 16 characters, 0-9 and a-f")
        stage(ctx) { xml -> withValue(xml, pkg, uid, id.lowercase()) }
    }

    /** Puts back the ID the app had before filex changed anything. Blocking. */
    fun restore(ctx: Context, pkg: String, uid: Int) {
        // Without filex's backup there is nothing to go back to; deleting the entry would hand the app a new random ID.
        if (xml(ctx, ORIGINAL) == null) throw SsaidException("filex hasn't changed this app's Android ID, so there is nothing to restore")
        val orig = valueFor(xml(ctx, ORIGINAL), uid)
        stage(ctx) { xml ->
            if (orig != null) withValue(xml, pkg, uid, orig)
            else settingRx.replace(xml) { m -> if (attr(m.value, "name") == "$uid") "" else m.value } // it had none: Android makes a new one
        }
    }

    private fun withValue(xml: String, pkg: String, uid: Int, id: String): String {
        if (!pkg.matches(Regex("[A-Za-z0-9_.]+"))) throw SsaidException("Odd package name")
        var found = false
        val out = settingRx.replace(xml) { m ->
            val el = m.value
            if (attr(el, "name") != "$uid") el
            else {
                found = true
                el.replace(Regex("(\\svalue=\")[^\"]*\""), "$1$id\"").replace(Regex("(\\sdefaultValue=\")[^\"]*\""), "$1$id\"")
            }
        }
        if (found) return out
        // The app hasn't asked for its ID yet: add an entry the way Android writes them.
        val next = (settingRx.findAll(xml).mapNotNull { attr(it.value, "id")?.toLongOrNull() }.maxOrNull() ?: 0) + 1
        val el = "<setting id=\"$next\" name=\"$uid\" value=\"$id\" package=\"$pkg\" defaultValue=\"$id\" defaultSysSet=\"true\" tag=\"null\" />"
        val at = out.lastIndexOf("</settings>")
        if (at < 0) throw SsaidException("Android's ID storage has an unexpected format")
        return out.substring(0, at) + el + "\n" + out.substring(at)
    }

    private fun stage(ctx: Context, edit: (String) -> String) {
        // A change that went stale is rebuilt on top of Android's current file, not the outdated copy.
        if (RootShell.run("test -f $STALE").ok) RootShell.run("rm -f $PENDING $BASE $STALE")
        // Before reading it: if Android changes the file in between, the fingerprint no longer matches and nothing is overwritten.
        val print = RootShell.run("md5sum $STORE | cut -d' ' -f1").out.firstOrNull()?.trim()?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
            ?: throw SsaidException("Couldn't read Android's ID storage")
        val base = xml(ctx, PENDING) ?: xml(ctx, STORE) ?: throw SsaidException("Couldn't read Android's ID storage")
        val before = settingRx.findAll(base).count()
        val edited = edit(base)
        val after = settingRx.findAll(edited).count()
        // Sanity checks before anything is written: same entries give or take one, the key entry still there.
        if (before == 0 || after !in (before - 1)..(before + 1) || !edited.contains("name=\"userkey\"")) {
            throw SsaidException("The change didn't look right, so nothing was written")
        }
        val tmp = File(ctx.cacheDir, "ssaid_new_${System.nanoTime()}.xml").apply { writeText(edited) }
        try {
            val r = RootShell.run(
                "mkdir -p $DIR && chmod 700 $DIR && " +
                    "{ [ -f $ORIGINAL ] || cp -f $STORE $ORIGINAL; } && " +
                    "if [ \"\$(head -c 3 $STORE)\" = ABX ]; then xml2abx ${q(tmp.path)} $PENDING.tmp; else cp -f ${q(tmp.path)} $PENDING.tmp; fi && " +
                    // Fingerprint of Android's file as it is now (kept from the first save while changes pile up).
                    "{ { [ -s $PENDING ] && [ -s $BASE ]; } || echo $print > $BASE; } && " +
                    "mv -f $PENDING.tmp $PENDING && " +
                    "mkdir -p ${BOOT.substringBeforeLast('/')} && " +
                    "printf '%s\\n' '#!/system/bin/sh' '# filex: puts a staged Android ID change in place before Android starts' " +
                    "${RootShell.q(APPLY)} > $BOOT.tmp && chmod 755 $BOOT.tmp && mv -f $BOOT.tmp $BOOT",
            )
            if (!r.ok) throw SsaidException("Couldn't save the change: ${r.message}")
        } finally {
            tmp.delete()
        }
    }

    /** Drops a staged change that wasn't applied yet. */
    fun discardPending() { RootShell.run("rm -f $PENDING $BASE $STALE $BOOT") }

    /**
     * Applies the staged change now by restarting the Android framework (like a quick reboot: open apps
     * close, filex too). Runs detached so it survives filex being stopped with everything else.
     */
    fun applyNow(): Boolean {
        val script = "sleep 1; stop; n=0; while pidof system_server >/dev/null 2>&1 && [ \$n -lt 30 ]; do sleep 1; n=\$((n+1)); done; " +
            // If Android's system server never stopped, don't swap the file under it: leave the change staged.
            "if pidof system_server >/dev/null 2>&1; then start; else $APPLY; start; fi"
        return RootShell.run("(setsid sh -c ${q(script)} || nohup sh -c ${q(script)}) </dev/null >/dev/null 2>&1 &").ok
    }
}
