package com.filex.app.core.fs

import java.io.OutputStream

/**
 * An output whose [OutputStream.close] tells the other side "this is the whole file" (an upload to a server). When
 * something went wrong on the way, [abort] has to come first: closing it then drops the connection instead.
 */
interface Abortable {
    /** Nothing more comes, and what came isn't the whole file. Never waits, never throws. Close it afterwards. */
    fun abort()
}

/**
 * Runs [block], which writes everything into this stream. An error or a cancel in it (the source can't be read any
 * more, say) is passed on to an upload before `use { }` closes it, so half a file never counts as a complete one.
 */
inline fun <R> OutputStream.wholeOrNothing(block: () -> R): R = try {
    block()
} catch (t: Throwable) {
    (this as? Abortable)?.abort()
    throw t
}
