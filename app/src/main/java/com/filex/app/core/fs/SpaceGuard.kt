package com.filex.app.core.fs

import com.filex.app.util.Format

/**
 * Keeps writes of unknown size from filling the phone's storage. Data whose real size wasn't known before it
 * started (a single .gz, a download or LocalSend file without a size, an archive entry that lies about its size)
 * isn't covered by the "enough space?" check made up front, so it looks at the free space as it goes and stops
 * while [RESERVE] is still free: the phone and its other apps keep room to work, and a write through root can't
 * eat into the space Android keeps for itself.
 *
 * [free] gives the free bytes where the data is written; 0 means unknown and never stops anything.
 */
class SpaceGuard(private val free: () -> Long) {
    private var since = 0L

    /** Call after writing [bytes]. Looks every [STEP]; throws [OutOfSpace] once the storage is nearly full. */
    fun wrote(bytes: Long) {
        since += bytes
        if (since < STEP) return
        since = 0
        val left = runCatching(free).getOrDefault(0L)
        if (left in 1L until RESERVE) throw OutOfSpace(left)
    }

    /** Not an IOException on purpose: copies and downloads retry those, and a full storage won't fix itself. */
    class OutOfSpace(left: Long) :
        FsException("Stopped with only ${Format.size(left)} free, so your storage doesn't fill up. Free some space and try again.")

    companion object {
        /** What stays free. */
        const val RESERVE = 64L * 1024 * 1024

        /** How often it looks: well under [RESERVE], so the storage can't fill up between two looks. */
        const val STEP = 16L * 1024 * 1024

        /** True when [e], or what caused it, is Android's "no space left on device". */
        fun isFull(e: Throwable?): Boolean {
            var t = e
            var depth = 0
            while (t != null && depth++ < 8) {
                val m = t.message.orEmpty()
                if ("ENOSPC" in m || m.contains("No space left", ignoreCase = true)) return true
                t = t.cause
            }
            return false
        }
    }
}
