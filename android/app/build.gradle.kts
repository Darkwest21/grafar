plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val vc = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
android {
    namespace = "cz.grafar"
    compileSdk = 35
    defaultConfig {
        applicationId = "cz.grafar"
        minSdk = 26
        targetSdk = 35
        versionCode = vc
        versionName = "1.0.$vc"
    }
    signingConfigs {
        create("rel") {
            storeFile = file("../grafar.jks")
            storePassword = "grafar123"
            keyAlias = "grafar"
            keyPassword = "grafar123"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("rel")
        }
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
