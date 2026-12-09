package com.museek.app.view

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.museek.app.controller.MuseekController
import com.museek.app.model.QueueItem

@Composable
fun QueueView(
    controller: MuseekController,
    onNavigateTab: (Int) -> Unit = {}
) {
    val queue by controller.queue.collectAsState()
    var showSaveDialog by remember { mutableStateOf(false) }

    val currentIdx = remember(queue) { queue.indexOfFirst { it.isCurrent } }
    val currentItem = if (currentIdx >= 0) queue[currentIdx] else null
    val upcomingItems = remember(queue, currentIdx) {
        if (currentIdx >= 0) queue.drop(currentIdx + 1) else queue
    }
    val previousItems = remember(queue, currentIdx) {
        if (currentIdx > 0) queue.take(currentIdx) else emptyList()
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        // Clear concise explanation card
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(
                    "Danh sách phát tạm thời: chèn bài phát tiếp, sắp xếp lại hoặc trộn bài mà không làm thay đổi Playlist gốc.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Compact single-line scrollable actions (zero vertical inflation)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                enabled = queue.size > 1,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                onClick = { controller.shuffleQueue() }
            ) {
                Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Trộn ít nghe", maxLines = 1, softWrap = false)
            }
            FilledTonalButton(
                enabled = queue.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                onClick = { showSaveDialog = true }
            ) {
                Icon(Icons.Default.PlaylistAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Lưu Playlist", maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                enabled = queue.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                onClick = { controller.clearQueue() }
            ) {
                Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Xóa hết", maxLines = 1, softWrap = false)
            }
        }

        Spacer(Modifier.height(10.dp))

        if (queue.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Hàng đợi phát đang trống", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Chọn phát 1 Playlist hoặc nhấn dấu ⋮ ở bất kỳ bài hát nào → \"Phát ngay sau bài đang phát\" / \"Thêm vào cuối hàng đợi\".",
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
                if (currentItem != null) {
                    item(key = "hdr_now") {
                        Text(
                            "ĐANG PHÁT",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    item(key = "cur_${currentItem.queueId}") {
                        QueueTrackRow(
                            item = currentItem,
                            indexInQueue = currentIdx,
                            totalSize = queue.size,
                            isCurrent = true,
                            isPlayed = false,
                            onSelect = { controller.selectQueueItem(currentItem) },
                            onMoveUp = { if (currentIdx > 0) controller.moveQueueItem(currentIdx, currentIdx - 1) },
                            onMoveDown = { if (currentIdx < queue.lastIndex) controller.moveQueueItem(currentIdx, currentIdx + 1) },
                            onRemove = { controller.removeQueueItem(currentItem.queueId) }
                        )
                    }
                }

                if (upcomingItems.isNotEmpty()) {
                    item(key = "hdr_next") {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "PHÁT TIẾP THEO (${upcomingItems.size} bài)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    items(upcomingItems, key = { "up_${it.queueId}" }) { item ->
                        val actualIdx = queue.indexOfFirst { it.queueId == item.queueId }
                        QueueTrackRow(
                            item = item,
                            indexInQueue = actualIdx,
                            totalSize = queue.size,
                            isCurrent = false,
                            isPlayed = false,
                            onSelect = { controller.selectQueueItem(item) },
                            onMoveUp = { if (actualIdx > 0) controller.moveQueueItem(actualIdx, actualIdx - 1) },
                            onMoveDown = { if (actualIdx in 0 until queue.lastIndex) controller.moveQueueItem(actualIdx, actualIdx + 1) },
                            onRemove = { controller.removeQueueItem(item.queueId) }
                        )
                    }
                }

                if (previousItems.isNotEmpty()) {
                    item(key = "hdr_prev") {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "ĐÃ PHÁT TRƯỚC ĐÓ (${previousItems.size} bài)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    items(previousItems, key = { "prev_${it.queueId}" }) { item ->
                        val actualIdx = queue.indexOfFirst { it.queueId == item.queueId }
                        QueueTrackRow(
                            item = item,
                            indexInQueue = actualIdx,
                            totalSize = queue.size,
                            isCurrent = false,
                            isPlayed = true,
                            onSelect = { controller.selectQueueItem(item) },
                            onMoveUp = { if (actualIdx > 0) controller.moveQueueItem(actualIdx, actualIdx - 1) },
                            onMoveDown = { if (actualIdx in 0 until queue.lastIndex) controller.moveQueueItem(actualIdx, actualIdx + 1) },
                            onRemove = { controller.removeQueueItem(item.queueId) }
                        )
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        var name by remember { mutableStateOf("Hàng đợi đã lưu") }
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Lưu hàng đợi thành Playlist") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên Playlist") }, singleLine = true) },
            confirmButton = {
                Button(onClick = {
                    controller.saveQueueAsPlaylist(name)
                    showSaveDialog = false
                }) { Text("Lưu") }
            },
            dismissButton = { TextButton(onClick = { showSaveDialog = false }) { Text("Hủy") } }
        )
    }
}

@Composable
private fun QueueTrackRow(
    item: QueueItem,
    indexInQueue: Int,
    totalSize: Int,
    isCurrent: Boolean,
    isPlayed: Boolean,
    onSelect: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onMoveUp, enabled = indexInQueue > 0, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Lên", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onMoveDown, enabled = indexInQueue in 0 until (totalSize - 1), modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Xuống", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Xóa", modifier = Modifier.size(18.dp))
            }
        }
    }
}
