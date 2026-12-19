package com.filex.app.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Format {
    fun size(bytes: Long): String {
        if (bytes < 0) return "unknown size"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB", "PB", "EB")
        var v = bytes / 1024.0
        var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        return if (v >= 100) "%.0f %s".format(v, units[i]) else "%.1f %s".format(v, units[i])
    }

    private val dateFmt = ThreadLocal.withInitial { SimpleDateFormat("yy-MM-dd h:mm a", Locale.getDefault()) }
    private val fullFmt = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd h:mm:ss a", Locale.getDefault()) }

    fun date(ms: Long): String = if (ms <= 0) "" else dateFmt.get()!!.format(Date(ms))
    fun fullDate(ms: Long): String = if (ms <= 0) "—" else fullFmt.get()!!.format(Date(ms))
}
