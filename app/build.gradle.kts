import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.shipinbofangqi.player"
    compileSdk = 37
    compileSdkMinor = 1
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "app.shipinbofangqi.player"
        minSdk = 26
        targetSdk = 36
        versionCode = 17
        versionName = "1.5.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // 签名：仓库不含任何签名密钥。用自己的密钥在 local.properties 里配置：
    // signing.storeFile / signing.storePassword / signing.keyAlias / signing.keyPassword
    // 没配置时 release 包不签名（可先 assembleDebug 试用）。
    val localProps = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    val storeFilePath = localProps.getProperty("signing.storeFile", "")
    val projectKeystore = if (storeFilePath.isNotBlank()) rootProject.file(storeFilePath) else null
    signingConfigs {
        if (projectKeystore != null && projectKeystore.exists()) {
            create("projectRelease") {
                storeFile = projectKeystore
                storePassword = localProps.getProperty("signing.storePassword", "")
                keyAlias = localProps.getProperty("signing.keyAlias", "")
                keyPassword = localProps.getProperty("signing.keyPassword", "")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (projectKeystore != null && projectKeystore.exists()) {
                signingConfig = signingConfigs.getByName("projectRelease")
            }
        }
        debug {
            if (projectKeystore != null && projectKeystore.exists()) {
                signingConfig = signingConfigs.getByName("projectRelease")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests { isIncludeAndroidResources = true }
    }
    buildFeatures {
        compose = true
    }
    packaging {
        jniLibs {
            // 压缩 .so 存 APK，安装时解压，包更小
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.documentfile:documentfile:1.0.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui:1.13.0")
    implementation("androidx.compose.foundation:foundation:1.13.0")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.2")
    implementation("androidx.media3:media3-effect:1.11.2")
    implementation("androidx.media3:media3-transformer:1.11.2")
    implementation("androidx.media3:media3-muxer:1.11.2")
    // FFmpeg 软解兜底（开源 nextlib-media3ext，GPL-3.0）：系统解不了的
    // 音轨/视频轨自动换软解，治"一直转圈播不了"。只用公开库，不含任何
    // 第三方 App 的代码或 .so。
    implementation("io.github.anilbeesetti:nextlib-media3ext:1.11.1-0.19.0")
    implementation("androidx.media3:media3-ui:1.11.2")
    implementation("androidx.biometric:biometric:1.1.0")
    // 必须显式对齐：biometric 1.1.0 会拖入 2020 年的 fragment 1.2.5 /
    // appcompat 1.2.0。旧 FragmentActivity 会校验 requestCode 只能用低 16 位，
    // 而新版 ActivityResultRegistry 生成的请求码都 >= 65536，结果任何
    // 权限请求/文件选择一启动就抛 IllegalArgumentException 闪退
    // （v1.0 真机一打开就闪退就是它：启动时请求通知权限）。
    // fragment 1.5.4 / appcompat 1.7.0 与备份工具箱在同一台手机上验证过的组合一致。
    implementation("androidx.fragment:fragment:1.5.4")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.media3:media3-session:1.11.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.apache.commons:commons-compress:1.28.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.13.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

