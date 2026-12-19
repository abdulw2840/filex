package com.filex.app.util

import com.filex.app.core.fs.StorageRoots
import java.io.File

/**
 * One home for everything filex makes: Internal storage/FileX, with a folder per kind.
 * Tools save here unless the user picks another folder for that job.
 * (Internal storage ignores letter case, so an older "filex" folder is this same folder.)
 */
object Outputs {
    const val IMAGES = "Images"
    const val VIDEOS = "Videos"
    const val AUDIO = "Audio"
    const val PDF = "PDF"
    const val RECORDINGS = "Recordings"
    const val QR = "QR codes"
    const val APKS = "APKs"

    val root: File get() = File(StorageRoots.internal, "FileX")

    /** The folder for [kind], created if needed. */
    fun dir(kind: String): File = File(root, kind).apply { mkdirs() }
}
