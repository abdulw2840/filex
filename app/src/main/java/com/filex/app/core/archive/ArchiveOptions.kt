package com.filex.app.core.archive

import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod

/** How a ZIP with a password is locked. */
enum class ZipEncryption(val label: String, val hint: String) {
    AES_256("AES-256", "Strong. Opens in filex, 7-Zip, WinRAR and most apps"),
    AES_128("AES-128", "Strong, a little faster"),
    ZIP_STANDARD("ZIP standard", "Old and weak, but every program can open it (even Windows Explorer)"),
}

/** Sets the password lock on [this] for the chosen kind (does nothing without a password). */
fun ZipParameters.applyEncryption(password: String?, kind: ZipEncryption) {
    if (password.isNullOrEmpty()) return
    isEncryptFiles = true
    when (kind) {
        ZipEncryption.AES_256 -> { encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 }
        ZipEncryption.AES_128 -> { encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_128 }
        ZipEncryption.ZIP_STANDARD -> encryptionMethod = EncryptionMethod.ZIP_STANDARD
    }
}

/** Everything the 7z writer can be told (the same set ZArchiver / 7-Zip offer). */
data class SevenZOptions(
    /** 0 (store) – 9 (smallest). */
    val level: Int = 5,
    /** One compressed block for all files: smaller, but one damaged byte hurts more. */
    val solid: Boolean = true,
    /** 0 = as many as the phone has. */
    val threads: Int = 0,
    val password: String? = null,
    /** Hides the file names too (needs a password). */
    val headerEncryption: Boolean = false,
    /** > 0: write name.7z.001, .002 … of this size. */
    val volumeBytes: Long = 0,
)
