// Android 2026-12 기준 최신 안정 스택: AGP 9.5 + Gradle 9.6 + Kotlin 2.4.21 + Compose BOM 2026.12.00
// AGP 9.0+는 built-in Kotlin을 제공하므로 kotlin-android 플러그인을 중복 적용하지 않습니다.
plugins {
    id("com.android.application") version "9.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("com.google.devtools.ksp") version "2.3.4" apply false
}
