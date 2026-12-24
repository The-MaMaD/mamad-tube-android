import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "mamad.tube"
    compileSdk = 35
    defaultConfig {
        applicationId = "mamad.tube"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.11.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
}

// Exact user-supplied launcher icon: stored as base64 text (binary cannot be
// pushed via connector), decoded byte-for-byte at build time.
val decodeIvidIcon by tasks.registering {
    val b64File = layout.projectDirectory.file("icon.png.b64")
    val outFile = layout.buildDirectory.file("generated/res/ivid/drawable-nodpi/ic_launcher_exact.png")
    inputs.file(b64File)
    outputs.file(outFile)
    doLast {
        val b64 = b64File.asFile.readText().filter { !it.isWhitespace() }
        val bytes = Base64.getDecoder().decode(b64)
        val out = outFile.get().asFile
        out.parentFile.mkdirs()
        out.writeBytes(bytes)
    }
}
android {
    sourceSets {
        getByName("main") {
            res.srcDir(layout.buildDirectory.dir("generated/res/ivid"))
        }
    }
}
tasks.named("preBuild") { dependsOn(decodeIvidIcon) }
