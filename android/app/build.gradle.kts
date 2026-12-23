import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val selfUpdate = System.getenv("SELF_UPDATE") == "1"
val vc = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
/* Otisk nativní části: dokud se nezmění, nová verze se v appce aktualizuje bez instalace APK. */
val nativeId: String = MessageDigest.getInstance("SHA-256").let { md ->
    val files = fileTree("src/main") { exclude("assets/**") }.files.sortedBy { it.relativeTo(projectDir).invariantSeparatorsPath }
    (files + buildFile).forEach { md.update(it.readBytes()) }
    md.digest().joinToString("") { "%02x".format(it) }.take(16)
}
file("build").mkdirs()
file("build/native.txt").writeText(nativeId)
android {
    namespace = "cz.grafar"
    compileSdk = 35
    defaultConfig {
        applicationId = "cz.darkwest.grafar"
        minSdk = 26
        targetSdk = 35
        versionCode = vc
        versionName = "1.0.$vc"
        buildConfigField("String", "NATIVE", "\"$nativeId\"")
        buildConfigField("boolean", "SELF_UPDATE", selfUpdate.toString())
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    signingConfigs {
        create("rel") {
            val ks = System.getenv("KEYSTORE_FILE") ?: error("Chybí KEYSTORE_FILE (podpisový klíč ze secrets)")
            storeFile = file(ks)
            storePassword = System.getenv("KEYSTORE_PASS")
            keyAlias = System.getenv("KEY_ALIAS") ?: "grafar"
            keyPassword = System.getenv("KEYSTORE_PASS")
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("rel")
        }
    }
    buildFeatures { buildConfig = true }
    if (selfUpdate) {
        sourceSets.getByName("main").manifest.srcFile("src/main/AndroidManifest-selfupdate.xml")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
