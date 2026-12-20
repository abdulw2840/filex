package com.filex.app.core.apps

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import com.filex.app.core.ops.TaskContext
import com.reandroid.apk.ApkBundle as ArscBundle
import com.reandroid.app.AndroidManifest
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlElement
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import javax.security.auth.x500.X500Principal

/**
 * "Antisplit": merges a split bundle into one installable APK using ARSCLib
 * (the engine behind REAndroid/APKEditor), then signs it with apksig using a
 * per-device key from AndroidKeyStore. The result has a different signature than
 * the Play Store build, so it can't update an installed Play version.
 */
object ApksToApk {
    private const val ALIAS = "filex_antisplit_signer"

    fun convert(bundle: ApkBundle, selection: List<BundlePart>, workDir: File, output: File, task: TaskContext) {
        val apks = selection.filter { it.isApk }
        task.setTotals(apks.size + 2, apks.sumOf { it.size })
        val splitDir = File(workDir, "splits").apply { mkdirs() }
        val unsigned = File(workDir, "merged-unsigned.apk")
        try {
            apks.forEachIndexed { i, part ->
                task.status("Extracting ${part.name}")
                bundle.open(part).use { input ->
                    File(splitDir, if (part.kind == BundlePart.Kind.BASE) "base.apk" else "split_$i.apk").outputStream().use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            task.progressBytes(n.toLong())
                        }
                    }
                }
                task.step(part.name)
            }
            task.status("Merging ${apks.size} APKs…")
            val arsc = ArscBundle()
            arsc.loadApkDirectory(splitDir, false)
            arsc.mergeModules(false).use { merged ->
                cleanManifest(merged.androidManifest)
                merged.refreshTable()
                merged.refreshManifest()
                merged.writeApk(unsigned)
            }
            task.step("merge")
            task.status("Signing…")
            sign(unsigned, output)
            task.step("sign")
        } finally {
            workDir.deleteRecursively()
        }
    }

    /** Remove attributes/meta-data that make Android insist on the (now merged) splits. */
    private fun cleanManifest(manifest: AndroidManifestBlock?) {
        manifest ?: return
        val names = setOf("isSplitRequired", "requiredSplitTypes", "splitTypes", AndroidManifest.NAME_extractNativeLibs)
        val ids = setOf(AndroidManifest.ID_isSplitRequired, AndroidManifest.ID_requiredSplitTypes, AndroidManifest.ID_splitTypes, AndroidManifest.ID_extractNativeLibs)
        listOfNotNull(manifest.manifestElement, manifest.applicationElement).forEach { el ->
            names.forEach { el.removeAttributesWithName(it) }
            ids.forEach { el.removeAttributesWithId(it) }
        }
        manifest.applicationElement?.let { app ->
            val drop = ArrayList<ResXmlElement>()
            for (el in app.listElements(AndroidManifest.TAG_meta_data)) {
                val v = el.searchAttributeByResourceId(AndroidManifest.ID_name)?.valueAsString ?: continue
                if (v == "com.android.dynamic.apk.fused.modules" || v.startsWith("com.android.vending.") || v.startsWith("com.android.stamp.")) drop += el
            }
            drop.forEach { app.remove(it) }
        }
        manifest.refresh()
    }

    private fun sign(input: File, output: File) {
        val tmp = File(output.parentFile, ".${output.name}.signing")
        try {
            val (key, cert) = signingKey()
            val config = ApkSigner.SignerConfig.Builder("FILEX", key, listOf(cert)).build()
            val attempt = { v1: Boolean ->
                tmp.delete()
                ApkSigner.Builder(listOf(config)).setInputApk(input).setOutputApk(tmp)
                    .setV1SigningEnabled(v1).setV2SigningEnabled(true).setV3SigningEnabled(true)
                    .apply { if (!v1) setMinSdkVersion(24) }
                    .build().sign()
            }
            // Some hardware keystores refuse SHA-1 (needed by v1 signing); fall back to v2/v3 only.
            runCatching { attempt(true) }.onFailure { attempt(false) }
            // renameTo swaps the finished file in over the old one in a single step; the old output is never deleted first.
            if (!tmp.renameTo(output)) {
                val copy = File(output.parentFile, ".${output.name}.copy")
                try {
                    tmp.copyTo(copy, overwrite = true)
                    if (!copy.renameTo(output)) throw java.io.IOException("Couldn't save ${output.name}")
                } finally { copy.delete() }
            }
        } finally {
            tmp.delete()
        }
    }

    private fun signingKey(): Pair<PrivateKey, X509Certificate> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = ks.getKey(ALIAS, null) as? PrivateKey
        val cert = ks.getCertificate(ALIAS) as? X509Certificate
        if (key != null && cert != null) return key to cert
        val now = System.currentTimeMillis()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
            initialize(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setCertificateSubject(X500Principal("CN=filex"))
                    .setCertificateSerialNumber(BigInteger.valueOf(now))
                    .setCertificateNotBefore(Date(now - 86_400_000L))
                    .setCertificateNotAfter(Date(now + 30L * 365 * 86_400_000L))
                    .build(),
            )
            generateKeyPair()
        }
        return ks.getKey(ALIAS, null) as PrivateKey to ks.getCertificate(ALIAS) as X509Certificate
    }
}
