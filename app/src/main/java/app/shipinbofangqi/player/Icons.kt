package app.shipinbofangqi.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** 统一的圆角线条图标（24 网格，2 宽描边），不用 emoji。 */
object AppIcons {

    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathFillType = PathFillType.NonZero,
            ) { block() }
        }.build()

    private fun filled(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) { block() }
        }.build()

    val Play = filled("play") {
        moveTo(8f, 5.5f); lineTo(19f, 12f); lineTo(8f, 18.5f); close()
    }
    val Pause = filled("pause") {
        moveTo(7f, 5f); horizontalLineTo(10.5f); verticalLineTo(19f); horizontalLineTo(7f); close()
        moveTo(13.5f, 5f); horizontalLineTo(17f); verticalLineTo(19f); horizontalLineTo(13.5f); close()
    }
    val Next = filled("next") {
        moveTo(6f, 5.5f); lineTo(15f, 12f); lineTo(6f, 18.5f); close()
        moveTo(16.5f, 5f); horizontalLineTo(19f); verticalLineTo(19f); horizontalLineTo(16.5f); close()
    }
    val Previous = filled("previous") {
        moveTo(18f, 5.5f); lineTo(9f, 12f); lineTo(18f, 18.5f); close()
        moveTo(5f, 5f); horizontalLineTo(7.5f); verticalLineTo(19f); horizontalLineTo(5f); close()
    }
    val VideoLibrary = icon("videoLibrary") {
        moveTo(3f, 6f); horizontalLineTo(15f)
        arcTo(3f, 3f, 0f, false, true, 18f, 9f)
        verticalLineTo(15f)
        arcTo(3f, 3f, 0f, false, true, 15f, 18f)
        horizontalLineTo(6f)
        arcTo(3f, 3f, 0f, false, true, 3f, 15f)
        verticalLineTo(9f)
        arcTo(3f, 3f, 0f, false, true, 6f, 6f)
        close()
        moveTo(10f, 9.5f); lineTo(14.5f, 12f); lineTo(10f, 14.5f); close()
        moveTo(18f, 9f); verticalLineTo(15f)
    }
    val Folder = icon("folder") {
        moveTo(3f, 7f)
        arcTo(2f, 2f, 0f, false, true, 5f, 5f)
        horizontalLineTo(9f); lineTo(11f, 7.5f); horizontalLineTo(19f)
        arcTo(2f, 2f, 0f, false, true, 21f, 9.5f)
        verticalLineTo(17f)
        arcTo(2f, 2f, 0f, false, true, 19f, 19f)
        horizontalLineTo(5f)
        arcTo(2f, 2f, 0f, false, true, 3f, 17f)
        close()
    }
    val History = icon("history") {
        moveTo(4.5f, 12f)
        arcTo(7.5f, 7.5f, 0f, true, true, 12f, 19.5f)
        arcTo(7.5f, 7.5f, 0f, true, true, 19.5f, 12f)
        arcTo(7.5f, 7.5f, 0f, false, true, 17.6f, 7.2f)
        moveTo(17.8f, 3.8f); verticalLineTo(7.4f); horizontalLineTo(14.2f)
        moveTo(12f, 8f); verticalLineTo(12.5f); lineTo(15f, 14.5f)
    }
    val Heart = icon("heart") {
        moveTo(12f, 20f)
        curveTo(6f, 16f, 3.5f, 12.8f, 3.5f, 9.3f)
        curveTo(3.5f, 6.4f, 5.7f, 4.5f, 8.2f, 4.5f)
        curveTo(9.9f, 4.5f, 11.2f, 5.4f, 12f, 6.6f)
        curveTo(12.8f, 5.4f, 14.1f, 4.5f, 15.8f, 4.5f)
        curveTo(18.3f, 4.5f, 20.5f, 6.4f, 20.5f, 9.3f)
        curveTo(20.5f, 12.8f, 18f, 16f, 12f, 20f)
        close()
    }
    val HeartFilled = filled("heartFilled") {
        moveTo(12f, 20.2f)
        curveTo(5.8f, 16.1f, 3.2f, 12.8f, 3.2f, 9.2f)
        curveTo(3.2f, 6.2f, 5.5f, 4.2f, 8.1f, 4.2f)
        curveTo(9.8f, 4.2f, 11.2f, 5.1f, 12f, 6.4f)
        curveTo(12.8f, 5.1f, 14.2f, 4.2f, 15.9f, 4.2f)
        curveTo(18.5f, 4.2f, 20.8f, 6.2f, 20.8f, 9.2f)
        curveTo(20.8f, 12.8f, 18.2f, 16.1f, 12f, 20.2f)
        close()
    }
    // 齿轮：一眼能懂是设置（之前是滑杆，用户看不懂）
    val Settings = icon("settings") {
        moveTo(12f, 8.8f)
        arcTo(3.2f, 3.2f, 0f, true, true, 12f, 15.2f)
        arcTo(3.2f, 3.2f, 0f, true, true, 12f, 8.8f)
        moveTo(12f, 6.2f)
        arcTo(5.8f, 5.8f, 0f, true, true, 12f, 17.8f)
        arcTo(5.8f, 5.8f, 0f, true, true, 12f, 6.2f)
        moveTo(17.8f, 12f); lineTo(20.3f, 12f)
        moveTo(16.1f, 16.1f); lineTo(17.9f, 17.9f)
        moveTo(12f, 17.8f); lineTo(12f, 20.3f)
        moveTo(7.9f, 16.1f); lineTo(6.1f, 17.9f)
        moveTo(6.2f, 12f); lineTo(3.7f, 12f)
        moveTo(7.9f, 7.9f); lineTo(6.1f, 6.1f)
        moveTo(12f, 6.2f); lineTo(12f, 3.7f)
        moveTo(16.1f, 7.9f); lineTo(17.9f, 6.1f)
    }
    val Search = icon("search") {
        moveTo(11f, 4.5f)
        arcTo(6.5f, 6.5f, 0f, true, true, 11f, 17.5f)
        arcTo(6.5f, 6.5f, 0f, true, true, 11f, 4.5f)
        moveTo(15.8f, 15.8f); lineTo(20.5f, 20.5f)
    }
    // 上下双箭头：排序
    val Sort = icon("sort") {
        moveTo(8f, 19f); verticalLineTo(6f)
        moveTo(4.8f, 9.2f); lineTo(8f, 5.8f); lineTo(11.2f, 9.2f)
        moveTo(16f, 5f); verticalLineTo(18f)
        moveTo(12.8f, 14.8f); lineTo(16f, 18.2f); lineTo(19.2f, 14.8f)
    }
    // 打开的文件夹：打开文件（之前像分享按钮）
    val OpenFile = icon("openFile") {
        moveTo(3f, 7f); horizontalLineTo(9f); lineTo(11f, 9.5f)
        horizontalLineTo(21f); verticalLineTo(18.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 19.5f, 20f)
        horizontalLineTo(4.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 3f, 18.5f)
        close()
        moveTo(3f, 11f); horizontalLineTo(21f)
    }
    val ArrowBack = icon("arrowBack") {
        moveTo(20f, 12f); horizontalLineTo(5f)
        moveTo(11f, 5.5f); lineTo(4.5f, 12f); lineTo(11f, 18.5f)
    }
    val ChevronRight = icon("chevronRight") {
        moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f)
    }
    val Check = icon("check") {
        moveTo(4.5f, 12.5f); lineTo(9.5f, 17.5f); lineTo(19.5f, 6.5f)
    }
    val Close = icon("close") {
        moveTo(6f, 6f); lineTo(18f, 18f)
        moveTo(18f, 6f); lineTo(6f, 18f)
    }
    val Lock = icon("lock") {
        moveTo(6f, 11f); horizontalLineTo(18f)
        arcTo(1.5f, 1.5f, 0f, false, true, 19.5f, 12.5f)
        verticalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, true, 18f, 20.5f)
        horizontalLineTo(6f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4.5f, 19f)
        verticalLineTo(12.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 6f, 11f)
        close()
        moveTo(8f, 11f); verticalLineTo(8f)
        arcTo(4f, 4f, 0f, false, true, 16f, 8f)
        verticalLineTo(11f)
    }
    val Unlock = icon("unlock") {
        moveTo(6f, 11f); horizontalLineTo(18f)
        arcTo(1.5f, 1.5f, 0f, false, true, 19.5f, 12.5f)
        verticalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, true, 18f, 20.5f)
        horizontalLineTo(6f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4.5f, 19f)
        verticalLineTo(12.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 6f, 11f)
        close()
        moveTo(8f, 11f); verticalLineTo(8f)
        arcTo(4f, 4f, 0f, false, true, 16f, 8f)
    }
    val Volume = icon("volume") {
        moveTo(4f, 9.5f); horizontalLineTo(7.5f); lineTo(12.5f, 5f)
        verticalLineTo(19f); lineTo(7.5f, 14.5f); horizontalLineTo(4f); close()
        moveTo(15.5f, 9.5f)
        arcTo(3.6f, 3.6f, 0f, false, true, 15.5f, 14.5f)
        moveTo(18f, 7f)
        arcTo(7.2f, 7.2f, 0f, false, true, 18f, 17f)
    }
    val VolumeMute = icon("volumeMute") {
        moveTo(4f, 9.5f); horizontalLineTo(7.5f); lineTo(12.5f, 5f)
        verticalLineTo(19f); lineTo(7.5f, 14.5f); horizontalLineTo(4f); close()
        moveTo(15.5f, 9.5f); lineTo(20.5f, 14.5f)
        moveTo(20.5f, 9.5f); lineTo(15.5f, 14.5f)
    }
    val Brightness = icon("brightness") {
        moveTo(12f, 8f)
        arcTo(4f, 4f, 0f, true, true, 12f, 16f)
        arcTo(4f, 4f, 0f, true, true, 12f, 8f)
        moveTo(12f, 2.5f); verticalLineTo(5f)
        moveTo(12f, 19f); verticalLineTo(21.5f)
        moveTo(2.5f, 12f); horizontalLineTo(5f)
        moveTo(19f, 12f); horizontalLineTo(21.5f)
        moveTo(5.3f, 5.3f); lineTo(7f, 7f)
        moveTo(17f, 17f); lineTo(18.7f, 18.7f)
        moveTo(18.7f, 5.3f); lineTo(17f, 7f)
        moveTo(7f, 17f); lineTo(5.3f, 18.7f)
    }
    val Subtitles = icon("subtitles") {
        moveTo(4f, 6f); horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 8f)
        verticalLineTo(16f)
        arcTo(2f, 2f, 0f, false, true, 20f, 18f)
        horizontalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 2f, 16f)
        verticalLineTo(8f)
        arcTo(2f, 2f, 0f, false, true, 4f, 6f)
        close()
        moveTo(6f, 11f); horizontalLineTo(11f)
        moveTo(14f, 11f); horizontalLineTo(18f)
        moveTo(6f, 14.5f); horizontalLineTo(14f)
        moveTo(16.5f, 14.5f); horizontalLineTo(18f)
    }
    val Repeat = icon("repeat") {
        moveTo(4f, 6f); horizontalLineTo(15f)
        curveTo(18f, 6f, 18f, 6f, 18f, 9f); verticalLineTo(11f)
        moveTo(14.8f, 7.8f); lineTo(18f, 11f); lineTo(21.2f, 7.8f)
        moveTo(20f, 18f); horizontalLineTo(9f)
        curveTo(6f, 18f, 6f, 18f, 6f, 15f); verticalLineTo(13f)
        moveTo(9.2f, 16.2f); lineTo(6f, 13f); lineTo(2.8f, 16.2f)
    }
    val Timer = icon("timer") {
        moveTo(12f, 5f)
        arcTo(7.5f, 7.5f, 0f, true, true, 12f, 20f)
        arcTo(7.5f, 7.5f, 0f, true, true, 12f, 5f)
        moveTo(12f, 9f); verticalLineTo(12.8f); lineTo(15f, 14.5f)
        moveTo(9.5f, 2.5f); horizontalLineTo(14.5f)
    }
    // 倍速：仪表盘 + 指针
    val Speed = icon("speed") {
        moveTo(4.5f, 17.5f)
        arcTo(8f, 8f, 0f, false, true, 19.5f, 17.5f)
        moveTo(12f, 17.5f); lineTo(16f, 10.5f)
        moveTo(12f, 17.5f)
        arcTo(1.2f, 1.2f, 0f, true, true, 12f, 15.1f)
        arcTo(1.2f, 1.2f, 0f, true, true, 12f, 17.5f)
    }
    // 画面大小：屏幕框 + 对角缩放箭头
    val Aspect = icon("aspect") {
        moveTo(4f, 6f); horizontalLineTo(20f); verticalLineTo(18f)
        horizontalLineTo(4f); close()
        moveTo(8f, 15f); lineTo(11f, 12f)
        moveTo(8f, 12f); verticalLineTo(15f); horizontalLineTo(11f)
        moveTo(16f, 9f); lineTo(13f, 12f)
        moveTo(16f, 12f); verticalLineTo(9f); horizontalLineTo(13f)
    }
    val Fullscreen = icon("fullscreen") {
        moveTo(4f, 9f); verticalLineTo(5.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 5.5f, 4f)
        horizontalLineTo(9f)
        moveTo(15f, 4f); horizontalLineTo(18.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 20f, 5.5f)
        verticalLineTo(9f)
        moveTo(20f, 15f); verticalLineTo(18.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 18.5f, 20f)
        horizontalLineTo(15f)
        moveTo(9f, 20f); horizontalLineTo(5.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4f, 18.5f)
        verticalLineTo(15f)
    }
    // 退出铺满：四角箭头向内收
    val FullscreenExit = icon("fullscreen-exit") {
        moveTo(9f, 4f); verticalLineTo(7.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 7.5f, 9f)
        horizontalLineTo(4f)
        moveTo(20f, 9f); horizontalLineTo(16.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 15f, 7.5f)
        verticalLineTo(4f)
        moveTo(15f, 20f); verticalLineTo(16.5f)
        arcTo(1.5f, 1.5f, 0f, false, false, 16.5f, 15f)
        horizontalLineTo(20f)
        moveTo(4f, 15f); horizontalLineTo(7.5f)
        arcTo(1.5f, 1.5f, 0f, false, false, 9f, 16.5f)
        verticalLineTo(20f)
    }
    val Refresh = icon("refresh") {
        moveTo(19.5f, 12f)
        curveTo(19.5f, 16.1f, 16.1f, 19.5f, 12f, 19.5f)
        curveTo(7.9f, 19.5f, 4.5f, 16.1f, 4.5f, 12f)
        curveTo(4.5f, 7.9f, 7.9f, 4.5f, 12f, 4.5f)
        curveTo(14.5f, 4.5f, 16.8f, 5.7f, 18.3f, 7.6f)
        moveTo(18.6f, 3.8f); lineTo(18.3f, 7.8f); lineTo(14.4f, 7.2f)
    }
    val Trash = icon("trash") {
        moveTo(4f, 6.5f); horizontalLineTo(20f)
        moveTo(9.5f, 6.5f); verticalLineTo(4.8f)
        arcTo(1.3f, 1.3f, 0f, false, true, 10.8f, 3.5f)
        horizontalLineTo(13.2f)
        arcTo(1.3f, 1.3f, 0f, false, true, 14.5f, 4.8f)
        verticalLineTo(6.5f)
        moveTo(6f, 6.5f); lineTo(6.8f, 18.5f)
        arcTo(1.8f, 1.8f, 0f, false, false, 8.6f, 20.2f)
        horizontalLineTo(15.4f)
        arcTo(1.8f, 1.8f, 0f, false, false, 17.2f, 18.5f)
        lineTo(18f, 6.5f)
        moveTo(10f, 10.5f); verticalLineTo(16.5f)
        moveTo(14f, 10.5f); verticalLineTo(16.5f)
    }
    val EyeOff = icon("eyeOff") {
        moveTo(4f, 4f); lineTo(20f, 20f)
        moveTo(9.9f, 5.2f)
        curveTo(10.6f, 5.1f, 11.3f, 5f, 12f, 5f)
        curveTo(17f, 5f, 20.5f, 9f, 21.5f, 12f)
        curveTo(20.9f, 13.9f, 19.7f, 15.7f, 17.9f, 17.1f)
        moveTo(6.6f, 6.9f)
        curveTo(4.2f, 8.3f, 2.9f, 10.4f, 2.5f, 12f)
        curveTo(3.5f, 15f, 7f, 19f, 12f, 19f)
        curveTo(13.1f, 19f, 14.2f, 18.8f, 15.1f, 18.4f)
    }
    val Shield = icon("shield") {
        moveTo(12f, 3f)
        lineTo(19f, 5.5f); verticalLineTo(11f)
        curveTo(19f, 16f, 16f, 19.2f, 12f, 21f)
        curveTo(8f, 19.2f, 5f, 16f, 5f, 11f)
        verticalLineTo(5.5f)
        close()
        moveTo(9f, 11.5f); lineTo(11.2f, 13.7f); lineTo(15.2f, 9.3f)
    }
    val Palette = icon("palette") {
        moveTo(12f, 3.5f)
        curveTo(16.7f, 3.5f, 20.5f, 7.3f, 20.5f, 12f)
        curveTo(20.5f, 16.7f, 16.7f, 20.5f, 12f, 20.5f)
        curveTo(7.3f, 20.5f, 3.5f, 16.7f, 3.5f, 12f)
        curveTo(3.5f, 7.3f, 7.3f, 3.5f, 12f, 3.5f)
        close()
        moveTo(8f, 10f); lineTo(8.01f, 10f)
        moveTo(12f, 7.5f); lineTo(12.01f, 7.5f)
        moveTo(16f, 10f); lineTo(16.01f, 10f)
        moveTo(9f, 15f); lineTo(9.01f, 15f)
    }
    val Info = icon("info") {
        moveTo(12f, 4f)
        arcTo(8f, 8f, 0f, true, true, 12f, 20f)
        arcTo(8f, 8f, 0f, true, true, 12f, 4f)
        moveTo(12f, 11f); verticalLineTo(16f)
        moveTo(12f, 7.6f); verticalLineTo(7.7f)
    }

    // 单个音符：符头+符干+符尾（之前双音符像樱桃）
    val MusicNote = icon("musicNote") {
        moveTo(6f, 18f)
        arcTo(4f, 3f, 0f, true, true, 14f, 18f)
        arcTo(4f, 3f, 0f, true, true, 6f, 18f)
        moveTo(14f, 18f); verticalLineTo(4.5f)
        curveTo(16.5f, 5f, 18.5f, 6.5f, 19f, 9.5f)
        curveTo(17.5f, 8f, 15.8f, 7.5f, 14f, 7.8f)
    }
    val Download = icon("download") {
        moveTo(12f, 4f); verticalLineTo(15f)
        moveTo(7f, 10.5f); lineTo(12f, 15.5f); lineTo(17f, 10.5f)
        moveTo(4.5f, 19.5f); horizontalLineTo(19.5f)
    }
    val Globe = icon("globe") {
        moveTo(12f, 3.5f)
        arcTo(8.5f, 8.5f, 0f, true, true, 12f, 20.5f)
        arcTo(8.5f, 8.5f, 0f, true, true, 12f, 3.5f)
        moveTo(3.5f, 12f); horizontalLineTo(20.5f)
        moveTo(12f, 3.5f)
        curveTo(9f, 7f, 9f, 17f, 12f, 20.5f)
        curveTo(15f, 17f, 15f, 7f, 12f, 3.5f)
    }
    val Bookmark = icon("bookmark") {
        moveTo(7f, 4f); horizontalLineTo(17f); verticalLineTo(20f)
        lineTo(12f, 16.5f); lineTo(7f, 20f); close()
    }
    val Shuffle = icon("shuffle") {
        moveTo(4f, 6f); horizontalLineTo(8f)
        curveTo(13f, 6f, 11f, 18f, 16f, 18f)
        horizontalLineTo(20f)
        moveTo(16.5f, 14.5f); lineTo(20f, 18f); lineTo(16.5f, 21.5f)
        moveTo(4f, 18f); horizontalLineTo(8f)
        curveTo(10.5f, 18f, 11.5f, 15f, 13f, 12.5f)
        moveTo(13.8f, 9.8f)
        curveTo(14.6f, 7.5f, 15.2f, 6f, 16f, 6f)
        horizontalLineTo(20f)
        moveTo(16.5f, 2.5f); lineTo(20f, 6f); lineTo(16.5f, 9.5f)
    }
    val QueueList = icon("queueList") {
        moveTo(4f, 6f); horizontalLineTo(14f)
        moveTo(4f, 10f); horizontalLineTo(14f)
        moveTo(4f, 14f); horizontalLineTo(10f)
        moveTo(15f, 15f); verticalLineTo(19f)
        moveTo(15f, 19f)
        arcTo(2.4f, 2.4f, 0f, true, true, 12.6f, 21.4f)
        arcTo(2.4f, 2.4f, 0f, true, true, 15f, 19f)
        moveTo(15f, 15f); lineTo(20f, 13.5f); verticalLineTo(17.5f)
    }
    val Disc = icon("disc") {
        moveTo(12f, 3.5f)
        arcTo(8.5f, 8.5f, 0f, true, true, 12f, 20.5f)
        arcTo(8.5f, 8.5f, 0f, true, true, 12f, 3.5f)
        moveTo(12f, 9.5f)
        arcTo(2.5f, 2.5f, 0f, true, true, 12f, 14.5f)
        arcTo(2.5f, 2.5f, 0f, true, true, 12f, 9.5f)
    }
    val Person = icon("person") {
        moveTo(12f, 4.5f)
        arcTo(3.5f, 3.5f, 0f, true, true, 12f, 11.5f)
        arcTo(3.5f, 3.5f, 0f, true, true, 12f, 4.5f)
        moveTo(5f, 20f)
        curveTo(5.8f, 16.5f, 8.6f, 14.8f, 12f, 14.8f)
        curveTo(15.4f, 14.8f, 18.2f, 16.5f, 19f, 20f)
    }
    val Add = icon("add") {
        moveTo(12f, 5f); verticalLineTo(19f)
        moveTo(5f, 12f); horizontalLineTo(19f)
    }
    val MoreVert = filled("moreVert") {
        moveTo(12f, 4f)
        arcTo(1.8f, 1.8f, 0f, true, true, 12f, 7.6f)
        arcTo(1.8f, 1.8f, 0f, true, true, 12f, 4f)
        moveTo(12f, 10.2f)
        arcTo(1.8f, 1.8f, 0f, true, true, 12f, 13.8f)
        arcTo(1.8f, 1.8f, 0f, true, true, 12f, 10.2f)
        moveTo(12f, 16.4f)
        arcTo(1.8f, 1.8f, 0f, true, true, 12f, 20f)
        arcTo(1.8f, 1.8f, 0f, true, true, 12f, 16.4f)
    }
    val Code = icon("code") {
        moveTo(8.5f, 7f); lineTo(4f, 12f); lineTo(8.5f, 17f)
        moveTo(15.5f, 7f); lineTo(20f, 12f); lineTo(15.5f, 17f)
        moveTo(13.5f, 4.5f); lineTo(10.5f, 19.5f)
    }
    val Radar = icon("radar") {
        moveTo(12f, 12f); lineTo(18.5f, 5.5f)
        moveTo(12f, 5f)
        arcTo(7f, 7f, 0f, true, true, 12f, 19f)
        arcTo(7f, 7f, 0f, true, true, 12f, 5f)
        moveTo(12f, 9f)
        arcTo(3f, 3f, 0f, true, true, 12f, 15f)
        arcTo(3f, 3f, 0f, true, true, 12f, 9f)
    }
    val ImageIcon = icon("image") {
        moveTo(4f, 5.5f); horizontalLineTo(20f)
        arcTo(1.5f, 1.5f, 0f, false, true, 21.5f, 7f)
        verticalLineTo(17f)
        arcTo(1.5f, 1.5f, 0f, false, true, 20f, 18.5f)
        horizontalLineTo(4f)
        arcTo(1.5f, 1.5f, 0f, false, true, 2.5f, 17f)
        verticalLineTo(7f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4f, 5.5f)
        close()
        moveTo(8.5f, 9f)
        arcTo(1.6f, 1.6f, 0f, true, true, 8.5f, 12.2f)
        arcTo(1.6f, 1.6f, 0f, true, true, 8.5f, 9f)
        moveTo(4f, 17f); lineTo(9.5f, 12.5f); lineTo(13f, 15.5f); lineTo(16f, 13f); lineTo(20.5f, 17f)
    }
    val FileIcon = icon("file") {
        moveTo(7f, 3.5f); horizontalLineTo(14f); lineTo(18.5f, 8f); verticalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, true, 17f, 20.5f)
        horizontalLineTo(7f)
        arcTo(1.5f, 1.5f, 0f, false, true, 5.5f, 19f)
        verticalLineTo(5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 7f, 3.5f)
        close()
        moveTo(14f, 3.5f); verticalLineTo(8f); horizontalLineTo(18.5f)
    }
    val Link = icon("link") {
        moveTo(10f, 14f); lineTo(14f, 10f)
        moveTo(12.5f, 6.5f); lineTo(14.2f, 4.8f)
        arcTo(3.6f, 3.6f, 0f, false, true, 19.2f, 9.8f)
        lineTo(17.5f, 11.5f)
        moveTo(11.5f, 17.5f); lineTo(9.8f, 19.2f)
        arcTo(3.6f, 3.6f, 0f, false, true, 4.8f, 14.2f)
        lineTo(6.5f, 12.5f)
    }
    val TabsIcon = icon("tabs") {
        moveTo(8f, 7f); horizontalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, true, 20.5f, 8.5f)
        verticalLineTo(18f)
        arcTo(1.5f, 1.5f, 0f, false, true, 19f, 19.5f)
        horizontalLineTo(8f)
        arcTo(1.5f, 1.5f, 0f, false, true, 6.5f, 18f)
        verticalLineTo(8.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 8f, 7f)
        close()
        moveTo(6.5f, 15f); horizontalLineTo(5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 3.5f, 13.5f)
        verticalLineTo(6f)
        arcTo(1.5f, 1.5f, 0f, false, true, 5f, 4.5f)
        horizontalLineTo(15f)
    }
    // 旋转屏幕
    // 旋转屏幕：双向弧线箭头
    val Rotate = icon("rotate") {
        moveTo(5f, 12f)
        curveTo(5f, 7.5f, 8f, 4.5f, 12f, 4.5f)
        curveTo(15f, 4.5f, 17.5f, 6f, 18.8f, 8.5f)
        moveTo(15.8f, 8.2f); lineTo(19f, 8.8f); lineTo(18.4f, 5.6f)
        moveTo(19f, 12f)
        curveTo(19f, 16.5f, 16f, 19.5f, 12f, 19.5f)
        curveTo(9f, 19.5f, 6.5f, 18f, 5.2f, 15.5f)
        moveTo(8.2f, 15.8f); lineTo(5f, 15.2f); lineTo(5.6f, 18.4f)
    }
    // 竖屏锁定：竖着的手机框 + 锁点
    val PortraitLock = icon("portrait-lock") {
        moveTo(8f, 3.5f); horizontalLineTo(16f)
        arcTo(1.5f, 1.5f, 0f, false, true, 17.5f, 5f)
        verticalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, true, 16f, 20.5f)
        horizontalLineTo(8f)
        arcTo(1.5f, 1.5f, 0f, false, true, 6.5f, 19f)
        verticalLineTo(5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 8f, 3.5f)
        moveTo(10.5f, 17.5f); horizontalLineTo(13.5f)
    }
    // 横屏锁定：横着的手机框 + 锁点
    val LandscapeLock = icon("landscape-lock") {
        moveTo(5f, 6.5f); horizontalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, true, 20.5f, 8f)
        verticalLineTo(16f)
        arcTo(1.5f, 1.5f, 0f, false, true, 19f, 17.5f)
        horizontalLineTo(5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 3.5f, 16f)
        verticalLineTo(8f)
        arcTo(1.5f, 1.5f, 0f, false, true, 5f, 6.5f)
        moveTo(17.5f, 10.5f); verticalLineTo(13.5f)
    }
}
