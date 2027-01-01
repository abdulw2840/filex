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
        com.filex.app.core.apps.CorePackages.init(this)
        graph = AppGraph(this)
        // Right away, it only remembers where its fonts are: a PDF opened before this breaks everything about PDFs until filex is restarted.
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(this)
        // Temporary copies from earlier sessions are cleared off the main thread for faster start.
        Thread { runCatching { com.filex.app.util.TempFiles.sweep(this) } }.apply { priority = Thread.MIN_PRIORITY }.start()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(VideoFrameDecoder.Factory())
                add(SafeSvgDecoderFactory())
                // Previews of files only root / Shizuku can read (Android/data, /data, SD card raw folders).
                add(com.filex.app.ui.common.FsImageFetcherFactory { graph.fs }, com.filex.app.ui.common.FsImage::class)
                add(com.filex.app.ui.common.FsImageKeyer, com.filex.app.ui.common.FsImage::class)
            }
            .crossfade(true)
            .build()
}

/** Guards androidsvg against entity expansion (Billion Laughs / XXE): an SVG that defines its own entities isn't drawn. */
private class SafeSvgDecoderFactory : coil3.decode.Decoder.Factory {
    private val delegate = coil3.svg.SvgDecoder.Factory()
    private val entity = listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE).map { okio.ByteString.of(*"<!ENTITY".toByteArray(it)) }

    override fun create(
        result: coil3.fetch.SourceFetchResult,
        options: coil3.request.Options,
        imageLoader: ImageLoader,
    ): coil3.decode.Decoder? {
        val svg = delegate.create(result, options, imageLoader) ?: return null
        // All of it is looked through: anything can come before the definitions. What can't be read isn't drawn either.
        val safe = runCatching { entity.all { result.source.source().peek().indexOf(it) < 0 } }.getOrDefault(false)
        // Refused here, not passed on (null): Coil's own SVG reader would be asked next.
        return if (safe) svg else coil3.decode.Decoder { throw java.io.IOException("This SVG defines its own entities") }
    }
}
