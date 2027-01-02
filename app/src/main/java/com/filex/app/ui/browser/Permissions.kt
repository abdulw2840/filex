package com.filex.app.ui.browser

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import com.filex.app.core.archive.ArchivePaths
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.filex.app.core.apps.RootShell
import com.filex.app.core.fs.FileItem
import com.filex.app.ui.common.Fact
import com.filex.app.ui.common.FxSwitchRow
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.fieldColor
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Unix permissions: reads the mode with stat (follows links, like chmod; or root), changes it with chmod (or root chmod).
 * Root is used only when it is switched on in Settings ([useRoot]); otherwise Shizuku, if it is running.
 */
object Perms {
    /** Android/data and Android/obb on internal storage, SD cards and USB drives (storage ignores letter case). */
    private val appFolders = Regex("^(?:/storage/emulated/\\d+|/sdcard|/storage/(?!emulated/|self/)[^/]+)/Android/(?:data|obb)(?:/|$)", RegexOption.IGNORE_CASE)

    /** One spelling: "//", "/./" and ".." resolved, /storage/self/primary written as the user's own storage. */
    private fun norm(path: String): String {
        val out = ArrayList<String>()
        for (part in path.split('/')) when (part) {
            "", "." -> Unit
            ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
            else -> out += part
        }
        var s = "/" + out.joinToString("/")
        if (s == "/storage/self/primary" || s.startsWith("/storage/self/primary/")) {
            val me = runCatching { com.filex.app.core.fs.StorageRoots.internal }.getOrNull()
            if (me != null && Regex("^/storage/emulated/\\d+$").matches(me)) s = me + s.removePrefix("/storage/self/primary")
        }
        // android/DATA spelled the way it really is (root reads /data/media, which does not ignore case).
        return appCase.replace(s) { m -> m.groupValues[1] + "/Android/" + m.groupValues[2].lowercase() }
    }
    private val appCase = Regex("^(/storage/emulated/\\d+|/sdcard|/storage/(?!emulated/|self/)[^/]+)/(?i:android)/(?i:(data|obb))(?=/|$)")

    private fun isAppFolder(path: String) = !path.contains("!/") && appFolders.containsMatchIn(norm(path))

    /** Root sees Android/data and Android/obb only at their real place; Shizuku goes through /storage as is. */
    private fun realForRoot(path: String): String {
        if (!isAppFolder(path)) return path
        val p = norm(path)
        Regex("^/storage/emulated/(\\d+)/").find(p)?.let { m -> return "/data/media/${m.groupValues[1]}/" + p.substring(m.value.length) }
        if (p.startsWith("/sdcard/")) return "/data/media/0/" + p.removePrefix("/sdcard/")
        Regex("^/storage/(?!emulated/|self/)([^/]+)/").find(p)?.let { m -> return "/mnt/media_rw/${m.groupValues[1]}/" + p.substring(m.value.length) }
        return p
    }

    private class Out(val ok: Boolean, val out: List<String>, val err: List<String>)

    /** Runs [script] (built for the given path spelling) as root when allowed, else through Shizuku; null = neither. */
    private fun shell(path: String, useRoot: Boolean, script: (String) -> String): Out? = when {
        useRoot && RootShell.available() -> RootShell.run(script(realForRoot(path))).let { Out(it.ok, it.out, it.err) }
        RootShell.hasShizuku() -> RootShell.shizukuExec(script(if (isAppFolder(path)) norm(path) else path)).let { Out(it.isSuccess, it.out, it.err) }
        else -> null
    }

    fun read(path: String, useRoot: Boolean = false): Int? {
        fun viaShell() = runCatching {
            val r = shell(path, useRoot) { p -> "stat -L -c %a -- ${RootShell.q(p)}" }
            // Only stdout is the mode; a warning on stderr must not be read as one.
            if (r == null || !r.ok) null else r.out.firstOrNull { it.isNotBlank() }?.trim()?.toInt(8)
        }.getOrNull()
        // In Android/data the storage layer shows made-up modes: read the real file through root, or Shizuku when root is off.
        if (isAppFolder(path)) viaShell()?.let { return it }
        return runCatching { android.system.Os.stat(path).st_mode and 0xFFF }.getOrNull() ?: viaShell()
    }

    /** Returns null on success, or a message. Shared storage (/sdcard) ignores permissions, so it is checked afterwards. */
    fun write(path: String, mode: Int, useRoot: Boolean = false): String? {
        val direct = runCatching { android.system.Os.chmod(path, mode) }.isSuccess
        if (!(direct && read(path, useRoot) == mode)) {
            val r = shell(path, useRoot) { p -> "chmod ${Integer.toOctalString(mode)} -- ${RootShell.q(p)}" }
            if (r == null) {
                if (!direct) return if (useRoot) "Not allowed here. This needs root or Shizuku."
                    else "Not allowed here. This needs root (turn it on in Settings) or Shizuku."
            } else if (!r.ok) return (r.err + r.out).firstOrNull { it.isNotBlank() } ?: "chmod failed"
        }
        val now = read(path, useRoot) ?: return "Couldn't read the permissions back to check them"
        return if (now == mode) null
        else "This storage doesn't keep permissions (internal storage and SD cards always use their own)."
    }

    fun text(mode: Int): String {
        val sb = StringBuilder()
        for (shift in intArrayOf(6, 3, 0)) {
            val b = (mode shr shift) and 7
            // setuid / setgid / sticky show in the run column: s/S (owner, group), t/T (others).
            val special = when (shift) { 6 -> mode and 0x800 != 0; 3 -> mode and 0x400 != 0; else -> mode and 0x200 != 0 }
            val x = b and 1 != 0
            val run = when {
                !special -> if (x) 'x' else '-'
                shift == 0 -> if (x) 't' else 'T'
                else -> if (x) 's' else 'S'
            }
            sb.append(if (b and 4 != 0) 'r' else '-').append(if (b and 2 != 0) 'w' else '-').append(run)
        }
        return sb.toString() + "  (" + Integer.toOctalString(mode).padStart(3, '0') + ")"
    }
}

/** Who may do what with [item], as a line of its properties; its button opens the window that changes it. */
@Composable
fun permissionsFact(item: FileItem): Fact {
    var mode by remember(item.path) { mutableStateOf<Int?>(null) }
    var editing by remember(item.path) { mutableStateOf(false) }
    val useRoot = rootSetting()
    val remote = remoteFor(item.path)
    LaunchedEffect(item.path) {
        mode = withContext(Dispatchers.IO) { if (remote != null) remote.mode(item.path) else Perms.read(item.path, useRoot) }
    }
    if (editing) mode?.let { m -> PermissionsDialog(item, m, { editing = false }) { mode = it; editing = false } }
    val known = mode
    return Fact(
        "Permissions", if (known != null) Perms.text(known) else if (remote != null) "The server doesn't say" else (if (item.canRead) "r" else "-") + (if (item.canWrite) "w" else "-"),
        // A link has no permissions of its own: what's shown and changed is the file it points to.
        note = if (item.isSymlink) "Of the file this link points to" else null, mono = known != null || remote == null,
        end = if (known != null && !ArchivePaths.isInside(item.path)) ({ TextButton(onClick = { editing = true }) { Text("Change") } }) else null,
    )
}

/** The servers' file layer for a path on a server (its permissions are read and set there), else null. */
@Composable
private fun remoteFor(path: String): com.filex.app.core.net.RemoteFileSystem? {
    if (!com.filex.app.core.fs.RemotePaths.isInside(path)) return null
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as? com.filex.app.FilexApp
    return remember { app?.graph?.remoteFs }
}

/** The "Root access" setting (root is never used when it is off). */
@Composable
private fun rootSetting(): Boolean {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as? com.filex.app.FilexApp
    return runCatching { app?.graph?.rootEnabled }.getOrNull() ?: false
}

@Composable
private fun PermissionsDialog(item: FileItem, start: Int, onDismiss: () -> Unit, onDone: (Int) -> Unit) {
    var mode by remember { mutableIntStateOf(start) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val useRoot = rootSetting()
    val remote = remoteFor(item.path)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Permissions") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(Perms.text(mode), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Spacer(Modifier.weight(1.25f))
                    listOf("Read", "Write", "Run").forEach {
                        Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
                listOf("Owner" to 6, "Group" to 3, "Others" to 0).forEach { (who, shift) ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(who, Modifier.weight(1.25f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false)
                        listOf("read" to 4, "write" to 2, "run" to 1).forEach { (what, bit) ->
                            val mask = bit shl shift
                            Allow(mode and mask != 0, "$who: $what", Modifier.weight(1f)) { on -> mode = if (on) mode or mask else mode and mask.inv() }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                // setuid / setgid / sticky.
                var special by remember { mutableStateOf(start and 0xE00 != 0) }
                JoinedRow(Icons.Rounded.Tune, "Special", "Set user ID, set group ID, sticky", first = true, last = true, open = special, onClick = { special = !special }) {
                    listOf(
                        Triple("Set user ID", "Runs with the rights of its owner", 0x800), Triple("Set group ID", "Runs with the rights of its group", 0x400),
                        Triple("Sticky", "In a folder: everyone can delete only their own files", 0x200),
                    ).forEach { (label, hint, mask) -> FxSwitchRow(label, hint, mode and mask != 0) { on -> mode = if (on) mode or mask else mode and mask.inv() } }
                }
                if (item.isSymlink) Text("This is a link: the change applies to the file it points to.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && mode != start, onClick = {
                busy = true
                scope.launch {
                    val e = withContext(Dispatchers.IO) {
                        if (remote == null) Perms.write(item.path, mode, useRoot)
                        // On a server: set there, then read back (some servers accept the command and keep their own).
                        else if (!remote.chmod(item.path, mode)) "The server didn't allow this (not every server can change permissions)"
                        else remote.mode(item.path).let { now ->
                            when (now) {
                                mode -> null
                                null -> "The server took the change, but filex couldn't read it back to check it"
                                else -> "The server kept its own permissions (" + Integer.toOctalString(now) + ")"
                            }
                        }
                    }
                    busy = false
                    if (e == null) onDone(mode) else error = e
                }
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** One right: a tick and color when it's given. */
@Composable
private fun Allow(on: Boolean, label: String, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (on) cs.primaryContainer else fieldColor(), motionFastEffects(), label = "bg")
    val corner by animateDpAsState(if (on) 22.dp else 12.dp, motionFastSpatial(), label = "corner")
    Box(
        modifier.clip(RoundedCornerShape(corner.coerceAtLeast(0.dp))).background(bg).toggleable(on, role = Role.Checkbox, onValueChange = onChange)
            .semantics { contentDescription = label }.height(44.dp),
        contentAlignment = Alignment.Center,
    ) { if (on) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = cs.onPrimaryContainer) }
}
