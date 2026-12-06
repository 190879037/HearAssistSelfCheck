// 根构建脚本：锁定 Phase 1 工具链版本
// AGP 8.10.1 正式支持 compileSdk 36（Android 16）
plugins {
    id("com.android.application") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
    // KSP 与 Kotlin 2.1.0 严格配对（Room 编译期注解处理）
    id("com.google.devtools.ksp") version "2.1.0-1.0.29" apply false
}
