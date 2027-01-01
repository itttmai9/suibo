package app.shipinbofangqi.player

import android.content.Intent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * 截图检查：用假数据渲染真实界面存 PNG。
 * 场景由子类指定，多个子类在同一次 JVM 里跑完所有场景。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h914dp-xxhdpi")
abstract class ScreenshotBase(
    val scenario: String,
    val clickTabs: Boolean = false,
) {

    @get:Rule
    val composeRule = AndroidComposeTestRule(
        ActivityScenarioRule(
            Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
                .putExtra("screenshot", scenario)
        )
    ) { rule: ActivityScenarioRule<MainActivity> ->
        var activity: MainActivity? = null
        rule.scenario.onActivity { activity = it }
        activity!!
    }

    private fun save(name: String) {
        val dir = File(System.getProperty("screenshot.dir") ?: "/tmp/vp-screenshots")
        dir.mkdirs()
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(dir, "$name.png")).use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        println("SAVED $name.png ${bitmap.width}x${bitmap.height}")
    }

    @Test
    fun capture() {
        composeRule.waitForIdle()
        val expect = when {
            scenario.startsWith("videos") -> "全部"
            scenario.startsWith("folders") -> "文件夹"
            scenario.startsWith("recent") -> "最近"
            scenario.startsWith("favorites") -> "收藏"
            scenario.startsWith("music-sleep") -> "定时关闭"
            scenario.startsWith("music") -> "音乐"
            scenario.startsWith("download") -> "下载"
            scenario.startsWith("browser") -> "嗅探到"
            scenario.startsWith("sniff") -> "嗅探"
            scenario.startsWith("settings-browser-r18") -> "R18 站点"
            scenario.startsWith("settings") -> "设置"
            scenario.startsWith("lock") -> "视频已锁定"
            scenario.startsWith("player-more") -> "更多"
            scenario.startsWith("player-speed") -> "播放速度"
            scenario.startsWith("player") -> "已静音"
            scenario.startsWith("vault-locked") -> "隐私空间"
            scenario.startsWith("vault-setup") -> "设置密码"
            scenario.startsWith("vault") -> "隐私空间"
            scenario.startsWith("empty") -> "还没有视频"
            else -> "视频"
        }
        val found = runCatching {
            composeRule.onAllNodesWithText(expect, substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }.getOrDefault(false)
        println("CHECK $scenario contains '$expect': $found")
        save(scenario)
        assertTrue("场景 $scenario 没找到文字 $expect", found)
    }

    @Test
    fun tabsClickable() {
        if (!clickTabs) return
        composeRule.waitForIdle()
        for (label in listOf("音乐", "下载", "设置", "视频")) {
            composeRule.onAllNodesWithText(label)[0].performClick()
            composeRule.waitForIdle()
            println("CLICKED tab $label ok")
        }
        save("tabs-clicked")
    }
}

class ShotVideosLight : ScreenshotBase("videos-light", clickTabs = true)
class ShotVideosDark : ScreenshotBase("videos-dark")
class ShotFoldersLight : ScreenshotBase("folders-light")
class ShotRecentLight : ScreenshotBase("recent-light")
class ShotFavoritesLight : ScreenshotBase("favorites-light")
class ShotMusicLight : ScreenshotBase("music-light")
class ShotMusicDark : ScreenshotBase("music-dark")
class ShotMusicSleepLight : ScreenshotBase("music-sleep-light")
class ShotMusicSleepDark : ScreenshotBase("music-sleep-dark")
class ShotDownloadLight : ScreenshotBase("download-light")
class ShotDownloadDark : ScreenshotBase("download-dark")
class ShotBrowserLight : ScreenshotBase("browser-light")
class ShotBrowserDark : ScreenshotBase("browser-dark")
class ShotSniffLight : ScreenshotBase("sniff-light")
class ShotSettingsLight : ScreenshotBase("settings-light")
class ShotSettingsDark : ScreenshotBase("settings-dark")
class ShotSettingsVideo : ScreenshotBase("settings-video-light")
class ShotSettingsMusic : ScreenshotBase("settings-music-light")
class ShotSettingsDownload : ScreenshotBase("settings-download-light")
class ShotSettingsBrowser : ScreenshotBase("settings-browser-light")
class ShotSettingsPrivacy : ScreenshotBase("settings-privacy-light")
class ShotSettingsPrivacyDark : ScreenshotBase("settings-privacy-dark")
class ShotLockLight : ScreenshotBase("lock-light")
class ShotLockDark : ScreenshotBase("lock-dark")
class ShotPlayerLight : ScreenshotBase("player-light")
class ShotPlayerDark : ScreenshotBase("player-dark")
class ShotPlayerMoreLight : ScreenshotBase("player-more-light")
class ShotPlayerMoreDark : ScreenshotBase("player-more-dark")
class ShotEmptyLight : ScreenshotBase("empty-light")
class ShotEmptyDark : ScreenshotBase("empty-dark")

class ShotVaultLight : ScreenshotBase("vault-light")
class ShotVaultDark : ScreenshotBase("vault-dark")
class ShotVaultLockedLight : ScreenshotBase("vault-locked-light")
class ShotVaultLockedDark : ScreenshotBase("vault-locked-dark")
class ShotVaultSetupLight : ScreenshotBase("vault-setup-light")
class ShotVaultSetupDark : ScreenshotBase("vault-setup-dark")
class ShotBrowserHomeDark : ScreenshotBase("browser-dark")
class ShotSniffDark : ScreenshotBase("sniff-dark")
class ShotSettingsAppearanceLight : ScreenshotBase("settings-appearance-light")
class ShotSettingsAppearanceDark : ScreenshotBase("settings-appearance-dark")
class ShotSettingsMusicDark : ScreenshotBase("settings-music-dark")
class ShotSettingsBrowserDark : ScreenshotBase("settings-browser-dark")
class ShotSettingsVideoDark : ScreenshotBase("settings-video-dark")
class ShotSettingsDownloadDark : ScreenshotBase("settings-download-dark")
class ShotSettingsAboutLight : ScreenshotBase("settings-about-light")
class ShotVideosCompactLight : ScreenshotBase("videos-compact-light")
class ShotVideosCompactDark : ScreenshotBase("videos-compact-dark")
class ShotVideosLargeLight : ScreenshotBase("videos-large-light")
class ShotVideosLargeDark : ScreenshotBase("videos-large-dark")
class ShotSettingsLargeLight : ScreenshotBase("settings-large-light")
class ShotMusicLargeDark : ScreenshotBase("music-large-dark")
class ShotDownloadCompactDark : ScreenshotBase("download-compact-dark")

class ShotPlayerSpeedDark : ScreenshotBase("player-speed-dark")

@Config(sdk = [33], qualifiers = "w914dp-h411dp-xxhdpi")
class ShotPlayerLandscapeDark : ScreenshotBase("player-dark")

@Config(sdk = [33], qualifiers = "w914dp-h411dp-xxhdpi")
class ShotPlayerMoreLandscapeDark : ScreenshotBase("player-more-dark")

@Config(sdk = [33], qualifiers = "w914dp-h411dp-xxhdpi")
class ShotPlayerSpeedLandscapeDark : ScreenshotBase("player-speed-dark")

class ShotBrowserR18Light : ScreenshotBase("browser-r18-light")
class ShotBrowserR18Dark : ScreenshotBase("browser-r18-dark")
class ShotBrowserHomeOffDark : ScreenshotBase("browser-home-dark")
class ShotSettingsBrowserR18Light : ScreenshotBase("settings-browser-r18-light")
class ShotSettingsBrowserR18Dark : ScreenshotBase("settings-browser-r18-dark")
