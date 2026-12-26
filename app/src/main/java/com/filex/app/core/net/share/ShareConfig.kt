package com.filex.app.core.net.share

import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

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
        password.length < 6 -> "Use a password of at least 6 characters"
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
 */
internal class LoginGuard {
    private class Record(var failures: Int, var first: Long, @Volatile var lockedUntil: Long)
    private val byAddress = ConcurrentHashMap<String, Record>()

    fun locked(address: InetAddress?): Boolean {
        val r = byAddress[key(address)] ?: return false
        return synchronized(r) { System.currentTimeMillis() < r.lockedUntil }
    }

    fun failed(address: InetAddress?) {
        val now = System.currentTimeMillis()
        val r = byAddress.getOrPut(key(address)) { Record(0, now, 0) }
        synchronized(r) {
            if (now - r.first > 10 * 60_000L) { r.failures = 0; r.first = now }
            r.failures++
            if (r.failures >= 5) { r.lockedUntil = now + 5 * 60_000L; r.failures = 0; r.first = now }
        }
        if (byAddress.size > 1000) byAddress.entries.removeIf { now > it.value.lockedUntil && now - it.value.first > 10 * 60_000L }
    }

    fun succeeded(address: InetAddress?) { byAddress.remove(key(address)) }

    private fun key(a: InetAddress?) = a?.hostAddress ?: "?"
}
