plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val echoKeystorePath = System.getenv("ECHO_KEYSTORE_PATH")
val echoKeystorePassword = System.getenv("ECHO_KEYSTORE_PASSWORD")

android {
    namespace = "tech.echo.app"
    compileSdk = 36
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "tech.echo.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 35
        versionName = "0.7.18-hyperos-silero-v63-zhTW"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            if (!echoKeystorePath.isNullOrBlank() && !echoKeystorePassword.isNullOrBlank()) {
                storeFile = file(echoKeystorePath)
                storePassword = echoKeystorePassword
                keyAlias = "echo"
                keyPassword = echoKeystorePassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    // Google ML Kit 裝置端語音辨識：優先 Advanced（若裝置/AICore 支援），
    // 否則自動退回 Basic。兩者都在手機本機辨識，不按錄音時數計費。
    implementation("com.google.mlkit:genai-speech-recognition:1.0.0-alpha2")
    implementation("com.github.gkonovalov.android-vad:webrtc:2.0.10") // fallback
    implementation(libs.onnxruntime.android)

    // 網路只用於首次下載本機語音模型與 DeepSeek LLM；日常 ASR 不上傳錄音。
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)

    // WorkManager 保留給非即時背景工作／補漏；即時 ASR 已由 RecordingService 直接執行。
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)

    androidTestImplementation(libs.junit)
    androidTestImplementation("androidx.test:runner:1.6.2")
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}


kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
