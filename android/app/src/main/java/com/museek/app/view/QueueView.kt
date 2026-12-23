package com.museek.app.view

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.museek.app.controller.MuseekController
import com.museek.app.model.QueueItem
import com.museek.app.model.QueueTier
import com.museek.app.model.Track

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QueueView(
    controller: MuseekController,
    onNavigateTab: (Int) -> Unit = {}
) {
    val userQueue by controller.userQueue.collectAsState()
    val systemQueue by controller.systemQueue.collectAsState()
    val userQueueRepeat by controller.userQueueRepeat.collectAsState()
    val playlists by controller.playlists.collectAsState()

    var saveDialogTier by remember { mutableStateOf<QueueTier?>(null) }
    var pendingTrackForPlaylist by remember { mutableStateOf<Track?>(null) }

    val userCurrentIdx = remember(userQueue) { userQueue.indexOfFirst { it.isCurrent } }
    val sysCurrentIdx = remember(systemQueue) { systemQueue.indexOfFirst { it.isCurrent } }

    val activeItem = remember(userQueue, systemQueue, userCurrentIdx, sysCurrentIdx) {
        when {
            userCurrentIdx >= 0 -> userQueue[userCurrentIdx]
            sysCurrentIdx >= 0 -> systemQueue[sysCurrentIdx]
            else -> null
        }
    }
    val activeIdxInTier = if (activeItem?.tier == QueueTier.USER) userCurrentIdx else sysCurrentIdx
    val activeTierSize = if (activeItem?.tier == QueueTier.USER) userQueue.size else systemQueue.size

    val userUpcomingItems = remember(userQueue, userCurrentIdx) {
        if (userCurrentIdx >= 0) userQueue.drop(userCurrentIdx + 1) else userQueue
    }
    val userPreviousItems = remember(userQueue, userCurrentIdx) {
        if (userCurrentIdx > 0) userQueue.take(userCurrentIdx) else emptyList()
    }
    val userIndexById = remember(userQueue) {
        HashMap<Long, Int>(userQueue.size).apply {
            userQueue.forEachIndexed { index, item -> put(item.queueId, index) }
        }
    }

    val sysUpcomingItems = remember(systemQueue, sysCurrentIdx) {
        if (sysCurrentIdx >= 0) systemQueue.drop(sysCurrentIdx + 1) else systemQueue
    }
    val sysPreviousItems = remember(systemQueue, sysCurrentIdx) {
        if (sysCurrentIdx > 0) systemQueue.take(sysCurrentIdx) else emptyList()
    }
    val sysIndexById = remember(systemQueue) {
        HashMap<Long, Int>(systemQueue.size).apply {
            systemQueue.forEachIndexed { index, item -> put(item.queueId, index) }
        }
    }

    val opaqueCanvas = MaterialTheme.colorScheme.background
    val isDarkCanvas = opaqueCanvas.luminance() < 0.5f
    val userHeaderOpaqueColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f).compositeOver(opaqueCanvas)
    val systemHeaderOpaqueColor = if (isDarkCanvas) {
        Color(0xFF263146)
    } else {
        Color(0xFFE1E8F5)
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        if (userQueue.isEmpty() && systemQueue.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("Hàng đợi phát đang trống", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Chọn phát 1 Playlist để tạo Hàng đợi hệ thống, hoặc nhấn dấu ⋮ ở bất kỳ bài hát nào → \"Phát ngay sau bài đang phát\" / \"Thêm vào cuối hàng đợi\" để thêm vào Hàng đợi người dùng.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onNavigateTab(0) }) { Text("Mở Thư viện", maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = { onNavigateTab(1) }) { Text("Tìm nhạc", maxLines = 1, softWrap = false) }
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                // =========================================================================
                // 1. ĐANG PHÁT (Luôn ở đầu danh sách)
                // =========================================================================
                if (activeItem != null) {
                    item(key = "hdr_now_playing") {
                        Text(
                            "ĐANG PHÁT",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                    item(key = "active_${activeItem.queueId}") {
                        QueueTrackRow(
                            item = activeItem,
                            indexInTier = activeIdxInTier,
                            tierSize = activeTierSize,
                            isCurrent = true,
                            isPlayed = false,
                            onSelect = { controller.selectQueueItem(activeItem) },
                            onMoveUp = {
                                if (activeIdxInTier > 0) {
                                    controller.moveQueueItemInTier(activeItem.tier, activeIdxInTier, activeIdxInTier - 1)
                                }
                            },
                            onMoveDown = {
                                if (activeIdxInTier in 0 until (activeTierSize - 1)) {
                                    controller.moveQueueItemInTier(activeItem.tier, activeIdxInTier, activeIdxInTier + 1)
                                }
                            },
                            onMoveToTop = { controller.moveQueueItemToTopInTier(activeItem.tier, activeItem.queueId) },
                            onAddToUserQueueTop = { controller.playNext(activeItem.track, activeItem.sourcePlaylistId) },
                            onAddToUserQueueEnd = { controller.addToEnd(activeItem.track, activeItem.sourcePlaylistId) },
                            onAddToPlaylist = { pendingTrackForPlaylist = activeItem.track },
                            onRemove = { controller.removeQueueItem(activeItem.queueId) }
                        )
                    }
                    if (userQueue.isNotEmpty() || systemQueue.isNotEmpty()) {
                        item(key = "now_playing_spacer") {
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }

                // =========================================================================
                // 2. HÀNG ĐỢI NGƯỜI DÙNG (Sticky Header với nền đục — tự đẩy đi khi chạm Hàng đợi hệ thống)
                // =========================================================================
                if (userQueue.isNotEmpty()) {
                    stickyHeader(key = "user_queue_header") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(2f)
                                .background(opaqueCanvas)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                )
                                .padding(top = 4.dp, bottom = 2.dp)
                        ) {
                            Surface(
                                color = userHeaderOpaqueColor,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.PlaylistPlay,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Text(
                                            "Hàng đợi người dùng",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Button(
                                            enabled = userQueue.size > 1,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                            onClick = { controller.shuffleUserQueue() }
                                        ) {
                                            Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Trộn", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                                        }
                                        if (userQueueRepeat) {
                                            Button(
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                                onClick = { controller.toggleUserQueueRepeat() }
                                            ) {
                                                Icon(Icons.Default.RepeatOn, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Đang lặp", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                                            }
                                        } else {
                                            OutlinedButton(
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                                onClick = { controller.toggleUserQueueRepeat() }
                                            ) {
                                                Icon(Icons.Default.Repeat, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Lặp lại", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                        FilledTonalButton(
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                            onClick = { saveDialogTier = QueueTier.USER }
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Lưu Playlist", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                                        }
                                        OutlinedButton(
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                            onClick = { controller.clearUserQueue() }
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(3.dp))
                                            Text("Xóa", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    items(userUpcomingItems, key = { "usr_up_${it.queueId}" }) { item ->
                        val idx = userIndexById[item.queueId] ?: -1
                        QueueTrackRow(
                            item = item,
                            indexInTier = idx,
                            tierSize = userQueue.size,
                            isCurrent = false,
                            isPlayed = false,
                            onSelect = { controller.promoteAndPlayQueueItem(item) },
                            onMoveUp = { if (idx > 0) controller.moveQueueItemInTier(QueueTier.USER, idx, idx - 1) },
                            onMoveDown = { if (idx in 0 until userQueue.lastIndex) controller.moveQueueItemInTier(QueueTier.USER, idx, idx + 1) },
                            onMoveToTop = { controller.moveQueueItemToTopInTier(QueueTier.USER, item.queueId) },
                            onAddToUserQueueTop = { controller.playNext(item.track, item.sourcePlaylistId) },
                            onAddToUserQueueEnd = { controller.addToEnd(item.track, item.sourcePlaylistId) },
                            onAddToPlaylist = { pendingTrackForPlaylist = item.track },
                            onRemove = { controller.removeQueueItem(item.queueId) }
                        )
                    }

                    items(userPreviousItems, key = { "usr_prev_${it.queueId}" }) { item ->
                        val idx = userIndexById[item.queueId] ?: -1
                        QueueTrackRow(
                            item = item,
                            indexInTier = idx,
                            tierSize = userQueue.size,
                            isCurrent = false,
                            isPlayed = true,
                            onSelect = { controller.promoteAndPlayQueueItem(item) },
                            onMoveUp = { if (idx > 0) controller.moveQueueItemInTier(QueueTier.USER, idx, idx - 1) },
                            onMoveDown = { if (idx in 0 until userQueue.lastIndex) controller.moveQueueItemInTier(QueueTier.USER, idx, idx + 1) },
                            onMoveToTop = { controller.moveQueueItemToTopInTier(QueueTier.USER, item.queueId) },
                            onAddToUserQueueTop = { controller.playNext(item.track, item.sourcePlaylistId) },
                            onAddToUserQueueEnd = { controller.addToEnd(item.track, item.sourcePlaylistId) },
                            onAddToPlaylist = { pendingTrackForPlaylist = item.track },
                            onRemove = { controller.removeQueueItem(item.queueId) }
                        )
                    }

                    if (systemQueue.isNotEmpty()) {
                        item(key = "tier_divider") {
                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }

                // =========================================================================
                // 3. HÀNG ĐỢI HỆ THỐNG ĐỀ XUẤT (Sticky Header với nền đục — ghim cố định khi cuộn trong khu vực)
                // =========================================================================
                if (systemQueue.isNotEmpty()) {
                    stickyHeader(key = "system_queue_header") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(2f)
                                .background(opaqueCanvas)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                )
                                .padding(top = 4.dp, bottom = 2.dp)
                        ) {
                            Surface(
                                color = systemHeaderOpaqueColor,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.QueueMusic,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            "Hàng đợi hệ thống đề xuất (${systemQueue.size} bài)",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            enabled = systemQueue.size > 1,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            onClick = { controller.shuffleSystemQueue() }
                                        ) {
                                            Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Trộn ít nghe", maxLines = 1, softWrap = false)
                                        }
                                        FilledTonalButton(
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            onClick = { saveDialogTier = QueueTier.SYSTEM }
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Lưu Playlist", maxLines = 1, softWrap = false)
                                        }
                                        OutlinedButton(
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            onClick = { controller.clearSystemQueue() }
                                        ) {
                                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Xóa hết", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (sysUpcomingItems.isNotEmpty()) {
                        item(key = "sys_hdr_next") {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (userQueue.isNotEmpty()) {
                                    "Sẽ phát sau hàng đợi người dùng"
                                } else {
                                    "Phát tiếp theo"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        items(sysUpcomingItems, key = { "sys_up_${it.queueId}" }) { item ->
                            val actualIdx = sysIndexById[item.queueId] ?: -1
                            QueueTrackRow(
                                item = item,
                                indexInTier = actualIdx,
                                tierSize = systemQueue.size,
                                isCurrent = false,
                                isPlayed = false,
                                onSelect = { controller.promoteAndPlayQueueItem(item) },
                                onMoveUp = { if (actualIdx > 0) controller.moveQueueItemInTier(QueueTier.SYSTEM, actualIdx, actualIdx - 1) },
                                onMoveDown = { if (actualIdx in 0 until systemQueue.lastIndex) controller.moveQueueItemInTier(QueueTier.SYSTEM, actualIdx, actualIdx + 1) },
                                onMoveToTop = { controller.moveQueueItemToTopInTier(QueueTier.SYSTEM, item.queueId) },
                                onAddToUserQueueTop = { controller.playNext(item.track, item.sourcePlaylistId) },
                                onAddToUserQueueEnd = { controller.addToEnd(item.track, item.sourcePlaylistId) },
                                onAddToPlaylist = { pendingTrackForPlaylist = item.track },
                                onRemove = { controller.removeQueueItem(item.queueId) }
                            )
                        }
                    }

                    if (sysPreviousItems.isNotEmpty()) {
                        item(key = "sys_hdr_prev") {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Đã phát trước đó",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        items(sysPreviousItems, key = { "sys_prev_${it.queueId}" }) { item ->
                            val actualIdx = sysIndexById[item.queueId] ?: -1
                            QueueTrackRow(
                                item = item,
                                indexInTier = actualIdx,
                                tierSize = systemQueue.size,
                                isCurrent = false,
                                isPlayed = true,
                                onSelect = { controller.promoteAndPlayQueueItem(item) },
                                onMoveUp = { if (actualIdx > 0) controller.moveQueueItemInTier(QueueTier.SYSTEM, actualIdx, actualIdx - 1) },
                                onMoveDown = { if (actualIdx in 0 until systemQueue.lastIndex) controller.moveQueueItemInTier(QueueTier.SYSTEM, actualIdx, actualIdx + 1) },
                                onMoveToTop = { controller.moveQueueItemToTopInTier(QueueTier.SYSTEM, item.queueId) },
                                onAddToUserQueueTop = { controller.playNext(item.track, item.sourcePlaylistId) },
                                onAddToUserQueueEnd = { controller.addToEnd(item.track, item.sourcePlaylistId) },
                                onAddToPlaylist = { pendingTrackForPlaylist = item.track },
                                onRemove = { controller.removeQueueItem(item.queueId) }
                            )
                        }
                    }
                }
            }
        }
    }

    saveDialogTier?.let { tier ->
        val defaultTitle = if (tier == QueueTier.USER) "Hàng đợi ưu tiên đã lưu" else "Hàng đợi hệ thống đã lưu"
        var name by remember(tier) { mutableStateOf(defaultTitle) }
        AlertDialog(
            onDismissRequest = { saveDialogTier = null },
            title = {
                Text(
                    if (tier == QueueTier.USER) "Lưu Hàng đợi người dùng thành Playlist"
                    else "Lưu Hàng đợi hệ thống thành Playlist"
                )
            },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Tên Playlist") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (tier == QueueTier.USER) {
                        controller.saveUserQueueAsPlaylist(name)
                    } else {
                        controller.saveSystemQueueAsPlaylist(name)
                    }
                    saveDialogTier = null
                }) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = { saveDialogTier = null }) { Text("Hủy") }
            }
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
private fun CompactQueueMenuItem(
    icon: ImageVector,
    label: String,
    isDestructive: Boolean = false,
    onClick: () -> Unit
) {
    val textColor = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val iconColor = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(17.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun QueueTrackRow(
    item: QueueItem,
    indexInTier: Int,
    tierSize: Int,
    isCurrent: Boolean,
    isPlayed: Boolean,
    onSelect: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMoveToTop: () -> Unit,
    onAddToUserQueueTop: () -> Unit,
    onAddToUserQueueEnd: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onRemove: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val containerColor = if (isCurrent) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(containerColor = containerColor),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isPlayed) 0.72f else 1f)
            .clickable { onSelect() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AsyncImage(
                model = item.track.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier.size(42.dp).clip(MaterialTheme.shapes.small),
                contentScale = ContentScale.Crop
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    item.track.title,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${item.track.artist} • ${item.track.userPlayCount} lượt",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onMoveUp, enabled = indexInTier > 0, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Lên", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onMoveDown, enabled = indexInTier in 0 until (tierSize - 1), modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Xuống", modifier = Modifier.size(20.dp))
            }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "Tùy chọn",
                        modifier = Modifier.size(19.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (item.tier == QueueTier.USER) {
                        CompactQueueMenuItem(
                            icon = Icons.Default.VerticalAlignTop,
                            label = "Đưa lên đầu hàng đợi",
                            onClick = {
                                menuExpanded = false
                                onMoveToTop()
                            }
                        )
                        CompactQueueMenuItem(
                            icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                            label = "Thêm vào playlist",
                            onClick = {
                                menuExpanded = false
                                onAddToPlaylist()
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp), thickness = 0.5.dp)
                        CompactQueueMenuItem(
                            icon = Icons.Default.DeleteOutline,
                            label = "Xóa khỏi hàng đợi",
                            isDestructive = true,
                            onClick = {
                                menuExpanded = false
                                onRemove()
                            }
                        )
                    } else {
                        CompactQueueMenuItem(
                            icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                            label = "Thêm vào đầu hàng đợi người dùng",
                            onClick = {
                                menuExpanded = false
                                onAddToUserQueueTop()
                            }
                        )
                        CompactQueueMenuItem(
                            icon = Icons.AutoMirrored.Filled.QueueMusic,
                            label = "Thêm vào cuối hàng đợi người dùng",
                            onClick = {
                                menuExpanded = false
                                onAddToUserQueueEnd()
                            }
                        )
                        CompactQueueMenuItem(
                            icon = Icons.Default.VerticalAlignTop,
                            label = "Đưa lên đầu hàng đợi hệ thống",
                            onClick = {
                                menuExpanded = false
                                onMoveToTop()
                            }
                        )
                        CompactQueueMenuItem(
                            icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                            label = "Thêm vào playlist",
                            onClick = {
                                menuExpanded = false
                                onAddToPlaylist()
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp), thickness = 0.5.dp)
                        CompactQueueMenuItem(
                            icon = Icons.Default.DeleteOutline,
                            label = "Xóa khỏi hàng đợi",
                            isDestructive = true,
                            onClick = {
                                menuExpanded = false
                                onRemove()
                            }
                        )
                    }
                }
            }
        }
    }
}
