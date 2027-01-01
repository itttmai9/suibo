package app.shipinbofangqi.player

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 视频播放列表：自己建的连播清单，存 prefs "video_playlists"。
 * 演示假数据（demo://）只留在内存里，不落盘，免得污染真实列表。
 */
object PlaylistStore {
    var playlists by mutableStateOf<List<VideoPlaylist>>(emptyList())
        private set
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        playlists = load(context)
    }

    private fun load(context: Context): List<VideoPlaylist> {
        val prefs = context.applicationContext
            .getSharedPreferences("video_playlists", Context.MODE_PRIVATE)
        val text = prefs.getString("playlists", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(text)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val itemsArr = o.optJSONArray("items") ?: JSONArray()
                    val items = buildList {
                        for (j in 0 until itemsArr.length()) {
                            add(itemFromJson(itemsArr.getJSONObject(j)))
                        }
                    }
                    add(
                        VideoPlaylist(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            items = items,
                            createdAt = o.optLong("createdAt"),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context) {
        val arr = JSONArray()
        for (playlist in playlists) {
            // 演示视频不落盘
            val realItems = playlist.items.filter { !it.uriString.startsWith("demo://") }
            val itemsArr = JSONArray()
            realItems.forEach { itemsArr.put(itemToJson(it)) }
            arr.put(JSONObject().apply {
                put("id", playlist.id)
                put("name", playlist.name)
                put("createdAt", playlist.createdAt)
                put("items", itemsArr)
            })
        }
        context.applicationContext
            .getSharedPreferences("video_playlists", Context.MODE_PRIVATE)
            .edit().putString("playlists", arr.toString()).apply()
    }

    private fun update(context: Context, next: List<VideoPlaylist>) {
        ensureLoaded(context)
        playlists = next
        save(context)
    }

    fun create(context: Context, name: String): String {
        ensureLoaded(context)
        val id = UUID.randomUUID().toString()
        update(
            context,
            createPlaylist(playlists, id, name, System.currentTimeMillis()),
        )
        return id
    }

    fun rename(context: Context, playlistId: String, name: String) =
        update(context, renamePlaylist(playlists, playlistId, name))

    fun delete(context: Context, playlistId: String) =
        update(context, deletePlaylist(playlists, playlistId))

    /** 返回实际加进去的个数。 */
    fun addVideos(context: Context, playlistId: String, videos: List<VideoItem>): Int {
        ensureLoaded(context)
        val (next, added) = addToPlaylist(playlists, playlistId, videos)
        update(context, next)
        return added
    }

    fun removeVideo(context: Context, playlistId: String, videoId: String) =
        update(context, removeFromPlaylist(playlists, playlistId, videoId))

    fun move(context: Context, playlistId: String, from: Int, to: Int) =
        update(context, moveInPlaylist(playlists, playlistId, from, to))

    fun onVideoRenamed(context: Context, videoId: String, newTitle: String) {
        ensureLoaded(context)
        if (playlists.any { p -> p.items.any { it.id == videoId } }) {
            update(context, renameInPlaylists(playlists, videoId, newTitle))
        }
    }
}

/** 新建/改名播放列表的输入框。 */
@Composable
fun PlaylistNameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("列表名字") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                enabled = text.isNotBlank(),
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 把一个（或多个）视频加入播放列表：选已有列表，或当场新建。 */
@Composable
fun AddToPlaylistDialog(
    videos: List<VideoItem>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    PlaylistStore.ensureLoaded(context)
    var creating by remember { mutableStateOf(false) }

    fun addTo(playlistId: String, playlistName: String) {
        val added = PlaylistStore.addVideos(context, playlistId, videos)
        Toast.makeText(
            context,
            when {
                added == 0 -> "已经在「$playlistName」里了"
                videos.size == 1 -> "已加入「$playlistName」"
                else -> "已加入 $added 个到「$playlistName」"
            },
            Toast.LENGTH_SHORT,
        ).show()
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("加入播放列表") },
        text = {
            Column {
                if (PlaylistStore.playlists.isEmpty()) {
                    Text(
                        "还没有播放列表，先建一个吧",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(Modifier.height(280.dp)) {
                        items(PlaylistStore.playlists, key = { it.id }) { playlist ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { addTo(playlist.id, playlist.name) }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    AppIcons.QueueList, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        playlist.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${playlist.items.size} 个视频",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { creating = true }) { Text("新建列表") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )

    if (creating) {
        PlaylistNameDialog(
            title = "新建播放列表",
            initial = "",
            onDismiss = { creating = false },
            onConfirm = { name ->
                creating = false
                val id = PlaylistStore.create(context, name)
                addTo(id, name)
            },
        )
    }
}

/**
 * 播放列表页（全屏）：列表清单 -> 点开看里面有什么、连播、排序、移除。
 * allVideos 是当前资料库，用来往列表里加视频。
 */
@Composable
fun PlaylistsScreen(
    store: Store,
    allVideos: List<VideoItem>,
    onPlay: (List<VideoItem>, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    PlaylistStore.ensureLoaded(context)
    var openId by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    val open = PlaylistStore.playlists.firstOrNull { it.id == openId }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            if (open == null) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(AppIcons.ArrowBack, contentDescription = "返回")
                        }
                        Text(
                            "播放列表",
                            style = MaterialTheme.typography.headlineMedium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { creating = true }) {
                            Icon(AppIcons.Add, contentDescription = "新建播放列表")
                        }
                    }
                    if (PlaylistStore.playlists.isEmpty()) {
                        EmptyState(
                            icon = AppIcons.QueueList,
                            title = "还没有播放列表",
                            subtitle = "建一个列表，把想连着看的视频放进去，点开就能连播",
                        )
                    } else {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(PlaylistStore.playlists, key = { it.id }) { playlist ->
                                PlaylistCard(
                                    playlist = playlist,
                                    coverMode = store.settings.coverMode,
                                    onClick = { openId = playlist.id },
                                    onPlayAll = {
                                        if (playlist.items.isNotEmpty()) {
                                            onPlay(playlist.items, 0)
                                            onDismiss()
                                        } else {
                                            Toast.makeText(
                                                context, "这个列表还是空的",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            } else {
                PlaylistDetail(
                    playlist = open,
                    store = store,
                    allVideos = allVideos,
                    onBack = { openId = null },
                    onPlay = { queue, index ->
                        onPlay(queue, index)
                        onDismiss()
                    },
                )
            }
        }
    }

    if (creating) {
        PlaylistNameDialog(
            title = "新建播放列表",
            initial = "",
            onDismiss = { creating = false },
            onConfirm = { name ->
                creating = false
                openId = PlaylistStore.create(context, name)
            },
        )
    }
}

@Composable
private fun PlaylistCard(
    playlist: VideoPlaylist,
    coverMode: CoverMode,
    onClick: () -> Unit,
    onPlayAll: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val first = playlist.items.firstOrNull()
            if (first != null) {
                CoverImage(
                    item = first,
                    coverMode = coverMode,
                    modifier = Modifier.width(96.dp).aspectRatio(16f / 9f),
                    targetWidthPx = 320,
                )
            } else {
                Surface(
                    modifier = Modifier.width(96.dp).aspectRatio(16f / 9f),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(AppIcons.QueueList, contentDescription = null)
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    playlist.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${playlist.items.size} 个视频" +
                        if (playlist.totalDurationMs > 0) {
                            " · 共 ${formatDuration(playlist.totalDurationMs)}"
                        } else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onPlayAll) {
                Icon(
                    AppIcons.Play, contentDescription = "连播这个列表",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun PlaylistDetail(
    playlist: VideoPlaylist,
    store: Store,
    allVideos: List<VideoItem>,
    onBack: () -> Unit,
    onPlay: (List<VideoItem>, Int) -> Unit,
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleteConfirm by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var castItem by remember { mutableStateOf<VideoItem?>(null) }
    var extractItem by remember { mutableStateOf<VideoItem?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(AppIcons.ArrowBack, contentDescription = "返回")
            }
            Column(Modifier.weight(1f)) {
                Text(
                    playlist.name,
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${playlist.items.size} 个视频" +
                        if (playlist.totalDurationMs > 0) {
                            " · 共 ${formatDuration(playlist.totalDurationMs)}"
                        } else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(AppIcons.MoreVert, contentDescription = "更多操作")
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("添加视频") },
                        leadingIcon = { Icon(AppIcons.Add, contentDescription = null) },
                        onClick = { menuOpen = false; picking = true },
                    )
                    DropdownMenuItem(
                        text = { Text("投屏") },
                        leadingIcon = { Icon(AppIcons.Globe, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            val first = playlist.items.firstOrNull()
                            if (first == null) {
                                Toast.makeText(
                                    context, "这个列表还是空的", Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                castItem = first
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("改名") },
                        leadingIcon = { Icon(AppIcons.Info, contentDescription = null) },
                        onClick = { menuOpen = false; renaming = true },
                    )
                    DropdownMenuItem(
                        text = {
                            Text("删除列表", color = MaterialTheme.colorScheme.error)
                        },
                        leadingIcon = {
                            Icon(
                                AppIcons.Trash, contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = { menuOpen = false; deleteConfirm = true },
                    )
                }
            }
        }
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = {
                    if (playlist.items.isNotEmpty()) onPlay(playlist.items, 0)
                },
                enabled = playlist.items.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) {
                Icon(AppIcons.Play, contentDescription = null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("从头连播")
            }
            Button(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
                Icon(AppIcons.Add, contentDescription = null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("添加视频")
            }
        }
        if (playlist.items.isEmpty()) {
            EmptyState(
                icon = AppIcons.QueueList,
                title = "这个列表还是空的",
                subtitle = "点「添加视频」，或在视频上点更多、选加入播放列表",
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp),
            ) {
                itemsIndexed(playlist.items, key = { _, item -> item.id }) { index, item ->
                    PlaylistItemRow(
                        item = item,
                        index = index,
                        total = playlist.items.size,
                        coverMode = store.settings.coverMode,
                        onClick = { onPlay(playlist.items, index) },
                        onMoveUp = {
                            PlaylistStore.move(context, playlist.id, index, index - 1)
                        },
                        onMoveDown = {
                            PlaylistStore.move(context, playlist.id, index, index + 1)
                        },
                        onRemove = {
                            PlaylistStore.removeVideo(context, playlist.id, item.id)
                        },
                        onCast = { castItem = item },
                        onExtract = { extractItem = item },
                    )
                }
            }
        }
    }

    if (renaming) {
        PlaylistNameDialog(
            title = "给列表改名",
            initial = playlist.name,
            onDismiss = { renaming = false },
            onConfirm = { name ->
                renaming = false
                PlaylistStore.rename(context, playlist.id, name)
            },
        )
    }
    if (deleteConfirm) {
        AlertDialog(
            onDismissRequest = { deleteConfirm = false },
            title = { Text("删除「${playlist.name}」？") },
            text = { Text("只是删掉这个列表，里面的视频文件不会被删。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteConfirm = false
                    PlaylistStore.delete(context, playlist.id)
                    onBack()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = false }) { Text("取消") }
            },
        )
    }
    if (picking) {
        PlaylistVideoPicker(
            playlist = playlist,
            allVideos = allVideos,
            coverMode = store.settings.coverMode,
            onDismiss = { picking = false },
        )
    }
    castItem?.let { item ->
        // 从列表投屏：整个列表排队，播完自动下一个
        val startIndex = playlist.items.indexOfFirst { it.id == item.id }
            .coerceAtLeast(0)
        CastDialog(
            queue = playlist.items,
            startIndex = startIndex,
            onDismiss = { castItem = null },
        )
    }
    extractItem?.let { item ->
        ExtractAudioDialog(item = item, onDismiss = { extractItem = null })
    }
}

@Composable
private fun PlaylistItemRow(
    item: VideoItem,
    index: Int,
    total: Int,
    coverMode: CoverMode,
    onClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    onCast: () -> Unit,
    onExtract: () -> Unit,
) {
    var menuOpen by remember(item.id) { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${index + 1}",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(28.dp),
        )
        CoverImage(
            item = item,
            coverMode = coverMode,
            modifier = Modifier.width(96.dp).aspectRatio(16f / 9f),
            targetWidthPx = 320,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                displayVideoTitle(item.title, item.folderName),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = metaLine(item)
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                Icon(AppIcons.MoreVert, contentDescription = "更多操作")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("上移") },
                    enabled = index > 0,
                    onClick = { menuOpen = false; onMoveUp() },
                )
                DropdownMenuItem(
                    text = { Text("下移") },
                    enabled = index < total - 1,
                    onClick = { menuOpen = false; onMoveDown() },
                )
                DropdownMenuItem(
                    text = { Text("投屏") },
                    leadingIcon = { Icon(AppIcons.Globe, contentDescription = null) },
                    onClick = { menuOpen = false; onCast() },
                )
                DropdownMenuItem(
                    text = { Text("提取音频") },
                    leadingIcon = { Icon(AppIcons.MusicNote, contentDescription = null) },
                    onClick = { menuOpen = false; onExtract() },
                )
                DropdownMenuItem(
                    text = { Text("移出列表") },
                    leadingIcon = { Icon(AppIcons.Close, contentDescription = null) },
                    onClick = { menuOpen = false; onRemove() },
                )
            }
        }
    }
}

/** 往列表里加视频：勾选资料库里的视频，一次加多个。 */
@Composable
private fun PlaylistVideoPicker(
    playlist: VideoPlaylist,
    allVideos: List<VideoItem>,
    coverMode: CoverMode,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    val inPlaylist = playlist.items.map { it.id }.toSet()
    val candidates = allVideos.filter { it.id !in inPlaylist }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(AppIcons.ArrowBack, contentDescription = "返回")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "添加视频",
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            "加到「${playlist.name}」",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = {
                            val chosen = candidates.filter { it.id in selected }
                            val added = PlaylistStore.addVideos(
                                context, playlist.id, chosen,
                            )
                            Toast.makeText(
                                context, "已加入 $added 个视频", Toast.LENGTH_SHORT,
                            ).show()
                            onDismiss()
                        },
                        enabled = selected.isNotEmpty(),
                    ) { Text("加入（${selected.size}）") }
                }
                if (candidates.isEmpty()) {
                    EmptyState(
                        icon = AppIcons.VideoLibrary,
                        title = "没有能加的视频了",
                        subtitle = "资料库里的视频都已经在这个列表里了",
                    )
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp),
                    ) {
                        items(candidates, key = { it.id }) { item ->
                            val checked = item.id in selected
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selected = if (checked) {
                                            selected - item.id
                                        } else {
                                            selected + item.id
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        selected = if (checked) {
                                            selected - item.id
                                        } else {
                                            selected + item.id
                                        }
                                    },
                                )
                                CoverImage(
                                    item = item,
                                    coverMode = coverMode,
                                    modifier = Modifier
                                        .width(88.dp)
                                        .aspectRatio(16f / 9f),
                                    targetWidthPx = 320,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        displayVideoTitle(item.title, item.folderName),
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        listOf(
                                            if (item.durationMs > 0) {
                                                formatDuration(item.durationMs)
                                            } else "",
                                            if (item.sizeBytes > 0) {
                                                formatSize(item.sizeBytes)
                                            } else "",
                                        ).filter { it.isNotEmpty() }
                                            .joinToString("  ·  "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
