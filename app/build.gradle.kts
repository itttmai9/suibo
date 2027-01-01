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
        versionCode = 21
        versionName = "1.5.4"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // 固定签名密钥 release.keystore 放在工程根目录，随用户自己的源码包一起保存，
    // 保证以后覆盖升级。不要公开这个文件（公开会让别人冒充本应用发更新包）。
    // 密码/别名可用 local.properties 覆盖：signing.storePassword 等。
    val localProps = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    val projectKeystore = rootProject.file("release.keystore")
    signingConfigs {
        if (projectKeystore.exists()) {
            create("projectRelease") {
                storeFile = projectKeystore
                storePassword = localProps.getProperty("signing.storePassword", "shipinbofangqi")
                keyAlias = localProps.getProperty("signing.keyAlias", "shipinbofangqi")
                keyPassword = localProps.getProperty("signing.keyPassword", "shipinbofangqi")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (projectKeystore.exists()) {
                signingConfig = signingConfigs.getByName("projectRelease")
            }
        }
        debug {
            if (projectKeystore.exists()) {
                signingConfig = signingConfigs.getByName("projectRelease")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.offline", "true")
                it.systemProperty(
                    "robolectric.dependency.dir",
                    System.getenv("HOME") + "/workspace/tools/robolectric-android-all"
                )
                it.systemProperty("screenshot.dir", System.getenv("SCREENSHOT_DIR") ?: "/tmp/vp-screenshots")
                it.maxHeapSize = "2g"
                it.testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
            }
        }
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

// 本地沙箱环境 Gradle test worker 开不了 socket，用 JavaExec 直接跑 JUnit。
// 普通开发环境直接用 ./gradlew testDebugUnitTest 即可。
fun JavaExec.configureJUnit(classEnv: String, defaultClasses: String) {
    dependsOn("compileDebugUnitTestKotlin", "packageDebugUnitTestForUnitTest", "generateDebugUnitTestConfig")
    classpath = files(
        layout.buildDirectory.dir("intermediates/javac/debugUnitTest/classes"),
        layout.buildDirectory.dir("intermediates/built_in_kotlinc/debugUnitTest/compileDebugUnitTestKotlin/classes"),
        layout.buildDirectory.dir("intermediates/java_res/debugUnitTest/processDebugUnitTestJavaRes/out"),
        layout.buildDirectory.dir("generated/res/resValues/debugUnitTest"),
        configurations.getByName("debugUnitTestRuntimeClasspath"),
        layout.buildDirectory.dir("intermediates/aar_main_jar/debug/bundleDebugClassesToRuntimeJar"),
        layout.buildDirectory.dir("intermediates/runtime_library_classes_jar/debug/bundleDebugClassesToRuntimeJar"),
        layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes"),
        layout.buildDirectory.dir("intermediates/javac/debug/classes"),
        layout.buildDirectory.dir("intermediates/java_res/debug/processDebugJavaRes/out"),
        layout.buildDirectory.dir("intermediates/merged_java_res/debug/mergeDebugJavaResource")
    )
    classpath += files(
        System.getenv("ANDROID_HOME") + "/platforms/android-37.1/android.jar",
        layout.buildDirectory.dir("intermediates/unit_test_config_directory/debugUnitTest/generateDebugUnitTestConfig/out")
    )
    classpath += files(
        file(System.getenv("HOME") + "/workspace/tools/gradle-home-vp/caches/9.3.1/transforms")
            .walkTopDown().filter { it.isFile && it.name == "classes.jar" }.toList()
    )
    workingDir = projectDir
    mainClass.set("org.junit.runner.JUnitCore")
    args = (System.getenv(classEnv) ?: defaultClasses).split(",")
    maxHeapSize = "2g"
    jvmArgs("--add-opens", "java.base/java.net=ALL-UNNAMED")
    systemProperty("robolectric.offline", "true")
    System.getenv("TMPDIR")?.let { systemProperty("java.io.tmpdir", it) }
    systemProperty(
        "robolectric.dependency.dir",
        System.getenv("HOME") + "/workspace/tools/robolectric-android-all"
    )
    systemProperty("screenshot.dir", System.getenv("SCREENSHOT_DIR") ?: "/tmp/vp-screenshots")
    System.getenv("SCREENSHOT_SCENARIO")?.let { systemProperty("screenshot.scenario", it) }
}

tasks.register<JavaExec>("unitTestRun") {
    configureJUnit(
        "TEST_CLASSES",
        "app.shipinbofangqi.player.PureLogicTest," +
            "app.shipinbofangqi.player.MusicLogicTest," +
            "app.shipinbofangqi.player.DownloadLogicTest," +
            "app.shipinbofangqi.player.SniffScriptsTest," +
            "app.shipinbofangqi.player.SniffFilterTest," +
            "app.shipinbofangqi.player.VaultTest," +
            "app.shipinbofangqi.player.PlayerLogicTest," +
            "app.shipinbofangqi.player.BrowserLogicTest," +
            "app.shipinbofangqi.player.ToolsLogicTest," +
            "app.shipinbofangqi.player.ScriptOnlineTest," +
            "app.shipinbofangqi.player.CoverLoadTest," +
            "app.shipinbofangqi.player.BlurStrengthTest"
    )
}

tasks.register<JavaExec>("screenshotTest") {
    configureJUnit(
        "SHOT_CLASSES",
        "app.shipinbofangqi.player.ShotVideosLight,app.shipinbofangqi.player.ShotVideosDark,app.shipinbofangqi.player.ShotFoldersLight,app.shipinbofangqi.player.ShotRecentLight,app.shipinbofangqi.player.ShotFavoritesLight,app.shipinbofangqi.player.ShotMusicLight,app.shipinbofangqi.player.ShotMusicDark,app.shipinbofangqi.player.ShotDownloadLight,app.shipinbofangqi.player.ShotDownloadDark,app.shipinbofangqi.player.ShotBrowserLight,app.shipinbofangqi.player.ShotBrowserDark,app.shipinbofangqi.player.ShotSniffLight,app.shipinbofangqi.player.ShotSettingsLight,app.shipinbofangqi.player.ShotSettingsDark,app.shipinbofangqi.player.ShotSettingsVideo,app.shipinbofangqi.player.ShotSettingsMusic,app.shipinbofangqi.player.ShotSettingsDownload,app.shipinbofangqi.player.ShotSettingsBrowser,app.shipinbofangqi.player.ShotSettingsPrivacy,app.shipinbofangqi.player.ShotSettingsPrivacyDark,app.shipinbofangqi.player.ShotLockLight,app.shipinbofangqi.player.ShotLockDark,app.shipinbofangqi.player.ShotPlayerLight,app.shipinbofangqi.player.ShotPlayerDark,app.shipinbofangqi.player.ShotEmptyLight,app.shipinbofangqi.player.ShotEmptyDark,app.shipinbofangqi.player.ShotVaultLight,app.shipinbofangqi.player.ShotVaultDark,app.shipinbofangqi.player.ShotVaultLockedLight,app.shipinbofangqi.player.ShotVaultLockedDark,app.shipinbofangqi.player.ShotVaultSetupLight,app.shipinbofangqi.player.ShotVaultSetupDark,app.shipinbofangqi.player.ShotSniffDark,app.shipinbofangqi.player.ShotSettingsAppearanceLight,app.shipinbofangqi.player.ShotSettingsAppearanceDark,app.shipinbofangqi.player.ShotSettingsMusicDark,app.shipinbofangqi.player.ShotSettingsBrowserDark,app.shipinbofangqi.player.ShotSettingsVideoDark,app.shipinbofangqi.player.ShotSettingsDownloadDark,app.shipinbofangqi.player.ShotSettingsAboutLight,app.shipinbofangqi.player.ShotVideosCompactLight,app.shipinbofangqi.player.ShotVideosCompactDark,app.shipinbofangqi.player.ShotVideosLargeLight,app.shipinbofangqi.player.ShotVideosLargeDark,app.shipinbofangqi.player.ShotSettingsLargeLight,app.shipinbofangqi.player.ShotMusicLargeDark,app.shipinbofangqi.player.ShotDownloadCompactDark"
    )
}

tasks.register<JavaExec>("startupTestRun") {
    configureJUnit(
        "STARTUP_CLASSES",
        "app.shipinbofangqi.player.StartupTest,app.shipinbofangqi.player.StartupTestSdk33"
    )
}
