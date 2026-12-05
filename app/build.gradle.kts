import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.bitperfect.player"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.bitperfect.player"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

fun validAar(file: java.io.File): Boolean {
    if (!file.isFile || file.length() < 1024L) return false
    return try {
        java.util.zip.ZipFile(file).use { zip ->
            zip.getEntry("AndroidManifest.xml") != null &&
                zip.getEntry("classes.jar") != null
        }
    } catch (_: Exception) {
        false
    }
}

val usbdacAar = layout.projectDirectory.file("libs/usbdac-0.2.6.aar").asFile
val usbdacMedia3Aar = layout.projectDirectory.file("libs/usbdac-media3-0.2.6.aar").asFile
val useLocalUsbdac = validAar(usbdacAar) && validAar(usbdacMedia3Aar)

if (useLocalUsbdac) {
    logger.lifecycle("Using local usbdac AARs from app/libs.")
} else {
    logger.lifecycle("Local usbdac AARs missing or invalid; using GitHub Packages (dev.usbdac:0.2.6).")
}

dependencies {
    val media3Version = "1.11.1"

    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    if (useLocalUsbdac) {
        implementation(files(usbdacAar, usbdacMedia3Aar))
    } else {
        implementation("dev.usbdac:usbdac:0.2.6")
        implementation("dev.usbdac:usbdac-media3:0.2.6")
    }

    debugImplementation("androidx.compose.ui:ui-tooling")
}
