# Libraries ship their own consumer rules; keep this file small on purpose.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keep class com.topjohnwu.superuser.** { *; }

# Archive libraries: optional codecs / desktop-only classes referenced but never used on Android.
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn net.lingala.zip4j.**
-dontwarn com.github.junrar.**
-dontwarn org.objectweb.asm.**
-dontwarn org.brotli.**
-dontwarn com.github.luben.zstd.**
-dontwarn javax.**
-dontwarn java.nio.file.**
-keep class org.apache.commons.compress.archivers.** { *; }
-keep class org.apache.commons.compress.compressors.** { *; }
-keep class com.github.junrar.** { *; }

# sora-editor TextMate: grammars/themes are parsed reflectively (gson) at runtime.
-keep class org.eclipse.tm4e.** { *; }
-keep class io.github.rosemoe.sora.langs.textmate.** { *; }
-keep class org.joni.** { *; }
-keep class org.jcodings.** { *; }
-dontwarn org.eclipse.tm4e.**
-dontwarn org.jcodings.**
-dontwarn org.joni.**
-dontwarn org.snakeyaml.**
-dontwarn com.google.errorprone.annotations.**

# APKS -> APK merge (ARSCLib) and signing (apksig) use reflection/service loading.
-keep class com.reandroid.** { *; }
-keep class com.android.apksig.** { *; }
-dontwarn com.reandroid.**
-dontwarn com.android.apksig.**

# pdfbox-android loads fonts/resources and some classes reflectively.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.tom_roush.**
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**

# ARSCLib bundles its own copies of android.util.AttributeSet and android.content.res.XmlResourceParser.
# R8 then treats them as app classes and renames them, which breaks every View constructor
# (Context, AttributeSet) -> crash whenever a layout is inflated (media3 PlayerView, etc.).
# Keeping the names makes them resolve to the real framework classes at runtime.
-keep class android.util.AttributeSet { *; }
-keep class android.content.res.XmlResourceParser { *; }
-keep class org.xmlpull.v1.** { *; }
-dontwarn org.xmlpull.v1.**
-keep class androidx.media3.ui.** { *; }

# TDLib: the native side creates TdApi objects by class/field name (JNI).
-keep class org.drinkless.tdlib.** { *; }
-dontwarn org.drinkless.tdlib.**

# Shizuku: newProcess is reached by reflection.
-keep class rikka.shizuku.** { *; }
# jump3r (pure-Java LAME) and Tink use reflection in places.
-keep class de.sciss.jump3r.** { *; }
-dontwarn de.sciss.jump3r.**
-dontwarn javax.sound.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# Termux terminal: JNI (libtermux) calls back into these.
-keep class com.termux.terminal.** { *; }
-keep class com.termux.view.** { *; }

# FTP & SFTP. MINA SSHD and FtpServer find algorithms, parsers and commands by name at runtime; their optional
# parts (BouncyCastle, Spring, JMX, logging backends) aren't shipped and are never reached on Android.
-keep class org.apache.sshd.** { *; }
-keep class net.i2p.crypto.eddsa.** { *; }
-keep class org.apache.ftpserver.** { *; }
-keep class org.apache.mina.** { *; }
-keep class org.apache.commons.net.** { *; }
-dontwarn org.apache.sshd.**
-dontwarn net.i2p.crypto.eddsa.**
-dontwarn org.apache.ftpserver.**
-dontwarn org.apache.mina.**
-dontwarn org.apache.commons.net.**
-dontwarn org.slf4j.**
-dontwarn org.springframework.**
-dontwarn org.bouncycastle.**
-dontwarn java.lang.management.**
-dontwarn javax.management.**
-dontwarn sun.security.**

# commons-net uses commons-io for its stream helpers.
-dontwarn org.apache.commons.io.**
