package com.filex.app.core.net.share

import com.filex.app.core.fs.PrivatePlaces
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * What a device connected to "Share this phone" may reach: only what is really inside the shared folder (a link
 * leading out of it is refused), and never filex's own private places (see [PrivatePlaces]).
 *
 * Everything is judged by the real place on the storage, so a link, a different spelling or a name that isn't there
 * yet can't get around it. Anything that can't be judged is refused.
 */
internal class ShareGuard(folder: String) {
    private val root: Path = File(folder).canonicalFile.toPath()

    /** True when [file] may be seen, read, written or created. */
    fun allowed(file: File): Boolean {
        val real = real(file) ?: return false
        return real.startsWith(root) && !PrivatePlaces.isPrivate(real.toString())
    }

    /**
     * For listing [dir]: which of the entries in it may be seen. Where the folder really is gets looked up once; only
     * links are followed one by one. (Doing that for every file took seconds for a folder with thousands of photos.)
     */
    fun entriesOf(dir: File): (File) -> Boolean {
        val at = real(dir)?.takeIf { it.startsWith(root) && !PrivatePlaces.isPrivate(it.toString()) } ?: return { false }
        // A name Java can't make a path of can't be judged, so it isn't shown.
        return { f -> runCatching { if (Files.isSymbolicLink(f.toPath())) allowed(f) else !PrivatePlaces.isPrivate(at.resolve(f.name).toString()) }.getOrDefault(false) }
    }

    /** True when [file] may be deleted, or moved away: not the shared folder itself, nor a folder with a private place in it. */
    fun removable(file: File): Boolean {
        val real = real(file) ?: return false
        return real != root && allowed(file) && !PrivatePlaces.holdsPrivate(real.toFile())
    }

    /** Where [f] really is. Its part that doesn't exist yet is kept as written. Null: a link that leads nowhere, or "..". */
    private fun real(f: File): Path? = runCatching {
        var cur: Path = f.absoluteFile.toPath()
        if (cur.any { it.toString() == ".." || it.toString() == "." }) return null
        val missing = ArrayList<Path>()
        // The nearest part that exists, links counted as existing: writing "through" a dangling link would create its target.
        while (!Files.exists(cur, LinkOption.NOFOLLOW_LINKS)) {
            missing.add(0, cur.fileName ?: return null)
            cur = cur.parent ?: return null
        }
        missing.fold(cur.toRealPath()) { at, name -> at.resolve(name) }
    }.getOrNull()
}

/** Which networks sharing answers on: Wi-Fi, the hotspot, Ethernet and USB. Never mobile data or a VPN. */
internal object ShareNetworks {
    // Named one by one, and not the other way round: what a phone calls its hotspot differs from maker to maker, and
    // sharing would just not work on one that isn't in the list.
    private val away = listOf(
        "rmnet", "rev_rmnet", "ccmni", "seth", "pdp", "wwan", "wwp", "qmi", "dummy", "ip6tnl", "sit", "gre", "clat", "v4-", "xfrm", "vti",
        "tun", "utun", "tap", "wg", "ppp", "ipsec", "tailscale", "nebula", "zt", "nordlynx", "proton", "docker", "veth", "virbr", "lxc",
    )

    fun isNearby(name: String): Boolean = away.none { name.startsWith(it, ignoreCase = true) }

    /** Also by kind: a tunnel is a line to one other end, a Wi-Fi or hotspot never is. */
    fun isNearby(n: NetworkInterface): Boolean = isNearby(n.name) && !runCatching { n.isPointToPoint }.getOrDefault(false)

    /** True when a connection that arrived at this phone's address [local] came over a nearby network. */
    fun accepts(local: InetAddress?): Boolean {
        if (local == null) return false
        if (local.isLoopbackAddress) return true
        val privateAddress = when (local) {
            is Inet4Address -> local.isSiteLocalAddress || local.isLinkLocalAddress
            // fc00::/7 and fe80::/10: addresses that only mean something on the local network.
            is Inet6Address -> local.isLinkLocalAddress || (local.address[0].toInt() and 0xFE) == 0xFC
            else -> false
        }
        if (!privateAddress) return false
        val n = runCatching { NetworkInterface.getByInetAddress(local) }.getOrNull() ?: return false
        return isNearby(n)
    }
}
