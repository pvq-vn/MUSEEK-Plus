package com.museek.app.view

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.museek.app.controller.MuseekController
import com.museek.app.model.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryView(controller: MuseekController) {
    val playlists by controller.playlists.collectAsState()
    val selectedPlaylist by controller.selectedPlaylist.collectAsState()
    val tracks by controller.playlistTracks.collectAsState()
    val sortField by controller.sortField.collectAsState()
    val sortDir by controller.sortDir.collectAsState()
    val filter by controller.playlistFilter.collectAsState()
    val isBusy by controller.isBusy.collectAsState()
    val isEnriching by controller.isEnrichingMetadata.collectAsState()

    var showCreateDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showMergeDialog by remember { mutableStateOf(false) }
    var showSyncSourcesDialog by remember { mutableStateOf(false) }
    var pendingTrackForPlaylist by remember { mutableStateOf<Track?>(null) }
    var mergePreselectedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var mergeTargetCurrentId by remember { mutableStateOf<String?>(null) }

    // Multi-select mode on playlist overview for quick merging & batch deleting
    var multiSelectMode by remember { mutableStateOf(false) }
    val multiSelectedIds = remember { mutableStateListOf<String>() }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }

    if (selectedPlaylist == null) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Spacer(Modifier.height(6.dp))

            if (multiSelectMode) {
                Surface(
                    tonalElevation = 3.dp,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = {
                                multiSelectMode = false
                                multiSelectedIds.clear()
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Hủy chọn")
                        }
                        Text(
                            "${multiSelectedIds.size} đã chọn",
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                if (multiSelectedIds.size == playlists.size) {
                                    multiSelectedIds.clear()
                                } else {
                                    multiSelectedIds.clear()
                                    multiSelectedIds.addAll(playlists.map { it.id })
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Default.SelectAll,
                                contentDescription = "Chọn tất cả",
                                tint = if (multiSelectedIds.size == playlists.size && playlists.isNotEmpty()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    LocalContentColor.current
                                }
                            )
                        }
                        Button(
                            enabled = multiSelectedIds.size >= 2,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            onClick = {
                                mergePreselectedIds = multiSelectedIds.toList()
                                mergeTargetCurrentId = null
                                showMergeDialog = true
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Nối", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                        }
                        Button(
                            enabled = multiSelectedIds.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            onClick = { showBatchDeleteConfirm = true }
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Xóa", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        onClick = { showImportDialog = true }
                    ) {
                        Icon(Icons.Default.AddLink, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Nhập Link", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                    }
                    FilledTonalButton(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        onClick = { showCreateDialog = true }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Tạo mới", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                    }
                    FilledTonalButton(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        enabled = playlists.isNotEmpty(),
                        onClick = {
                            multiSelectedIds.clear()
                            multiSelectMode = true
                        }
                    ) {
                        Icon(Icons.Default.Checklist, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Chọn", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            if (isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            Spacer(Modifier.height(8.dp))

            if (playlists.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.LibraryMusic, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "Chưa có playlist nào.\nBấm \"Nhập Link\" để chuyển playlist từ YouTube (hỗ trợ >5.000 bài), Spotify, Zing MP3, NCT.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(playlists, key = { it.id }) { pl ->
                        val isSelected = multiSelectedIds.contains(pl.id)
                        ElevatedCard(
                            colors = if (isSelected) {
                                CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                            } else {
                                CardDefaults.elevatedCardColors()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        if (multiSelectMode) {
                                            if (isSelected) multiSelectedIds.remove(pl.id) else multiSelectedIds.add(pl.id)
                                        } else {
                                            controller.openPlaylist(pl)
                                        }
                                    },
                                    onLongClick = {
                                        if (!multiSelectMode) {
                                            multiSelectMode = true
                                            multiSelectedIds.clear()
                                            multiSelectedIds.add(pl.id)
                                        }
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (multiSelectMode) {
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = { checked ->
                                            if (checked) {
                                                if (!multiSelectedIds.contains(pl.id)) multiSelectedIds.add(pl.id)
                                            } else {
                                                multiSelectedIds.remove(pl.id)
                                            }
                                        }
                                    )
                                }
                                AsyncImage(
                                    model = pl.effectiveCoverUrl,
                                    contentDescription = null,
                                    modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.small),
                                    contentScale = ContentScale.Crop
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(pl.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${pl.trackCount} bài • ${pl.unplayedCount} chưa nghe • ${formatDuration(pl.totalDurationSec.toInt())}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        pl.sourceType.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1
                                    )
                                }
                                if (!multiSelectMode) {
                                    IconButton(
                                        onClick = { controller.playPlaylist(pl.id, smartShuffle = true) },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(Icons.Default.Shuffle, contentDescription = "Smart Shuffle")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        val pl = selectedPlaylist!!
        var headerMenuExpanded by remember { mutableStateOf(false) }
        val detailListState = rememberLazyListState()
        val detailHeaderController = rememberCollapsibleHeaderController(
            listState = detailListState,
            revealThreshold = DEFAULT_HEADER_REVEAL_THRESHOLD_DP
        )

        LaunchedEffect(pl.id) {
            detailHeaderController.reset()
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Compact detail header
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { controller.openPlaylist(null) }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(pl.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val srcSuffix = if (pl.mergedSourceCount > 1) " • ${pl.mergedSourceCount} nguồn" else ""
                    Text(
                        "${pl.trackCount} bài • ${pl.unplayedCount} bài 0 lượt$srcSuffix",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = {
                        mergePreselectedIds = listOf(pl.id)
                        mergeTargetCurrentId = pl.id
                        showMergeDialog = true
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = "Nối với playlist khác")
                }
                IconButton(onClick = { showImportDialog = true }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.AddLink, contentDescription = "Thêm link vào playlist")
                }
                Box {
                    IconButton(onClick = { headerMenuExpanded = true }, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Tùy chọn playlist")
                    }
                    DropdownMenu(expanded = headerMenuExpanded, onDismissRequest = { headerMenuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Nối với playlist khác") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null) },
                            onClick = {
                                headerMenuExpanded = false
                                mergePreselectedIds = listOf(pl.id)
                                mergeTargetCurrentId = pl.id
                                showMergeDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Cập nhật Lượt xem & Ngày phát hành") },
                            leadingIcon = { Icon(Icons.Default.Sync, contentDescription = null) },
                            onClick = {
                                headerMenuExpanded = false
                                controller.enrichPlaylistMetadata(pl.id, quiet = false)
                            }
                        )
                        if (!pl.sourceUrl.isNullOrBlank() || pl.mergedSourceCount > 0) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (pl.mergedSourceCount > 1) "Đồng bộ lại ${pl.mergedSourceCount} nguồn gộp"
                                        else "Đồng bộ lại bài từ nguồn"
                                    )
                                },
                                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                onClick = {
                                    headerMenuExpanded = false
                                    controller.resyncPlaylist(pl)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                val srcCnt = pl.mergedSourceCount.coerceAtLeast(if (!pl.sourceUrl.isNullOrBlank()) 1 else 0)
                                Text("Quản lý nguồn đồng bộ ($srcCnt)")
                            },
                            leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                            onClick = {
                                headerMenuExpanded = false
                                showSyncSourcesDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Xóa playlist này", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                            onClick = {
                                headerMenuExpanded = false
                                controller.deletePlaylist(pl.id)
                            }
                        )
                    }
                }
            }

            // Compact single-line play buttons
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    modifier = Modifier.weight(1.15f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    onClick = { controller.playPlaylist(pl.id, smartShuffle = true) }
                ) {
                    Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Trộn ít nghe", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    modifier = Modifier.weight(0.85f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    onClick = { controller.playPlaylist(pl.id, smartShuffle = false) }
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("Thứ tự", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge)
                }
            }

            // Collapsible sub-header (Search bar + Sort options) with shared scroll reveal threshold;
            // Playlist title + 2 play buttons stay pinned above, exact original UI/layout/style preserved!
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .nestedScroll(detailHeaderController.nestedScrollConnection)
            ) {
                CollapsibleHeaderBox(controller = detailHeaderController) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Compact single-line filter input
                        OutlinedTextField(
                            value = filter,
                            onValueChange = { controller.updatePlaylistFilter(it) },
                            placeholder = { Text("Tìm bài hát, nghệ sĩ...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            trailingIcon = if (filter.isNotEmpty()) {
                                {
                                    IconButton(onClick = { controller.updatePlaylistFilter("") }) {
                                        Icon(Icons.Default.Close, contentDescription = "Xóa lọc", modifier = Modifier.size(18.dp))
                                    }
                                }
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                        )

                        // Sort bar: direction toggle + smart sort chips (tap active chip again to flip ASC/DESC)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = true,
                                onClick = { controller.toggleSortDirection() },
                                label = {
                                    Text(
                                        if (sortDir == SortDirection.ASC) "↑ Tăng" else "↓ Giảm",
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                            SortField.entries.forEach { field ->
                                val active = sortField == field
                                FilterChip(
                                    selected = active,
                                    onClick = { controller.selectSortField(field) },
                                    label = {
                                        val arrow = if (active) (if (sortDir == SortDirection.ASC) " ↑" else " ↓") else ""
                                        Text("${field.labelVi}$arrow", maxLines = 1, softWrap = false)
                                    }
                                )
                            }
                        }
                    }
                }

                if (isBusy || isEnriching) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LinearProgressIndicator(modifier = Modifier.weight(1f))
                        if (isEnriching) {
                            Text("Đang cập nhật View/Ngày...", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                LazyColumn(
                    state = detailListState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(tracks, key = { it.id }) { t ->
                        TrackRowItem(
                            track = t,
                            highlightSort = sortField,
                            onPlay = { controller.playNow(t, pl.id) },
                            onPlayNext = { controller.playNext(t, pl.id) },
                            onAddToEnd = { controller.addToEnd(t, pl.id) },
                            onAddToPlaylist = { pendingTrackForPlaylist = t },
                            onRemove = { controller.removeTrackFromPlaylist(pl.id, t.id) }
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, desc ->
                showCreateDialog = false
                controller.createPlaylist(name, desc)
            }
        )
    }

    if (showBatchDeleteConfirm) {
        val count = multiSelectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            icon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Xóa $count playlist đã chọn?") },
            text = {
                Text(
                    "Bạn có chắc muốn xóa $count playlist khỏi MUSEEK+? Thao tác này chỉ xóa trong ứng dụng và không ảnh hưởng playlist gốc trên YouTube.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    onClick = {
                        val toDelete = multiSelectedIds.toList()
                        showBatchDeleteConfirm = false
                        multiSelectMode = false
                        multiSelectedIds.clear()
                        controller.deletePlaylists(toDelete)
                    }
                ) {
                    Text("Xóa ($count)")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("Hủy") }
            }
        )
    }

    if (showImportDialog) {
        ImportLinkDialog(
            playlists = playlists,
            preselectedId = selectedPlaylist?.id,
            onDismiss = { showImportDialog = false },
            onConfirm = { url, targetId, customName ->
                showImportDialog = false
                controller.importUrl(url, targetId, customName)
            }
        )
    }

    if (showMergeDialog) {
        MergePlaylistsDialog(
            playlists = playlists,
            preselectedIds = mergePreselectedIds,
            currentPlaylistId = mergeTargetCurrentId,
            onDismiss = { showMergeDialog = false },
            onConfirm = { ids, name, dedupe, targetId ->
                showMergeDialog = false
                multiSelectMode = false
                multiSelectedIds.clear()
                controller.mergePlaylists(ids, name, dedupe, targetId)
            }
        )
    }

    if (showSyncSourcesDialog && selectedPlaylist != null) {
        SyncSourcesDialog(
            controller = controller,
            playlist = selectedPlaylist!!,
            onDismiss = { showSyncSourcesDialog = false }
        )
    }

    pendingTrackForPlaylist?.let { track ->
        SaveToPlaylistDialog(
            controller = controller,
            track = track,
            playlists = playlists,
            onDismiss = { pendingTrackForPlaylist = null }
        )
    }
}

@Composable
fun TrackRowItem(
    track: Track,
    highlightSort: SortField? = null,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToEnd: () -> Unit,
    onAddToPlaylist: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null
) {
    var menuExpanded by remember { mutableStateOf(false) }
    ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { onPlay() }) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AsyncImage(
                model = track.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.small),
                contentScale = ContentScale.Crop
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${track.artist} • ${formatDuration(track.durationSec)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val metaItems = buildList {
                    add("${track.userPlayCount} lượt nghe")
                    if (highlightSort == SortField.ADDED_AT && track.playlistAddedAt > 0L) {
                        add("Thêm ${formatAddedTimestamp(track.playlistAddedAt)}")
                    }
                    if (track.viewCount > 0) add("${formatCompactCount(track.viewCount)} xem")
                    val pubLbl = formatPublishedLabel(track.publishedAt, track.publishedTs)
                    if (pubLbl.isNotBlank()) add(pubLbl)
                }
                Text(
                    metaItems.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (highlightSort == SortField.VIEW_COUNT || highlightSort == SortField.PUBLISHED_TS || highlightSort == SortField.USER_PLAY_COUNT || highlightSort == SortField.ADDED_AT) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Tùy chọn")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(text = { Text("Phát ngay") }, onClick = { menuExpanded = false; onPlay() })
                    DropdownMenuItem(text = { Text("Phát ngay sau bài đang phát") }, onClick = { menuExpanded = false; onPlayNext() })
                    DropdownMenuItem(text = { Text("Thêm vào cuối hàng đợi") }, onClick = { menuExpanded = false; onAddToEnd() })
                    if (onAddToPlaylist != null) {
                        DropdownMenuItem(text = { Text("Lưu vào Playlist") }, onClick = { menuExpanded = false; onAddToPlaylist() })
                    }
                    if (onRemove != null) {
                        DropdownMenuItem(text = { Text("Xóa khỏi Playlist") }, onClick = { menuExpanded = false; onRemove() })
                    }
                }
            }
        }
    }
}

@Composable
private fun CreatePlaylistDialog(onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tạo Playlist Mới") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên Playlist") }, singleLine = true)
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Mô tả") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) onConfirm(name, desc) }) { Text("Tạo") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}

@Composable
private fun ImportLinkDialog(
    playlists: List<Playlist>,
    preselectedId: String?,
    onDismiss: () -> Unit,
    onConfirm: (String, String?, String?) -> Unit
) {
    var url by remember { mutableStateOf("") }
    var customName by remember { mutableStateOf("") }
    var targetId by remember { mutableStateOf(preselectedId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nhập Link Playlist / Bài hát") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Hỗ trợ YouTube (>5000 bài), YT Music, Spotify, Zing MP3, NCT.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Dán đường dẫn (URL)") }, singleLine = true)
                OutlinedTextField(value = customName, onValueChange = { customName = it }, label = { Text("Tên mới (tùy chọn)") }, singleLine = true)
                if (playlists.isNotEmpty()) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = targetId == null, onClick = { targetId = null }, label = { Text("Tạo mới", maxLines = 1, softWrap = false) })
                        playlists.forEach { pl ->
                            FilterChip(selected = targetId == pl.id, onClick = { targetId = pl.id }, label = { Text(pl.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (url.isNotBlank()) onConfirm(url, targetId, customName) }) { Text("Nhập") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } }
    )
}

@Composable
private fun MergePlaylistsDialog(
    playlists: List<Playlist>,
    preselectedIds: List<String>,
    currentPlaylistId: String?,
    onDismiss: () -> Unit,
    onConfirm: (List<String>, String, Boolean, String?) -> Unit
) {
    val selected = remember(preselectedIds) { mutableStateListOf<String>().apply { addAll(preselectedIds) } }
    var appendIntoCurrent by remember(currentPlaylistId) { mutableStateOf(currentPlaylistId != null) }
    var newName by remember { mutableStateOf("Playlist Tổng Hợp") }
    var dedupe by remember { mutableStateOf(true) }

    val currentPlName = playlists.firstOrNull { it.id == currentPlaylistId }?.name

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nối nhiều Playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (currentPlaylistId != null && currentPlName != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = appendIntoCurrent,
                            onClick = { appendIntoCurrent = true },
                            label = { Text("Gộp vào đây", maxLines = 1, softWrap = false) }
                        )
                        FilterChip(
                            selected = !appendIntoCurrent,
                            onClick = { appendIntoCurrent = false },
                            label = { Text("Tạo playlist mới", maxLines = 1, softWrap = false) }
                        )
                    }
                }
                if (playlists.size < 2) {
                    Text("Cần ít nhất 2 playlist để nối.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        playlists.forEach { pl ->
                            val isCurrentTarget = appendIntoCurrent && pl.id == currentPlaylistId
                            val checked = isCurrentTarget || selected.contains(pl.id)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isCurrentTarget) {
                                        if (selected.contains(pl.id)) selected.remove(pl.id) else selected.add(pl.id)
                                    }
                                    .padding(vertical = 2.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    enabled = !isCurrentTarget,
                                    onCheckedChange = {
                                        if (it) {
                                            if (!selected.contains(pl.id)) selected.add(pl.id)
                                        } else {
                                            selected.remove(pl.id)
                                        }
                                    }
                                )
                                Text(
                                    "${pl.name} (${pl.trackCount} bài)" + if (isCurrentTarget) " • Đích" else "",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                if (!appendIntoCurrent) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Tên playlist mới") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = dedupe, onCheckedChange = { dedupe = it })
                    Text("Loại bỏ bài trùng", maxLines = 1)
                }
            }
        },
        confirmButton = {
            val canConfirm = if (appendIntoCurrent && currentPlaylistId != null) {
                selected.any { it != currentPlaylistId }
            } else {
                selected.size >= 2
            }
            Button(
                enabled = canConfirm,
                onClick = {
                    val target = if (appendIntoCurrent) currentPlaylistId else null
                    val sources = if (target != null) selected.filter { it != target } else selected.toList()
                    onConfirm(sources, newName, dedupe, target)
                }
            ) {
                Text("Nối ngay", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } }
    )
}

fun formatDuration(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val r = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
}

fun formatCompactCount(count: Long): String = when {
    count >= 1_000_000_000L -> "%.1f T".format(count / 1_000_000_000.0)
    count >= 1_000_000L -> "%.1f Tr".format(count / 1_000_000.0)
    count >= 1_000L -> "%.1f N".format(count / 1_000.0)
    else -> count.toString()
}

fun formatAddedTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return try {
        val ms = if (epochMs < 1_000_000_000_000L) epochMs * 1000L else epochMs
        DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))
    } catch (_: Exception) {
        ""
    }
}

/**
 * Reusable Save-to-Playlist dialog that visually distinguishes playlists already containing [track]
 * (checkmark + "Đã có" badge, non-clickable to prevent duplicate insertion).
 */
@Composable
fun SaveToPlaylistDialog(
    controller: MuseekController,
    track: Track,
    playlists: List<Playlist>,
    onDismiss: () -> Unit
) {
    var containingIds by remember(track.id) { mutableStateOf<Set<String>>(emptySet()) }
    var loaded by remember(track.id) { mutableStateOf(false) }

    LaunchedEffect(track.id) {
        containingIds = controller.getPlaylistIdsContainingTrack(track.id)
        loaded = true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Thêm vào Playlist") },
        text = {
            if (playlists.isEmpty()) {
                Text("Hãy tạo ít nhất 1 playlist trong tab Thư viện trước.")
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!loaded) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(playlists, key = { it.id }) { pl ->
                            val alreadyIn = containingIds.contains(pl.id)
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (alreadyIn) {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !alreadyIn) {
                                        containingIds = containingIds + pl.id
                                        controller.addTrackToSavedPlaylist(pl.id, track)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = if (alreadyIn) Icons.Default.CheckCircle else Icons.Default.AddCircleOutline,
                                        contentDescription = if (alreadyIn) "Đã có trong playlist" else "Thêm vào playlist",
                                        tint = if (alreadyIn) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            pl.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (alreadyIn) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "${pl.trackCount} bài",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (alreadyIn) {
                                        Surface(
                                            shape = MaterialTheme.shapes.extraSmall,
                                            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                "Đã có",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng") } }
    )
}

/**
 * Dialog to inspect all remote sync sources attached to a playlist (including merged sources A, B, C),
 * add an extra source URL directly, remove a source, or force an immediate sync.
 */
@Composable
private fun SyncSourcesDialog(
    controller: MuseekController,
    playlist: Playlist,
    onDismiss: () -> Unit
) {
    var sources by remember(playlist.id) { mutableStateOf<List<MergedPlaylistSource>>(emptyList()) }
    var newSourceUrl by remember { mutableStateOf("") }
    var refreshNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(playlist.id, refreshNonce) {
        sources = controller.getSyncSourcesForPlaylist(playlist.id)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Link, contentDescription = null) },
        title = { Text("Nguồn đồng bộ (${sources.size})") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Khi đồng bộ \"${playlist.name}\", hệ thống sẽ tự động kéo bài hát mới từ toàn bộ danh sách nguồn bên dưới (kể cả khi playlist gốc đã bị xóa ngoài thư viện).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (sources.isEmpty()) {
                    Text("Chưa có link nguồn nào gắn vào playlist này.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(sources, key = { it.sourceUrl }) { src ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            src.sourceTitle.ifBlank { src.sourceType.uppercase() },
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            src.sourceUrl,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            controller.removeSyncSourceFromPlaylist(playlist.id, src.sourceUrl)
                                            refreshNonce++
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Gỡ nguồn", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = newSourceUrl,
                        onValueChange = { newSourceUrl = it },
                        placeholder = { Text("Dán thêm link playlist YouTube...", maxLines = 1) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        enabled = newSourceUrl.isNotBlank(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        onClick = {
                            val u = newSourceUrl.trim()
                            newSourceUrl = ""
                            controller.addSyncSourceToPlaylist(playlist.id, u)
                            refreshNonce++
                        }
                    ) { Text("Thêm", maxLines = 1, softWrap = false) }
                }
            }
        },
        confirmButton = {
            if (sources.isNotEmpty()) {
                Button(onClick = {
                    onDismiss()
                    controller.resyncPlaylist(playlist)
                }) { Text("Đồng bộ ngay") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        }
    )
}

fun formatPublishedLabel(publishedAt: String?, publishedTs: Long): String {
    if (!publishedAt.isNullOrBlank()) {
        if (Regex("^\\d{4}-\\d{2}-\\d{2}").containsMatchIn(publishedAt)) {
            val parts = publishedAt.take(10).split('-')
            if (parts.size == 3) return "${parts[2]}/${parts[1]}/${parts[0]}"
        }
        return publishedAt
    }
    if (publishedTs > 0L) {
        return try {
            val ms = if (publishedTs < 1_000_000_000_000L) publishedTs * 1000L else publishedTs
            DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))
        } catch (_: Exception) {
            ""
        }
    }
    return ""
}
