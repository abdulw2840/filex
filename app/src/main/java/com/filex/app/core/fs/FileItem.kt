package com.filex.app.core.fs

/**
 * Immutable snapshot of one entry in a directory. Everything the UI needs is
 * resolved at listing time so rows never touch the disk while scrolling.
 */
data class FileItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val isSymlink: Boolean = false,
    /** Number of children for directories, or -1 when unknown/unreadable. */
    val childCount: Int = -1,
    val canRead: Boolean = true,
    val canWrite: Boolean = true,
) {
    val isHidden: Boolean get() = name.startsWith(".")
    val extension: String
        get() = if (isDirectory) "" else name.substringAfterLast('.', "").lowercase()
}

open class FsException(message: String, cause: Throwable? = null) : Exception(message, cause)
