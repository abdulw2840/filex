package com.filex.app.core.apps

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import net.lingala.zip4j.ZipFile
import java.io.File
import java.io.InputStream

/** One installable piece: a base/split APK or an OBB file (inside a bundle or a plain .apk). */
data class BundlePart(val name: String, val size: Long, val kind: Kind, val entry: String?) {
    enum class Kind { BASE, SPLIT_ABI, SPLIT_DENSITY, SPLIT_LANG, SPLIT_FEATURE, OBB }
    val isApk get() = kind != Kind.OBB
}

data class ApkMeta(
    val pkg: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val icon: Drawable?,
    val installedVersion: String?,
    val installedCode: Long?,
)

/**
 * Reads a .apk or a split bundle (.apks / .apkm / .xapk / any zip of APKs).
 * Bundles are zips: we stream parts straight out of them, never extracting the whole thing.
 */
class ApkBundle private constructor(val file: File, val parts: List<BundlePart>, val isBundle: Boolean) {

    fun open(part: BundlePart): InputStream =
        if (!isBundle) file.inputStream()
        else {
            val zf = ZipFile(file)
            val h = zf.getFileHeader(part.entry) ?: run { zf.close(); error("Missing ${part.entry}") }
            // A zip bomb claims small sizes and inflates huge: stop as soon as an entry is bigger than it says it is.
            val limit = h.uncompressedSize.takeIf { it > 0 } ?: MAX_ENTRY
            object : java.io.FilterInputStream(zf.getInputStream(h)) {
                private var total = 0L
                private fun count(n: Int): Int {
                    if (n > 0) { total += n; if (total > limit) throw java.io.IOException("An entry in ${file.name} is too big (zip bomb?)") }
                    return n
                }
                override fun read(): Int { val b = super.read(); if (b >= 0) count(1); return b }
                override fun read(b: ByteArray, off: Int, len: Int): Int = count(super.read(b, off, len))
                override fun close() { try { super.close() } finally { zf.close() } }
            }
        }

    /** Splits a sensible device would install: primary ABI only, closest density, everything else. */
    fun defaultSelection(): Set<BundlePart> {
        val apks = parts.filter { it.isApk }
        val abiSplits = apks.filter { it.kind == BundlePart.Kind.SPLIT_ABI }
        val bestAbi = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi ->
            abiSplits.firstOrNull { abiOf(it.name) == abi.replace('-', '_') }
        }
        return parts.filter { p ->
            when (p.kind) {
                BundlePart.Kind.SPLIT_ABI -> bestAbi == null || p == bestAbi
                else -> true
            }
        }.toSet()
    }

    /** Parses the base APK (copied to [cacheDir] when inside a bundle). Blocking. */
    @Suppress("DEPRECATION")
    fun readMeta(context: Context): ApkMeta? {
        val base = parts.firstOrNull { it.kind == BundlePart.Kind.BASE } ?: return null
        val apk = if (!isBundle) file else File(context.cacheDir, "bundle_base_${System.nanoTime()}.apk").also { tmp ->
            if (tmp.parentFile!!.usableSpace < base.size + com.filex.app.core.fs.SpaceGuard.RESERVE) {
                throw java.io.IOException("Not enough free space to look into ${file.name} (${com.filex.app.util.Format.size(base.size)} needed)")
            }
            try { open(base).use { input -> tmp.outputStream().use { input.copyTo(it) } } } catch (e: Throwable) { tmp.delete(); throw e }
        }
        try {
            val pm = context.packageManager
            val pi = pm.getPackageArchiveInfo(apk.path, 0) ?: return null
            val ai = pi.applicationInfo ?: return null
            ai.sourceDir = apk.path
            ai.publicSourceDir = apk.path
            val installed = runCatching { pm.getPackageInfo(pi.packageName, 0) }.getOrNull()
            return ApkMeta(
                pkg = pi.packageName,
                label = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(pi.packageName),
                versionName = pi.versionName ?: "",
                versionCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong(),
                minSdk = if (Build.VERSION.SDK_INT >= 24) ai.minSdkVersion else 0,
                icon = runCatching { ai.loadIcon(pm) }.getOrNull(),
                installedVersion = installed?.versionName,
                installedCode = installed?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() },
            )
        } finally {
            if (isBundle) apk.delete()
        }
    }

    companion object {
        private const val MAX_ENTRY = 4L * 1024 * 1024 * 1024
        private const val MAX_TOTAL = 6L * 1024 * 1024 * 1024
        private val densities = setOf("ldpi", "mdpi", "tvdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi", "nodpi", "anydpi")
        private val abis = setOf("armeabi", "armeabi_v7a", "arm64_v8a", "x86", "x86_64", "mips", "mips64")

        fun isBundleName(name: String): Boolean {
            val n = name.lowercase()
            return n.endsWith(".apks") || n.endsWith(".apkm") || n.endsWith(".xapk")
        }

        /** "split_config.arm64_v8a.apk" -> "arm64_v8a" */
        private fun configOf(name: String): String? =
            name.substringAfterLast('/').removeSuffix(".apk").substringAfter("config.", "").ifEmpty { null }

        private fun abiOf(name: String) = configOf(name)?.takeIf { it in abis }

        private fun classify(entry: String, isBase: Boolean): BundlePart.Kind {
            if (isBase) return BundlePart.Kind.BASE
            val c = configOf(entry) ?: return BundlePart.Kind.SPLIT_FEATURE
            return when {
                c in abis -> BundlePart.Kind.SPLIT_ABI
                c in densities -> BundlePart.Kind.SPLIT_DENSITY
                c.length in 2..7 && c.all { it.isLetter() || it == '_' || it == '-' } -> BundlePart.Kind.SPLIT_LANG
                else -> BundlePart.Kind.SPLIT_FEATURE
            }
        }

        /** Blocking. Throws with a readable message for unusable files. */
        fun read(file: File): ApkBundle {
            if (!file.canRead()) error("Cannot read ${file.name}")
            if (file.name.endsWith(".apk", true)) {
                return ApkBundle(file, listOf(BundlePart(file.name, file.length(), BundlePart.Kind.BASE, null)), false)
            }
            ZipFile(file).use { zf ->
                if (zf.isEncrypted) error("This bundle is encrypted and can't be installed")
                val headers = zf.fileHeaders.filter { !it.isDirectory }
                val apks = headers.filter { it.fileName.endsWith(".apk", true) }
                if (apks.isEmpty()) error("No APKs found inside ${file.name}")
                if (headers.any { it.uncompressedSize > MAX_ENTRY } || headers.sumOf { it.uncompressedSize.coerceAtLeast(0) } > MAX_TOTAL) error("${file.name} is too big to unpack")
                // Base: "base.apk", else the APK named after the package (XAPK), else the largest one.
                val base = apks.firstOrNull { it.fileName.substringAfterLast('/').equals("base.apk", true) }
                    ?: apks.filter { configOf(it.fileName) == null && !it.fileName.substringAfterLast('/').startsWith("split_") }
                        .maxByOrNull { it.uncompressedSize }
                    ?: apks.maxBy { it.uncompressedSize }
                val parts = apks.map {
                    BundlePart(it.fileName.substringAfterLast('/'), it.uncompressedSize, classify(it.fileName, it === base), it.fileName)
                }.sortedBy { it.kind.ordinal } +
                    headers.filter { it.fileName.endsWith(".obb", true) }
                        .map { BundlePart(it.fileName.substringAfterLast('/'), it.uncompressedSize, BundlePart.Kind.OBB, it.fileName) }
                return ApkBundle(file, parts, true)
            }
        }
    }
}
