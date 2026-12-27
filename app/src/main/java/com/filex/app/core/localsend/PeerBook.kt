package com.filex.app.core.localsend

/** Another LocalSend device on the network. */
data class Peer(
    val ip: String, val port: Int, val https: Boolean, val alias: String, val model: String?, val type: String?, val fingerprint: String,
    val seen: Long = System.currentTimeMillis(),
    /** The fingerprint of the certificate it really showed (SHA-256, lowercase hex); null when it hasn't been asked yet, or uses none. */
    val cert: String? = null,
    /** It answered at this address: more than an announcement, which anyone can send in another's name. */
    val answered: Boolean = false,
) {
    /** Its certificate is the one it says it has. */
    val verified: Boolean get() = https && cert != null && Fingerprints.same(cert, fingerprint)
}

/** Fingerprints are compared without looking at capitals: some devices write them in capitals. */
internal object Fingerprints {
    fun norm(fp: String) = fp.trim().lowercase()
    fun same(a: String?, b: String?) = !a.isNullOrBlank() && !b.isNullOrBlank() && norm(a) == norm(b)
    fun holds(set: Set<String>, fp: String) = fp.isNotBlank() && (fp in set || norm(fp).let { n -> set.any { norm(it) == n } })
    fun isCertificate(fp: String) = fp.length == 64 && fp.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
}

/**
 * The devices nearby. Anyone on the network can announce anything, in anyone's name, as often as they like, so:
 *
 *  • a device filex knows ([known]: a favourite, or one that proved its certificate before) is only taken over an
 *    encrypted connection, and its address only changes once the device there has shown that certificate;
 *  • an announcement never replaces a device that answered, whatever address or fingerprint it carries;
 *  • announcements have their own limit, so a thousand made-up devices push out each other, not the real ones.
 *
 * Not thread-safe by itself: [add] takes the current list and gives the new one.
 */
internal class PeerBook(private val known: (String) -> Boolean) {

    /** The list with [p] in it, or null when [p] isn't believed. */
    fun add(list: List<Peer>, p: Peer): List<Peer>? {
        val isKnown = p.fingerprint.isNotBlank() && known(p.fingerprint)
        // A device that proved who it is over an encrypted connection doesn't suddenly go without: somebody is posing as it.
        if (isKnown && !p.https) return null
        // It answered, with somebody else's certificate.
        if (isKnown && p.cert != null && !p.verified) return null
        if (p.port !in 1..65535) return null

        val same = list.firstOrNull { samePeer(it, p) }
        if (p.verified || (p.answered && !isKnown)) {
            // Asked and answered: this is what's at that address now. A proven device there only makes way for another proven one.
            val rest = list.filterNot { samePeer(it, p) || (it.ip == p.ip && (p.verified || !it.verified)) }
            return trim(rest + p)
        }
        // Only an announcement.
        if (same != null) {
            if (same.answered || same.verified || isKnown) {
                // Still there, as far as it says. Everything else it claims has to be shown first.
                return if (same.ip == p.ip && same.port == p.port) trim(list - same + same.copy(seen = p.seen)) else list
            }
            return trim(list - same + p)
        }
        return trim(list.filterNot { !it.answered && !it.verified && it.ip == p.ip && it.port == p.port } + p)
    }

    private fun samePeer(a: Peer, b: Peer) =
        if (a.fingerprint.isBlank() || b.fingerprint.isBlank()) a.fingerprint.isBlank() && b.fingerprint.isBlank() && a.ip == b.ip && a.port == b.port
        else Fingerprints.same(a.fingerprint, b.fingerprint)

    private fun trim(l: List<Peer>): List<Peer> {
        val (real, said) = l.partition { it.answered || it.verified }
        return (newest(real, MAX_REAL) + newest(said, MAX_ANNOUNCED)).sortedBy { it.alias.lowercase() }
    }

    private fun newest(l: List<Peer>, max: Int) = if (l.size <= max) l else l.sortedByDescending { it.seen }.take(max)

    companion object {
        const val MAX_REAL = 200
        const val MAX_ANNOUNCED = 60
    }
}

/**
 * Which announcements get an answer: each address once every [each] ms, and [max] altogether in [window] ms. Without
 * it, one device sending announcements in others' names has this phone call every one of them, as fast as it likes.
 */
internal class ReplyGate(
    private val each: Long = 1_500, private val max: Int = 30, private val window: Long = 10_000,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val last = LinkedHashMap<String, Long>()
    private val recent = ArrayDeque<Long>()

    @Synchronized
    fun allow(address: String): Boolean {
        val now = clock()
        while (recent.isNotEmpty() && now - recent.first() > window) recent.removeFirst()
        last.values.removeIf { now - it > maxOf(each, window) }
        if (last[address]?.let { now - it < each } == true) return false
        if (recent.size >= max) return false
        last[address] = now
        recent.addLast(now)
        return true
    }
}

/** True when [a] and [b] are on the same network, whose addresses share their first [prefix] bits. */
internal fun sameNetwork(a: ByteArray, b: ByteArray, prefix: Int): Boolean {
    if (a.size != b.size || prefix <= 0 || prefix > a.size * 8) return false
    for (i in 0 until prefix) {
        val bit = 7 - i % 8
        if ((a[i / 8].toInt() shr bit and 1) != (b[i / 8].toInt() shr bit and 1)) return false
    }
    return true
}
