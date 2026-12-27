package com.filex.app.core.net.share

import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * What "Share this phone" serves: one folder, to one user name and password, over FTP and/or SFTP.
 * [anonymous] (FTP only) also lets anyone on the network read without a password; it's only allowed read-only.
 */
data class ShareConfig(
    val folder: String,
    val user: String = "filex",
    val password: String,
    val readOnly: Boolean = false,
    val anonymous: Boolean = false,
    val ftp: Boolean = true,
    val ftpPort: Int = 2121,
    val sftp: Boolean = true,
    val sftpPort: Int = 2222,
) {
    /** Guests never write, whatever [readOnly] says. */
    val guestsAllowed get() = anonymous && readOnly

    fun checks(): String? = when {
        com.filex.app.core.fs.PrivatePlaces.isPrivate(folder) -> "This folder is filex's own: choose another one to share"
        user.isBlank() -> "Enter a user name"
        user.any { it.isWhitespace() || it == ':' } -> "The user name can't contain spaces or ':'"
        user.equals("anonymous", ignoreCase = true) || user.equals("ftp", ignoreCase = true) -> "Pick another user name"
        password.length < 8 -> "Use a password of at least 8 characters"
        !ftp && !sftp -> "Turn on FTP, SFTP or both"
        ftp && ftpPort !in 1024..65535 -> "FTP port: pick a number from 1024 to 65535"
        sftp && sftpPort !in 1024..65535 -> "SFTP port: pick a number from 1024 to 65535"
        ftp && sftp && ftpPort == sftpPort -> "FTP and SFTP need different ports"
        else -> null
    }

    companion object {
        /** 10 characters a person can read out and type: no 0/O, 1/l/I. About 58 bits. */
        fun newPassword(): String {
            val chars = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            val r = SecureRandom()
            return String(CharArray(10) { chars[r.nextInt(chars.length)] })
        }
    }
}

/** Same text, compared in a time that doesn't depend on where they differ. */
internal fun sameSecret(a: String?, b: String?): Boolean {
    if (a == null || b == null) return false
    val x = MessageDigest.getInstance("SHA-256").digest(a.toByteArray(Charsets.UTF_8))
    val y = MessageDigest.getInstance("SHA-256").digest(b.toByteArray(Charsets.UTF_8))
    return MessageDigest.isEqual(x, y)
}

/**
 * Slows password guessing to a crawl: after 5 wrong logins from one address within 10 minutes, that address is
 * refused for 5 minutes (even with the right password, so guessing can't continue in the background). FTP and SFTP
 * share one, so trying both doesn't give twice the guesses.
 *
 * Checking and counting are one step ([attempt]): thirty guesses sent at the same moment are still counted one by one.
 * An IPv6 device can take any address in its network, so there the network (/64) is what counts. The clock is the
 * phone's uptime: setting the time doesn't end a wait.
 */
internal class LoginGuard(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    enum class Verdict { OK, WRONG, LOCKED }

    private class Record(var failures: Int, var first: Long, var lockedUntil: Long?)
    private val records = HashMap<String, Record>()

    /** Lets [address] try once: [right] says whether what it gave is correct, and isn't even asked while it's locked out. */
    @Synchronized
    fun attempt(address: InetAddress?, right: () -> Boolean): Verdict {
        if (locked(address)) return Verdict.LOCKED
        if (right()) { records.remove(key(address)); return Verdict.OK }
        failed(address)
        return Verdict.WRONG
    }

    @Synchronized
    fun locked(address: InetAddress?): Boolean = records[slot(address)]?.lockedUntil?.let { clock() - it < 0 } == true

    private fun failed(address: InetAddress?) {
        val now = clock()
        val r = records.getOrPut(slot(address)) { Record(0, now, null) }
        if (now - r.first > WINDOW) { r.failures = 0; r.first = now }
        if (++r.failures >= TRIES) { r.lockedUntil = now + LOCK; r.failures = 0; r.first = now }
    }

    /** The record [address] counts on. With too many to keep apart, newcomers share one: memory stays small and guessing stays slow. */
    private fun slot(address: InetAddress?): String {
        val k = key(address)
        if (k in records || records.size < MAX) return k
        val now = clock()
        records.values.removeIf { r -> now - r.first > WINDOW && r.lockedUntil.let { it == null || now - it >= 0 } }
        return if (records.size < MAX) k else "many"
    }

    private fun key(a: InetAddress?): String = when (a) {
        null -> "?"
        is java.net.Inet6Address -> a.address.take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) } + "/64"
        else -> a.hostAddress ?: "?"
    }

    private companion object {
        const val TRIES = 5
        const val WINDOW = 10 * 60_000L
        const val LOCK = 5 * 60_000L
        const val MAX = 500
    }
}
