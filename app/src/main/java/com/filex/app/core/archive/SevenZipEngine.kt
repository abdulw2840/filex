package com.filex.app.core.archive

import net.sf.sevenzipjbinding.SevenZip

/**
 * Loads the native 7-Zip engine (7-Zip JBinding, LGPL) once. On the phone the library ships in the app;
 * in the desktop unit tests it comes from the platform jar. [available] is false if neither works,
 * and callers then use the plain-Java fallback (no passwords / volumes) or say so.
 */
object SevenZipEngine {
    private val ready: Boolean by lazy {
        runCatching { SevenZip.initLoadedLibraries(); true }.getOrNull()
            ?: runCatching { System.loadLibrary("7-Zip-JBinding"); SevenZip.initLoadedLibraries(); true }.getOrNull()
            ?: runCatching { SevenZip.initSevenZipFromPlatformJAR(); true }.getOrNull()
            ?: false
    }

    fun available(): Boolean = ready
}
