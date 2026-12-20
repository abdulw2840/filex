package com.filex.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import com.topjohnwu.superuser.Shell

class FilexApp : Application(), SingletonImageLoader.Factory {
    lateinit var graph: AppGraph
        private set

    init {
        // Must be configured before any Shell is created.
        Shell.enableVerboseLogging = BuildConfig.DEBUG
        Shell.setDefaultBuilder(Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER).setTimeout(15))
    }

    override fun onCreate() {
        super.onCreate()
        com.filex.app.util.CrashLog.install(this)
        graph = AppGraph(this)
        // Temporary copies from earlier sessions (files opened from Android/data, archives, TeleDrive…).
        Thread { runCatching { com.filex.app.util.TempFiles.sweep(this) } }.apply { priority = Thread.MIN_PRIORITY }.start()
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(applicationContext)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(VideoFrameDecoder.Factory())
                add(coil3.svg.SvgDecoder.Factory())
                // Previews of files only root / Shizuku can read (Android/data, /data, SD card raw folders).
                add(com.filex.app.ui.common.FsImageFetcherFactory { graph.fs }, com.filex.app.ui.common.FsImage::class)
                add(com.filex.app.ui.common.FsImageKeyer, com.filex.app.ui.common.FsImage::class)
            }
            .crossfade(true)
            .build()
}
