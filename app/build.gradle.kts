plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.paoge.hearassist.selfcheck"
    // SDK 基线严格锁定（Phase 1 约束）：compileSdk/targetSdk = 36，minSdk = 29
    compileSdk = 36

    defaultConfig {
        applicationId = "com.paoge.hearassist.selfcheck"
        minSdk = 29
        targetSdk = 36
        versionCode = 11
        versionName = "0.4.0-phase4"
        // Phase 1 显式锁定 ABI：保留 x86_64 以兼容 Android Studio 模拟器验证；
        // 真机（一加 15）走 arm64-v8a。Phase 1 不引入 Sherpa-ONNX，保持轻量纯净。
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        debug {
            // 5C-06：测试包加后缀，与手机上正式包（含 14 场历史数据）完全隔离，
            // 签名不同也不互相覆盖；卸载测试包不影响正式数据。
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // Phase 3：sherpa-onnx 官方 AAR（纯离线流式 ASR 运行时，含 onnxruntime + JNI）
    implementation(files("libs/sherpa-onnx-2.0.1.aar"))
    // Jetpack Compose 全家桶（BOM 统一版本）
    implementation(platform("androidx.compose:compose-bom:2025.01.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // 第二章：Room 持久层（version=1 一步到位建表，schema 冻结后续只加不改）
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    // 文本管道单测（纯 JVM，不依赖 Robolectric）：四层归一 + ITN 占位符保护回归
    testImplementation("junit:junit:4.13.2")
}
