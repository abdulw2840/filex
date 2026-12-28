import java.io.FileInputStream
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) FileInputStream(keystorePropsFile).use { load(it) }
}

android {
    namespace = "com.filex.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.filex.app"
        minSdk = 26
        targetSdk = 35
        // TDLib (TeleDrive) ships native code for 4 ABIs; phones only need the ARM ones.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            // Only for the emulator tests (-PtestAbi=x86_64); released APKs never have it.
            (project.findProperty("testAbi") as String?)?.let { abiFilters += it }
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    // On CI a missing release key is an error, not a silent debug-signed APK (users couldn't update over it).
    if (System.getenv("CI") != null && !keystorePropsFile.exists()) {
        throw GradleException("keystore.properties is missing on CI: refusing to sign a release with the debug key")
    }
    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystorePropsFile.exists()) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The terminal's native part, rebuilt 16 KB page aligned (src/main/cpp/termux): the copy inside the
    // terminal-emulator release is 4 KB aligned and doesn't load on phones with 16 KB memory pages.
    externalNativeBuild {
        ndkBuild { path = file("src/main/cpp/termux/Android.mk") }
    }

    packaging {
        // filex's own libtermux.so (above) is packaged instead of the library's.
        jniLibs { pickFirsts += "**/libtermux.so" }
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES", "META-INF/INDEX.LIST", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.all {
            // A failing test prints its real message (what was expected, what came back) in the CI log.
            it.testLogging {
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                events("failed")
            }
        }
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
        )
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation("androidx.palette:palette:1.0.0")
    implementation("com.materialkolor:material-kolor:5.0.1")
    implementation(libs.tdlib)
    implementation(libs.termux.view)
    implementation(libs.termux.emulator)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.jump3r)
    implementation(libs.tink)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.coil.svg)
    // The real 7-Zip engine: 7z with passwords, header encryption, solid, threads, volumes. (LGPL; credited in the README)
    implementation(libs.sevenzip) // draws .svg files (QR codes exported as SVG)
    implementation(libs.libsu.core)
    implementation(libs.libsu.io)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.zip4j)
    implementation(libs.junrar)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.exifinterface)
    implementation(libs.androidx.webkit)
    implementation(libs.telephoto.coil3)
    implementation(platform(libs.sora.bom))
    implementation(libs.sora.editor)
    implementation(libs.sora.textmate)
    implementation(libs.arsclib)
    implementation(libs.reorderable)
    implementation(libs.markdown.m3)
    implementation(libs.apksig)
    implementation(libs.pdfbox.android)
    implementation(libs.zxing.core)
    // Camera for the QR scanner (Apache-2.0); the codes themselves are read by zxing, on the phone.
    implementation("androidx.camera:camera-core:1.7.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation(libs.telephoto.zoomable)
    // FTP & SFTP (Tools → FTP & SFTP): connecting to servers, and sharing this phone. All Apache-2.0 / CC0.
    implementation("commons-net:commons-net:3.13.0")
    implementation("org.apache.sshd:sshd-core:2.21.0")
    implementation("org.apache.sshd:sshd-sftp:2.21.0")
    implementation("net.i2p.crypto:eddsa:0.3.0")
    implementation("org.apache.ftpserver:ftpserver-core:1.2.1") {
        exclude(group = "org.springframework")
        exclude(group = "org.slf4j", module = "jcl-over-slf4j")
    }
    implementation("org.slf4j:slf4j-api:2.0.17")

    testImplementation(libs.junit)
    // Android's org.json is only a stub in unit tests: the real library, for the update-check tests.
    testImplementation("org.json:json:20240303")
    // Desktop build of the same engine so the unit tests can really create and read 7z archives.
    testImplementation("net.sf.sevenzipjbinding:sevenzipjbinding:26.06-2.3")
    testImplementation("net.sf.sevenzipjbinding:sevenzipjbinding-all-platforms:26.06-2.3")
    debugImplementation(libs.androidx.ui.tooling)
    // Tests on an emulator (.github/workflows/emulator.yml): real rendering, touches and screenshots.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    // Compose brings an older one that can't run on Android 17.
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
