import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val offlineArchive = rootProject.file("../server/bundle/localchat-offline.tar.gz")
val kiwixArchive = rootProject.file("../server/bundle/kiwix-offline.tar.gz")
val stellariumKit = rootProject.file("../server/bundle/stellarium-kit.tar.gz")
val portalArchive = rootProject.file("../server/bundle/localchat-portal.tar.gz")
val termuxApk = rootProject.file("../server/bundle/source/termux.apk")
require(offlineArchive.isFile && kiwixArchive.isFile && stellariumKit.isFile && portalArchive.isFile && termuxApk.isFile) {
    "Prepare all server archives and Termux APK first"
}
fun archiveSha256(file: java.io.File): String = MessageDigest.getInstance("SHA-256").also { digest ->
    file.inputStream().use { input ->
        val buffer = ByteArray(1024 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
}.digest().joinToString("") { "%02x".format(it) }
val archiveDigest = archiveSha256(offlineArchive)
val kiwixDigest = archiveSha256(kiwixArchive)
val stellariumKitDigest = archiveSha256(stellariumKit)
val portalDigest = archiveSha256(portalArchive)

val generatedAssets = layout.buildDirectory.dir("generated/serverAssets")
val prepareServerAssets by tasks.registering(Copy::class) {
    from(offlineArchive) { rename { "localchat-offline.bundle" } }
    from(kiwixArchive) { rename { "kiwix-offline.bundle" } }
    from(stellariumKit) { rename { "stellarium-kit.bundle" } }
    from(portalArchive) { rename { "localchat-portal.bundle" } }
    from(termuxApk)
    into(generatedAssets)
}

android {
    namespace = "app.localchat.manager"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.localchat.manager"
        minSdk = 29
        targetSdk = 35
        versionCode = 11
        versionName = "2.0.0"
        buildConfigField("String", "ARCHIVE_SHA256", "\"$archiveDigest\"")
        buildConfigField("String", "KIWIX_ARCHIVE_SHA256", "\"$kiwixDigest\"")
        buildConfigField("String", "STELLARIUM_KIT_SHA256", "\"$stellariumKitDigest\"")
        buildConfigField("String", "PORTAL_ARCHIVE_SHA256", "\"$portalDigest\"")
        buildConfigField("String", "STELLARIUM_DATA_SHA256", "\"cd83d2e891d94869e99b4165f9322ccabac77f52959c7e4267349fe2120a3a8f\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    sourceSets.getByName("main").assets.srcDir(generatedAssets)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("Assets")) dependsOn(prepareServerAssets)
}

dependencies {
    implementation(files("zxing-core-3.5.3.jar"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
