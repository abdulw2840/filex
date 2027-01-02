package com.filex.app.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Format {
    /**
     * The one way sizes are shown everywhere, like MT Manager: 1024-based steps, two decimals
     * (3.05 GB, not "3.0 GB"), plain bytes below 1 KB. The exact byte count is in Properties.
     */
    fun size(bytes: Long): String {
        if (bytes < 0) return "unknown size"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB", "PB", "EB")
        var v = bytes / 1024.0
        var i = 0
        // 1023.996 KB would print as "1024.00 KB": move up a unit instead.
        while (v >= 1023.995 && i < units.lastIndex) { v /= 1024; i++ }
        return "%.2f %s".format(v, units[i])
    }

    private val dateFmt = ThreadLocal.withInitial { SimpleDateFormat("yy-MM-dd h:mm a", Locale.getDefault()) }
    private val dayFmt = ThreadLocal.withInitial { SimpleDateFormat("yy-MM-dd", Locale.getDefault()) }
    private val fullFmt = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd h:mm:ss a", Locale.getDefault()) }

    /** "1 item", "3 items". */
    fun count(n: Int, one: String): String = if (n == 1) "1 $one" else "$n ${one}s"

    fun date(ms: Long): String = if (ms <= 0) "" else dateFmt.get()!!.format(Date(ms))
    fun day(ms: Long): String = if (ms <= 0) "" else dayFmt.get()!!.format(Date(ms))
    fun fullDate(ms: Long): String = if (ms <= 0) "—" else fullFmt.get()!!.format(Date(ms))
}
