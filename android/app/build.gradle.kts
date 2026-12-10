plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val selfUpdate = !System.getenv("KEYSTORE_FILE").isNullOrBlank()
val vc = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
android {
    namespace = "cz.grafar"
    compileSdk = 35
    defaultConfig {
        applicationId = "cz.darkwest.grafar"
        minSdk = 26
        targetSdk = 35
        versionCode = vc
        versionName = "1.0.$vc"
        buildConfigField("boolean", "SELF_UPDATE", selfUpdate.toString())
    }
    signingConfigs {
        create("rel") {
            val ks = System.getenv("KEYSTORE_FILE")
            if (ks != null && ks.isNotBlank()) {
                storeFile = file(ks)
                storePassword = System.getenv("KEYSTORE_PASS")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEYSTORE_PASS")
            } else {
                storeFile = file("../grafar.jks")
                storePassword = "grafar123"
                keyAlias = "grafar"
                keyPassword = "grafar123"
            }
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
}
