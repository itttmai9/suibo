package app.shipinbofangqi.player

import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 设置页：第一眼只有几行清爽选项。
 * 常用的露在外面（一行小按钮），自定义/高级的默认折叠，点开才露；
 * 说明文字能删全删，只留忘密码这类要紧的警告。
 */

private data class SettingsGroupDef(
    val key: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
)

private val GROUPS = listOf(
    SettingsGroupDef("appearance", "外观", "模式、颜色、大小", AppIcons.Palette),
    SettingsGroupDef("video", "视频", "倍速、手势、字幕", AppIcons.VideoLibrary),
    SettingsGroupDef("music", "音乐", "倍速、均衡器、歌词", AppIcons.MusicNote),
    SettingsGroupDef("download", "下载", "清晰度、保存位置", AppIcons.Download),
    SettingsGroupDef("browser", "浏览器与脚本", "搜索引擎、脚本", AppIcons.Globe),
    SettingsGroupDef("privacy", "隐私", "应用锁、封面", AppIcons.Shield),
    SettingsGroupDef("about", "关于", "版本、日志", AppIcons.Info),
)

@Composable
fun SettingsTab(
    activity: MainActivity,
    store: Store,
    group: String?,
    onOpenGroup: (String) -> Unit,
    onBack: () -> Unit,
    onPickFolder: () -> Unit,
    onLibraryChanged: () -> Unit,
    demo: Boolean = false,
    onExpectExternalUi: (Boolean) -> Unit = {},
) {
    if (group == null) {
        Column(Modifier.fillMaxSize()) {
            PageHeader("设置")
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GROUPS.forEachIndexed { index, def ->
                    EnterFade(index) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenGroup(def.key) },
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            ),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    modifier = Modifier.size(38.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            def.icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        def.title,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        def.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(
                                    AppIcons.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        return
    }

    val def = GROUPS.firstOrNull { it.key == group } ?: return
    // key(group)：换子页时内容重新淡入，不串上一页的状态
    key(group) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 14.dp, top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(AppIcons.ArrowBack, contentDescription = "返回")
                }
                Text(def.title, style = MaterialTheme.typography.headlineMedium)
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (group) {
                    "appearance" -> AppearanceSettings(store)
                    "video" -> {
                        PlaybackSettings(store)
                        PlayerSettingsExtras(store)
                        SubtitleSettings(store)
                        FolderSettings(store, onPickFolder, onLibraryChanged)
                    }
                    "music" -> MusicSettingsGroup()
                    "download" -> DownloadSettingsGroup(onExpectExternalUi)
                    "browser" -> BrowserScriptsSettingsGroup(demo, onExpectExternalUi)
                    "privacy" -> PrivacySettings(activity, store)
                    "about" -> AboutSettings()
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

/**
 * 内容出现：淡入 + 轻微上移，卡片按序号错峰（克制，200ms）。
 * 首帧就是 35% 不透明，截图不会拍到空白；系统动画关掉时直接显示。
 */
@Composable
private fun EnterFade(index: Int = 0, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val animScale = remember {
        runCatching {
            SystemSettings.Global.getFloat(
                context.contentResolver,
                SystemSettings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
    }
    var entered by remember { mutableStateOf(animScale == 0f) }
    LaunchedEffect(Unit) { entered = true }
    val spec = tween<Float>(
        durationMillis = if (animScale == 0f) 0 else 200,
        delayMillis = if (animScale == 0f) 0 else (index * 35).coerceAtMost(140),
    )
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0.35f,
        animationSpec = spec,
        label = "enterAlpha",
    )
    val offsetY by animateDpAsState(
        targetValue = if (entered) 0.dp else 6.dp,
        animationSpec = tween(
            durationMillis = if (animScale == 0f) 0 else 200,
            delayMillis = if (animScale == 0f) 0 else (index * 35).coerceAtMost(140),
        ),
        label = "enterOffset",
    )
    Box(
        Modifier.graphicsLayer {
            this.alpha = alpha
            translationY = offsetY.toPx()
        }
    ) { content() }
}

@Composable
private fun SettingCard(index: Int = 0, content: @Composable () -> Unit) {
    EnterFade(index) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) { content() }
        }
    }
}

/** 一节的小标题，右边可带当前值。 */
@Composable
private fun SectionLabel(title: String, value: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        if (value.isNotEmpty()) {
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        // 开关视觉收小一号，整行都能点，不怕点不准
        Box(Modifier.size(46.dp, 28.dp), contentAlignment = Alignment.Center) {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.scale(0.88f),
            )
        }
    }
}

/** 一行紧凑小按钮，装不下才换行，全部看得见（不横滑藏选项）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEachIndexed { idx, label ->
            AppChip(
                selected = idx == selectedIndex,
                onClick = { onSelect(idx) },
                label = label,
            )
        }
    }
}

/** 折叠区：默认藏起来，点开才展开。 */
@Composable
private fun Folded(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(200)) + fadeIn(tween(200)),
        exit = shrinkVertically(tween(180)) + fadeOut(tween(150)),
    ) { content() }
}

@Composable
private fun AppearanceSettings(store: Store) {
    val settings = store.settings
    SettingCard(0) {
        SectionLabel("深浅模式")
        Spacer(Modifier.height(8.dp))
        ChipRow(
            options = listOf("跟随系统", "浅色", "深色"),
            selectedIndex = settings.themeMode.ordinal,
            onSelect = { idx ->
                store.updateSettings { it.copy(themeMode = ThemeMode.entries[idx]) }
            },
        )
        Spacer(Modifier.height(14.dp))
        SectionLabel("主色")
        Spacer(Modifier.height(8.dp))
        val choices = listOf(
            Triple(ColorChoice.BLUE, "蓝", Color(0xFF1B6EF3)),
            Triple(ColorChoice.GREEN, "绿", Color(0xFF1E8A4C)),
            Triple(ColorChoice.ORANGE, "橙", Color(0xFFE56A00)),
            Triple(ColorChoice.PINK, "粉", Color(0xFFD6336C)),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { (choice, name, color) ->
                ColorDot(
                    name = name,
                    color = color,
                    selected = settings.colorChoice == choice,
                    onClick = {
                        store.updateSettings { it.copy(colorChoice = choice) }
                    },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        val wallpaperSelected = settings.colorChoice == ColorChoice.WALLPAPER
        val wallpaperBg by animateColorAsState(
            if (wallpaperSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            },
            tween(180),
            label = "wallpaperBg",
        )
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(wallpaperBg)
                .clickable {
                    store.updateSettings { it.copy(colorChoice = ColorChoice.WALLPAPER) }
                }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                RadioButton(
                    selected = wallpaperSelected,
                    onClick = {
                        store.updateSettings { it.copy(colorChoice = ColorChoice.WALLPAPER) }
                    },
                    modifier = Modifier.scale(0.85f),
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                "跟随壁纸",
                style = MaterialTheme.typography.bodyMedium,
                color = if (wallpaperSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.weight(1f),
            )
            Text(
                "从壁纸取色",
                style = MaterialTheme.typography.bodySmall,
                color = if (wallpaperSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
    SettingCard(1) {
        var showSlider by remember { mutableStateOf(false) }
        SectionLabel("界面大小", "${(settings.uiScale * 100).roundToInt()}%")
        Spacer(Modifier.height(8.dp))
        val presets = listOf(0.85f to "紧凑", 1.0f to "标准", 1.15f to "大")
        val presetIdx = presets.indexOfFirst { abs(it.first - settings.uiScale) < 0.01f }
        ChipRow(
            options = presets.map { it.second } + listOf(
                if (presetIdx >= 0) "自定义" else "自定义 ${(settings.uiScale * 100).roundToInt()}%"
            ),
            selectedIndex = if (showSlider) presets.size else presetIdx,
            onSelect = { idx ->
                if (idx < presets.size) {
                    showSlider = false
                    store.updateSettings { it.copy(uiScale = presets[idx].first) }
                } else {
                    showSlider = !showSlider
                }
            },
        )
        Folded(showSlider) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Slider(
                        value = settings.uiScale,
                        onValueChange = { v ->
                            // 不用 steps（会画一排点），自己取整到 1%
                            val rounded = (v * 100).roundToInt() / 100f
                            store.updateSettings {
                                it.copy(uiScale = rounded.coerceIn(0.8f, 1.3f))
                            }
                        },
                        valueRange = 0.8f..1.3f,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "${(settings.uiScale * 100).roundToInt()}%",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text("预览文字", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ColorDot(
    name: String,
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val ring by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
        tween(180),
        label = "colorRing",
    )
    Column(
        Modifier
            .width(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(color)
                .border(2.5.dp, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    AppIcons.Check,
                    contentDescription = "已选",
                    tint = Color.White,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            name,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun PlaybackSettings(store: Store) {
    val settings = store.settings
    var showCustomSpeed by remember { mutableStateOf(false) }
    var showCustomStep by remember { mutableStateOf(false) }
    var showCustomLongPress by remember { mutableStateOf(false) }
    var showMoreGestures by remember { mutableStateOf(false) }

    SettingCard(0) {
        SectionLabel("默认倍速")
        Spacer(Modifier.height(8.dp))
        // 只露最常用的几个，其余走「自定义」
        val presets = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val presetIdx = presets.indexOfFirst { abs(it - settings.defaultSpeed) < 0.01f }
        ChipRow(
            options = presets.map { formatSpeed(it) } + listOf(
                if (presetIdx >= 0) "自定义" else "自定义 ${formatSpeed(settings.defaultSpeed)}"
            ),
            selectedIndex = if (presetIdx >= 0) presetIdx else presets.size,
            onSelect = { idx ->
                if (idx < presets.size) {
                    store.updateSettings { it.copy(defaultSpeed = presets[idx]) }
                } else {
                    showCustomSpeed = true
                }
            },
        )
        if (showCustomSpeed) {
            CustomNumberDialog(
                title = "自定义倍速",
                initial = settings.defaultSpeed,
                min = 0.5f,
                max = 3.0f,
                unit = "x",
                onConfirm = { v ->
                    store.updateSettings { it.copy(defaultSpeed = clampSpeed(v)) }
                    showCustomSpeed = false
                },
                onDismiss = { showCustomSpeed = false },
            )
        }
    }

    SettingCard(1) {
        SectionLabel("播放方向")
        Spacer(Modifier.height(8.dp))
        ChipRow(
            options = listOf("自动", "竖屏", "横屏"),
            selectedIndex = settings.orientationMode.ordinal,
            onSelect = { idx ->
                store.updateSettings {
                    it.copy(orientationMode = OrientationMode.entries[idx])
                }
            },
        )
        Spacer(Modifier.height(8.dp))
        SwitchRow(
            title = "打开视频时默认静音",
            checked = settings.defaultMute,
            onCheckedChange = { on ->
                store.updateSettings { it.copy(defaultMute = on) }
            },
        )
        SwitchRow(
            title = "自动播下一个",
            checked = settings.autoNext,
            onCheckedChange = { on ->
                store.updateSettings { it.copy(autoNext = on) }
            },
        )
        SwitchRow(
            title = "记住播放进度",
            checked = settings.rememberProgress,
            onCheckedChange = { on ->
                store.updateSettings { it.copy(rememberProgress = on) }
            },
        )
        SwitchRow(
            title = "手势操作",
            subtitle = "滑动调亮度、音量、进度",
            checked = settings.gesturesEnabled,
            onCheckedChange = { on ->
                store.updateSettings { it.copy(gesturesEnabled = on) }
            },
        )
    }

    SettingCard(2) {
        SectionLabel("双击快进 / 快退")
        Spacer(Modifier.height(8.dp))
        val options = listOf(5, 10, 15, 30)
        val stepPresetIdx = options.indexOf(settings.doubleTapStepSec)
        ChipRow(
            options = options.map { "$it 秒" } + listOf(
                if (stepPresetIdx >= 0) "自定义" else "自定义 ${settings.doubleTapStepSec} 秒"
            ),
            selectedIndex = if (stepPresetIdx >= 0) stepPresetIdx else options.size,
            onSelect = { idx ->
                if (idx < options.size) {
                    store.updateSettings { it.copy(doubleTapStepSec = options[idx]) }
                } else {
                    showCustomStep = true
                }
            },
        )
        if (showCustomStep) {
            CustomNumberDialog(
                title = "自定义快进秒数",
                initial = settings.doubleTapStepSec.toFloat(),
                min = 1f,
                max = 120f,
                unit = "秒",
                decimal = false,
                onConfirm = { v ->
                    store.updateSettings {
                        it.copy(doubleTapStepSec = v.toInt().coerceIn(1, 120))
                    }
                    showCustomStep = false
                },
                onDismiss = { showCustomStep = false },
            )
        }

        Spacer(Modifier.height(6.dp))
        // 灵敏度、长按倍速默认折叠，当前值露在这一行上
        val chevronTurn by animateFloatAsState(
            if (showMoreGestures) 90f else 0f,
            tween(180),
            label = "gestureChevron",
        )
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { showMoreGestures = !showMoreGestures }
                .padding(horizontal = 2.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "更多手势",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                "灵敏度 ${(settings.gestureSensitivity * 100).roundToInt()}%" +
                    " · 长按 ${formatSpeed(settings.longPressSpeed)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                AppIcons.ChevronRight,
                contentDescription = if (showMoreGestures) "收起" else "展开",
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = chevronTurn },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Folded(showMoreGestures) {
            Column {
                Spacer(Modifier.height(6.dp))
                SectionLabel(
                    "手势灵敏度",
                    "${(settings.gestureSensitivity * 100).roundToInt()}%",
                )
                Spacer(Modifier.height(8.dp))
                val sensPresets = listOf(0.7f to "慢", 1.0f to "标准", 1.4f to "快")
                ChipRow(
                    options = sensPresets.map { it.second },
                    selectedIndex = sensPresets.indexOfFirst {
                        abs(it.first - settings.gestureSensitivity) < 0.01f
                    },
                    onSelect = { idx ->
                        store.updateSettings {
                            it.copy(gestureSensitivity = sensPresets[idx].first)
                        }
                    },
                )
                Slider(
                    value = settings.gestureSensitivity,
                    onValueChange = { v ->
                        // 不用 steps（会画一排点），自己取整到 5%
                        val rounded = (v * 20).roundToInt() / 20f
                        store.updateSettings {
                            it.copy(gestureSensitivity = rounded.coerceIn(0.5f, 2.0f))
                        }
                    },
                    valueRange = 0.5f..2.0f,
                )
                SectionLabel("长按倍速")
                Spacer(Modifier.height(8.dp))
                val longPresets = listOf(1.5f, 2.0f, 2.5f, 3.0f)
                val longPresetIdx = longPresets.indexOfFirst {
                    abs(it - settings.longPressSpeed) < 0.01f
                }
                ChipRow(
                    options = longPresets.map { formatSpeed(it) } + listOf(
                        if (longPresetIdx >= 0) {
                            "自定义"
                        } else {
                            "自定义 ${formatSpeed(settings.longPressSpeed)}"
                        }
                    ),
                    selectedIndex = if (longPresetIdx >= 0) {
                        longPresetIdx
                    } else {
                        longPresets.size
                    },
                    onSelect = { idx ->
                        if (idx < longPresets.size) {
                            store.updateSettings {
                                it.copy(longPressSpeed = longPresets[idx])
                            }
                        } else {
                            showCustomLongPress = true
                        }
                    },
                )
                if (showCustomLongPress) {
                    CustomNumberDialog(
                        title = "自定义长按倍速",
                        initial = settings.longPressSpeed,
                        min = 0.5f,
                        max = 3.0f,
                        unit = "x",
                        onConfirm = { v ->
                            store.updateSettings {
                                it.copy(longPressSpeed = clampSpeed(v))
                            }
                            showCustomLongPress = false
                        },
                        onDismiss = { showCustomLongPress = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun SubtitleSettings(store: Store) {
    val settings = store.settings
    SettingCard(3) {
        SwitchRow(
            title = "显示字幕",
            checked = settings.subtitleEnabled,
            onCheckedChange = { on ->
                store.updateSettings { it.copy(subtitleEnabled = on) }
            },
        )
        Folded(settings.subtitleEnabled) {
            Column {
                Spacer(Modifier.height(6.dp))
                SectionLabel("字幕字号", "${settings.subtitleFontSp}")
                Slider(
                    value = settings.subtitleFontSp.toFloat(),
                    onValueChange = { v ->
                        // 不用 steps（会画一排点），取整即可
                        store.updateSettings {
                            it.copy(subtitleFontSp = v.roundToInt().coerceIn(12, 30))
                        }
                    },
                    valueRange = 12f..30f,
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black,
                    contentColor = Color.White,
                ) {
                    Text(
                        "字幕预览就是这个大小",
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        fontSize = settings.subtitleFontSp.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderSettings(
    store: Store,
    onPickFolder: () -> Unit,
    onLibraryChanged: () -> Unit,
) {
    val settings = store.settings
    SettingCard(4) {
        SectionLabel(
            "指定文件夹",
            if (settings.specifiedFolderName.isEmpty()) "全部视频" else settings.specifiedFolderName,
        )
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onPickFolder) {
                Text(
                    if (settings.specifiedFolderName.isEmpty()) "选择文件夹" else "换一个文件夹"
                )
            }
            if (settings.specifiedFolderName.isNotEmpty()) {
                TextButton(onClick = {
                    store.updateSettings {
                        it.copy(specifiedFolderUri = "", specifiedFolderName = "")
                    }
                    onLibraryChanged()
                }) { Text("显示全部视频") }
            }
        }
    }
}

@Composable
private fun PrivacySettings(activity: MainActivity, store: Store) {
    val context = LocalContext.current
    val settings = store.settings
    var showNoLockDialog by remember { mutableStateOf(false) }

    SettingCard(0) {
        SwitchRow(
            title = "应用锁",
            subtitle = "进视频页前验证指纹 / 面容",
            checked = settings.appLockEnabled,
            onCheckedChange = { on ->
                if (on) {
                    if (!activity.canUseAppLock()) {
                        // 没设锁屏密码：说清楚，不假装已生效
                        showNoLockDialog = true
                    } else {
                        // 先验证一次，成功了才真正打开
                        activity.authenticate {
                            store.updateSettings { it.copy(appLockEnabled = true) }
                            Toast.makeText(context, "应用锁已打开", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    activity.authenticate {
                        store.updateSettings { it.copy(appLockEnabled = false) }
                        Toast.makeText(context, "应用锁已关闭", Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
        SwitchRow(
            title = "最近任务里不显示画面",
            checked = settings.hideRecents,
            onCheckedChange = { on ->
                store.updateSettings { it.copy(hideRecents = on) }
                activity.applyRecentsPrivacy()
            },
        )
    }
    SettingCard(1) {
        SectionLabel("封面显示")
        Spacer(Modifier.height(8.dp))
        ChipRow(
            options = listOf("正常", "模糊", "不显示"),
            selectedIndex = settings.coverMode.ordinal,
            onSelect = { idx ->
                store.updateSettings { it.copy(coverMode = CoverMode.entries[idx]) }
            },
        )
        Spacer(Modifier.height(12.dp))
        SectionLabel("隐私空间")
        Spacer(Modifier.height(4.dp))
        Text(
            "在视频页里，文件加密隐藏。忘记密码找不回来，请记好。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (showNoLockDialog) {
        AlertDialog(
            onDismissRequest = { showNoLockDialog = false },
            title = { Text("还不能打开应用锁") },
            text = {
                Text(
                    "你的手机还没设置锁屏密码（或指纹/面容）。" +
                        "先到系统设置里设好锁屏密码，再回来打开应用锁。"
                )
            },
            confirmButton = {
                TextButton(onClick = { showNoLockDialog = false }) { Text("知道了") }
            },
        )
    }
}

@Composable
private fun AboutSettings() {
    val context = LocalContext.current
    var crashLog by remember { mutableStateOf<String?>(null) }
    var showCrashLog by remember { mutableStateOf(false) }
    val versionName = remember(context) {
        runCatching {
            context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "1.3.0"
    }
    SettingCard(0) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                modifier = Modifier.size(42.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primary,
                contentColor = Color.White,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(AppIcons.Play, contentDescription = null, Modifier.size(23.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("随播", style = MaterialTheme.typography.titleMedium)
                Text(
                    "版本 $versionName",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "本地播放，没有账号和广告。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                crashLog = CrashLog.read(context)
                showCrashLog = true
            }) { Text("崩溃与起播日志") }
            Text(
                "出问题时复制发给开发者",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (showCrashLog) {
        val log = crashLog
        AlertDialog(
            onDismissRequest = { showCrashLog = false },
            title = { Text("崩溃与起播日志") },
            text = {
                Text(
                    log ?: "还没有记录。",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .height(320.dp)
                        .verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                if (log != null) {
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(
                            android.content.ClipboardManager::class.java
                        )
                        clipboard?.setPrimaryClip(
                            android.content.ClipData.newPlainText("随播日志", log)
                        )
                        Toast.makeText(context, "已复制日志", Toast.LENGTH_SHORT).show()
                    }) { Text("复制") }
                }
            },
            dismissButton = {
                Row {
                    if (log != null) {
                        TextButton(onClick = {
                            CrashLog.clear(context)
                            crashLog = null
                        }) { Text("清除") }
                    }
                    TextButton(onClick = { showCrashLog = false }) { Text("关闭") }
                }
            },
        )
    }
}
