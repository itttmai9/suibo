package app.shipinbofangqi.player

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * 真实冷启动回归测试：不带演示数据、无权限、全新状态启动 MainActivity。
 *
 * v1.0 真机一打开就闪退就是这里漏的：截图测试都带 demo 标记，
 * 跳过了启动时请求通知权限那条路；而旧版 fragment（biometric 拖入的
 * 1.2.5）会校验 requestCode 只能用低 16 位，新版 ActivityResultRegistry
 * 生成的请求码都 >= 65536，一请求权限就抛异常。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class StartupTest {

    @get:Rule
    val composeRule = AndroidComposeTestRule(
        ActivityScenarioRule(
            Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        )
    ) { rule: ActivityScenarioRule<MainActivity> ->
        var activity: MainActivity? = null
        rule.scenario.onActivity { activity = it }
        activity!!
    }

    @Test
    fun coldStartWithoutPermissions() {
        composeRule.waitForIdle()
        // 让启动后延时请求通知权限的逻辑跑完（旧版 fragment 在这里闪退）
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        composeRule.waitForIdle()
        // 无视频权限时应停在权限说明页，底部四标签都在
        composeRule.onNodeWithText("允许读取视频").assertIsDisplayed()
        for (label in listOf("音乐", "下载", "设置", "视频")) {
            composeRule.onAllNodesWithText(label)[0].performClick()
            composeRule.waitForIdle()
        }
    }

    @Test
    fun activityResultRequestCodeValidation() {
        // ActivityResultRegistry 生成的请求码 >= 65536，校验不能抛异常
        composeRule.activity.validateRequestPermissionsRequestCode(70_000)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h914dp-xxhdpi")
class StartupTestSdk33 {

    @get:Rule
    val composeRule = AndroidComposeTestRule(
        ActivityScenarioRule(
            Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        )
    ) { rule: ActivityScenarioRule<MainActivity> ->
        var activity: MainActivity? = null
        rule.scenario.onActivity { activity = it }
        activity!!
    }

    @Test
    fun coldStartWithoutPermissions() {
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("允许读取视频").assertIsDisplayed()
    }
}
