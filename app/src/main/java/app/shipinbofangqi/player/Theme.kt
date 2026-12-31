package app.shipinbofangqi.player

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * MD3 Expressive 主题：Expressive 的形状和动效，颜色克制。
 * 默认蓝色主色，文字只用黑/白/灰，不出现紫色字。
 */
private data class Seed(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainerLight: Color,
    val onPrimaryContainerLight: Color,
    val primaryDark: Color,
    val primaryContainerDark: Color,
    val onPrimaryContainerDark: Color,
)

private val SEEDS = mapOf(
    ColorChoice.BLUE to Seed(
        primary = Color(0xFF1B6EF3), onPrimary = Color.White,
        primaryContainerLight = Color(0xFFD8E6FE), onPrimaryContainerLight = Color(0xFF0A2E66),
        primaryDark = Color(0xFF9DBEFF), primaryContainerDark = Color(0xFF174A9E),
        onPrimaryContainerDark = Color(0xFFD8E6FE),
    ),
    ColorChoice.GREEN to Seed(
        primary = Color(0xFF1E8A4C), onPrimary = Color.White,
        primaryContainerLight = Color(0xFFCDEED8), onPrimaryContainerLight = Color(0xFF06381C),
        primaryDark = Color(0xFF8FD8AC), primaryContainerDark = Color(0xFF145C32),
        onPrimaryContainerDark = Color(0xFFCDEED8),
    ),
    ColorChoice.ORANGE to Seed(
        primary = Color(0xFFE56A00), onPrimary = Color.White,
        primaryContainerLight = Color(0xFFFFE3CC), onPrimaryContainerLight = Color(0xFF5C2A00),
        primaryDark = Color(0xFFFFB27A), primaryContainerDark = Color(0xFF8A4200),
        onPrimaryContainerDark = Color(0xFFFFE3CC),
    ),
    ColorChoice.PINK to Seed(
        primary = Color(0xFFD6336C), onPrimary = Color.White,
        primaryContainerLight = Color(0xFFFFDCE8), onPrimaryContainerLight = Color(0xFF5C0F2B),
        primaryDark = Color(0xFFFFA8C5), primaryContainerDark = Color(0xFF8A1F47),
        onPrimaryContainerDark = Color(0xFFFFDCE8),
    ),
)

private fun schemeFor(choice: ColorChoice, dark: Boolean): ColorScheme {
    val seed = SEEDS[choice] ?: SEEDS.getValue(ColorChoice.BLUE)
    return if (!dark) {
        lightColorScheme(
            primary = seed.primary,
            onPrimary = seed.onPrimary,
            primaryContainer = seed.primaryContainerLight,
            onPrimaryContainer = seed.onPrimaryContainerLight,
            secondary = Color(0xFF5B6472),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFE4E8EF),
            onSecondaryContainer = Color(0xFF232830),
            background = Color(0xFFF7F8FA),
            onBackground = Color(0xFF14181F),
            surface = Color.White,
            onSurface = Color(0xFF14181F),
            surfaceVariant = Color(0xFFE9ECF1),
            onSurfaceVariant = Color(0xFF565F6E),
            outline = Color(0xFFB9C0CC),
            outlineVariant = Color(0xFFDCE1E9),
            error = Color(0xFFC62828),
            onError = Color.White,
        )
    } else {
        darkColorScheme(
            primary = seed.primaryDark,
            onPrimary = Color(0xFF0A1E3D),
            primaryContainer = seed.primaryContainerDark,
            onPrimaryContainer = seed.onPrimaryContainerDark,
            secondary = Color(0xFFB8C0CC),
            onSecondary = Color(0xFF232830),
            secondaryContainer = Color(0xFF333B47),
            onSecondaryContainer = Color(0xFFE4E8EF),
            background = Color(0xFF101317),
            onBackground = Color(0xFFF2F4F7),
            surface = Color(0xFF171B21),
            onSurface = Color(0xFFF2F4F7),
            surfaceVariant = Color(0xFF262C36),
            onSurfaceVariant = Color(0xFFB4BCC9),
            outline = Color(0xFF4A5364),
            outlineVariant = Color(0xFF333B47),
            error = Color(0xFFFF8A80),
            onError = Color(0xFF3D0A0A),
        )
    }
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

// 字号整体收一号：100% 界面大小下就清爽，不靠用户再去调小。
private val AppTypography = Typography(
    headlineLarge = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun VideoPlayerTheme(settings: Settings, content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val scheme = if (settings.colorChoice == ColorChoice.WALLPAPER &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ) {
        // 跟随壁纸是用户在设置里主动选的；默认蓝色
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        schemeFor(settings.colorChoice, dark)
    }
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = MotionScheme.expressive(),
        shapes = AppShapes,
        typography = AppTypography,
        content = content,
    )
}

/**
 * 全 App 统一的选中标签：紧凑一号（约 32dp 高），选中是主色容器
 * （浅蓝底 + 深蓝字），不用亮蓝实心。选中/取消时底色和字色平滑过渡，
 * 不放大、不跳动。调用方自己传了高度时以调用方的为准。
 */
@Composable
fun AppChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val isSelected = selected
    val bgTarget = when {
        !enabled -> scheme.surfaceVariant.copy(alpha = 0.5f)
        selected -> scheme.primaryContainer
        else -> scheme.surfaceVariant.copy(alpha = 0.55f)
    }
    val fgTarget = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.6f)
        selected -> scheme.onPrimaryContainer
        else -> scheme.onSurfaceVariant
    }
    val borderTarget = when {
        selected && enabled -> scheme.primary.copy(alpha = 0.35f)
        else -> scheme.outlineVariant
    }
    val bg by animateColorAsState(bgTarget, tween(180), label = "chipBg")
    val fg by animateColorAsState(fgTarget, tween(180), label = "chipFg")
    val border by animateColorAsState(borderTarget, tween(180), label = "chipBorder")
    Surface(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 32.dp)
            .semantics { this.selected = isSelected },
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = bg,
        contentColor = fg,
        border = BorderStroke(1.dp, border),
    ) {
        Box(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }
}

/**
 * 自定义数值输入：预设是快捷，用户也能自己填。
 * 输入校验：非数字/超范围时按钮不可点并提示，不崩。
 */
@Composable
fun CustomNumberDialog(
    title: String,
    initial: Float,
    min: Float,
    max: Float,
    unit: String,
    decimal: Boolean = true,
    onConfirm: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember {
        mutableStateOf(
            if (decimal) {
                if (initial == initial.toInt().toFloat()) {
                    initial.toInt().toString()
                } else {
                    initial.toString()
                }
            } else {
                initial.toInt().toString()
            }
        )
    }
    val value = text.trim().toFloatOrNull()
    val valid = value != null && value in min..max
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' } },
                    singleLine = true,
                    suffix = { Text(unit) },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (decimal) {
                            KeyboardType.Decimal
                        } else {
                            KeyboardType.Number
                        }
                    ),
                    isError = text.isNotEmpty() && !valid,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "可以填 ${trimNum(min)} 到 ${trimNum(max)}$unit",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (text.isNotEmpty() && !valid) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = { value?.let(onConfirm) },
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun trimNum(v: Float): String =
    if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()
