package com.museek.app.view

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.museek.app.controller.MuseekController
import com.museek.app.model.AppUpdateUiState
import com.museek.app.model.RepeatMode
import com.museek.app.model.SleepTimerState
import com.museek.app.model.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(controller: MuseekController) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showFullPlayer by remember { mutableStateOf(false) }
    var showFullscreenMv by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }

    val playback by controller.playback.collectAsState()
    val sleepTimer by controller.sleepTimer.collectAsState()
    val themeMode by controller.themeMode.collectAsState()
    val isAutoSyncing by controller.isAutoSyncing.collectAsState()
    val updateState by controller.updateState.collectAsState()
    val toastMsg by controller.toastMessage.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(toastMsg) {
        val msg = toastMsg
        if (!msg.isNullOrBlank()) {
            snackbarHostState.currentSnackbarData?.dismiss()
            try {
                snackbarHostState.showSnackbar(
                    message = msg,
                    duration = SnackbarDuration.Short
                )
            } finally {
                controller.clearToast(msg)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) { data ->
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.95f),
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                            shadowElevation = 4.dp
                        ) {
                            Text(
                                text = data.visuals.message,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when (selectedTab) {
                                0 -> "MUSEEK+ • Thư viện"
                                1 -> "Tìm kiếm"
                                2 -> "Hàng đợi"
                                else -> "Tài khoản & Cài đặt"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        if (isAutoSyncing) {
                            Box(
                                modifier = Modifier.padding(end = 4.dp).size(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        IconButton(onClick = { showSleepTimerDialog = true }) {
                            Icon(
                                Icons.Default.Timer,
                                contentDescription = "Hẹn giờ tắt",
                                tint = if (sleepTimer.active) MaterialTheme.colorScheme.primary else LocalContentColor.current
                            )
                        }
                        IconButton(onClick = {
                            val next = when (themeMode) {
                                ThemeMode.DARK -> ThemeMode.LIGHT
                                ThemeMode.LIGHT -> ThemeMode.SYSTEM
                                ThemeMode.SYSTEM -> ThemeMode.DARK
                            }
                            controller.setThemeMode(next)
                        }) {
                            Icon(
                                if (themeMode == ThemeMode.DARK) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = "Chuyển giao diện"
                            )
                        }
                    }
                )
            },
            bottomBar = {
                Column {
                    playback.currentTrack?.let { cur ->
                        Surface(
                            tonalElevation = 4.dp,
                            modifier = Modifier.fillMaxWidth().clickable { showFullPlayer = true }
                        ) {
                            Column {
                                val progress = if (playback.durationMs > 0) {
                                    (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
                                } else 0f
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(3.dp))
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    AsyncImage(
                                        model = cur.thumbnailUrl,
                                        contentDescription = null,
                                        modifier = Modifier.size(44.dp).clip(MaterialTheme.shapes.small),
                                        contentScale = ContentScale.Crop
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(cur.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val timerSuffix = if (sleepTimer.active) {
                                            " • ⏱ " + if (sleepTimer.endOfTrack) "Hết bài" else formatDuration(sleepTimer.remainingSec)
                                        } else ""
                                        val subtitle = playback.statusMessage ?: (
                                            "${cur.artist} • ${cur.userPlayCount} lượt" +
                                                (if (playback.completedFullBar) " • YT 100%" else if (playback.ytSynced) " • YT" else "") +
                                                timerSuffix
                                            )
                                        Text(
                                            subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (playback.statusMessage != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (playback.hasVideoStream) {
                                        IconButton(
                                            onClick = {
                                                controller.setVideoMode(true)
                                                showFullPlayer = true
                                            },
                                            modifier = Modifier.size(38.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.OndemandVideo,
                                                contentDescription = "Xem MV",
                                                tint = if (playback.isVideoMode) MaterialTheme.colorScheme.primary else LocalContentColor.current
                                            )
                                        }
                                    }
                                    IconButton(onClick = { controller.togglePlayPause() }, modifier = Modifier.size(38.dp)) {
                                        Icon(
                                            if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = "Phát hoặc tạm dừng"
                                        )
                                    }
                                    IconButton(onClick = { controller.nextTrack() }, modifier = Modifier.size(38.dp)) {
                                        Icon(Icons.Default.SkipNext, contentDescription = "Bài tiếp")
                                    }
                                }
                            }
                        }
                    }

                    NavigationBar {
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            icon = { Icon(Icons.Default.LibraryMusic, contentDescription = null) },
                            label = { Text("Thư viện", maxLines = 1, softWrap = false) }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Icon(Icons.Default.Search, contentDescription = null) },
                            label = { Text("Tìm kiếm", maxLines = 1, softWrap = false) }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
                            label = { Text("Hàng đợi", maxLines = 1, softWrap = false) }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 3,
                            onClick = { selectedTab = 3 },
                            icon = { Icon(Icons.Default.ManageAccounts, contentDescription = null) },
                            label = { Text("Tài khoản", maxLines = 1, softWrap = false) }
                        )
                    }
                }
            }
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                when (selectedTab) {
                    0 -> LibraryView(controller)
                    1 -> SearchView(controller)
                    2 -> QueueView(controller = controller, onNavigateTab = { selectedTab = it })
                    else -> AccountsAndSettingsView(controller)
                }
            }
        }

        // Full-bleed Cinepvq-inspired Landscape MV Player directly in MainActivity Window (NOT Dialog)
        if (showFullscreenMv && playback.currentTrack != null) {
            FullscreenMvPlayer(
                controller = controller,
                onExitFullscreen = {
                    showFullscreenMv = false
                    showFullPlayer = true
                },
                onOpenSleepTimer = { showSleepTimerDialog = true },
                onOpenQualityPicker = { showQualityDialog = true },
                onOpenSpeedPicker = { showSpeedDialog = true }
            )
        }
    }

    if (showFullPlayer && playback.currentTrack != null && !showFullscreenMv) {
        val cur = playback.currentTrack!!
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            sheetState = sheetState,
            onDismissRequest = { showFullPlayer = false }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Clean 3-tab bar: Âm thanh | MV | Tốc độ phát (Quality lives inside MV; Sleep Timer lives outside)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = !playback.isVideoMode,
                        onClick = { controller.setVideoMode(false) },
                        leadingIcon = { Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Âm thanh", maxLines = 1, softWrap = false) }
                    )
                    FilterChip(
                        selected = playback.isVideoMode,
                        enabled = playback.hasVideoStream,
                        onClick = { controller.setVideoMode(true) },
                        leadingIcon = { Icon(Icons.Default.OndemandVideo, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("MV", maxLines = 1, softWrap = false) }
                    )
                    FilterChip(
                        selected = playback.playbackSpeed != 1.0f,
                        onClick = { showSpeedDialog = true },
                        leadingIcon = { Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(formatPlaybackSpeed(playback.playbackSpeed), maxLines = 1, softWrap = false) }
                    )
                }

                if (playback.isVideoMode && playback.hasVideoStream) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black)
                    ) {
                        MvTextureViewSurface(
                            controller = controller,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (playback.isBuffering) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(34.dp).align(Alignment.Center)
                            )
                        }
                        // Quality picker pill inside the MV player viewport
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color.Black.copy(alpha = 0.62f),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .clickable { showQualityDialog = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.HighQuality, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Text(
                                    playback.videoQualityLabel ?: "Tối đa",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        FilledTonalIconButton(
                            onClick = {
                                showFullPlayer = false
                                showFullscreenMv = true
                            },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(38.dp)
                        ) {
                            Icon(Icons.Default.Fullscreen, contentDescription = "Phóng to quay ngang")
                        }
                    }
                } else {
                    AsyncImage(
                        model = cur.thumbnailUrl,
                        contentDescription = null,
                        modifier = Modifier.size(200.dp).clip(MaterialTheme.shapes.large),
                        contentScale = ContentScale.Crop
                    )
                }

                Text(
                    cur.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val metaParts = buildList {
                    add(cur.artist)
                    add("Đã nghe ${cur.userPlayCount} lần")
                    if (cur.viewCount > 0) add("${formatCompactCount(cur.viewCount)} lượt xem")
                }
                Text(
                    metaParts.joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                playback.statusMessage?.let { status ->
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (playback.completedFullBar) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Text(
                        when {
                            playback.completedFullBar -> "YT History • Full Red Bar 100%"
                            playback.ytSynced -> "Đang đồng bộ YouTube History..."
                            else -> "Chế độ cục bộ (Đăng nhập YT để tính view)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val durMs = playback.durationMs.coerceAtLeast(1L)
                Slider(
                    value = playback.positionMs.toFloat().coerceIn(0f, durMs.toFloat()),
                    onValueChange = { controller.seekTo(it.toLong()) },
                    valueRange = 0f..durMs.toFloat()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatDuration((playback.positionMs / 1000L).toInt()), style = MaterialTheme.typography.bodySmall)
                    Text(formatDuration((durMs / 1000L).toInt()), style = MaterialTheme.typography.bodySmall)
                }

                // Playback controls with glowing active dot indicators for Shuffle & Repeat-1
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PlayerToggleIconButton(
                        active = playback.smartShuffleEnabled,
                        onClick = { controller.shuffleQueue() }
                    ) { tint ->
                        Icon(Icons.Default.Shuffle, contentDescription = "Tạo bản xáo trộn mới", tint = tint)
                    }
                    IconButton(onClick = { controller.prevTrack() }) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Trước", modifier = Modifier.size(32.dp))
                    }
                    FilledIconButton(
                        onClick = { controller.togglePlayPause() },
                        modifier = Modifier.size(60.dp)
                    ) {
                        Icon(
                            if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Phát / Tạm dừng",
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    IconButton(onClick = { controller.nextTrack() }) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Tiếp", modifier = Modifier.size(32.dp))
                    }
                    PlayerToggleIconButton(
                        active = playback.repeatMode == RepeatMode.ONE,
                        onClick = { controller.cycleRepeatMode() }
                    ) { tint ->
                        Icon(
                            if (playback.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                            contentDescription = "Lặp lại bài đang phát",
                            tint = tint
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showSleepTimerDialog) {
        SleepTimerDialog(
            state = sleepTimer,
            onDismiss = { showSleepTimerDialog = false },
            onSelectMinutes = { mins ->
                showSleepTimerDialog = false
                controller.setSleepTimerMinutes(mins)
            },
            onSelectEndOfTrack = {
                showSleepTimerDialog = false
                controller.setSleepTimerEndOfTrack()
            },
            onCancelTimer = {
                showSleepTimerDialog = false
                controller.cancelSleepTimer()
            }
        )
    }

    if (showQualityDialog) {
        VideoQualityDialog(
            qualities = playback.availableVideoQualities,
            selectedPref = playback.selectedVideoQualityPref,
            activeLabel = playback.videoQualityLabel,
            onDismiss = { showQualityDialog = false },
            onSelect = { pref ->
                showQualityDialog = false
                controller.selectVideoQuality(pref)
            }
        )
    }

    if (showSpeedDialog) {
        PlaybackSpeedDialog(
            currentSpeed = playback.playbackSpeed,
            onDismiss = { showSpeedDialog = false },
            onSelect = { spd ->
                controller.setPlaybackSpeed(spd)
            }
        )
    }

    if (updateState.showUpdateDialog && updateState.availableUpdate != null) {
        AppUpdateDialog(
            state = updateState,
            onUpdateNow = { controller.startDownloadAndInstallUpdate() },
            onOpenGitHub = { controller.openUpdateReleasePage() },
            onDismiss = { controller.dismissUpdateDialog() }
        )
    }
}

@Composable
private fun AppUpdateDialog(
    state: AppUpdateUiState,
    onUpdateNow: () -> Unit,
    onOpenGitHub: () -> Unit,
    onDismiss: () -> Unit
) {
    val info = state.availableUpdate ?: return
    val sizeText = if (info.apkSizeBytes > 0L) {
        String.format(java.util.Locale.US, "%.1f MB", info.apkSizeBytes / (1024.0 * 1024.0))
    } else null

    AlertDialog(
        onDismissRequest = { if (!state.isDownloading) onDismiss() },
        icon = { Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Có bản cập nhật mới!") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "v${info.currentVersion}  →  v${info.latestVersion}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        if (sizeText != null) {
                            Text(
                                sizeText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                if (info.releaseName.isNotBlank()) {
                    Text(
                        info.releaseName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Text(
                    info.releaseNotes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (state.isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val pctText = if (state.downloadProgress >= 0f) {
                            "Đang tải bản cập nhật... ${(state.downloadProgress * 100f).toInt()}%"
                        } else {
                            "Đang tải bản cập nhật..."
                        }
                        Text(
                            pctText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (state.downloadProgress >= 0f) {
                            LinearProgressIndicator(
                                progress = { state.downloadProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                if (!state.errorMessage.isNullOrBlank()) {
                    Text(
                        state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !state.isDownloading,
                onClick = onUpdateNow
            ) {
                Text(if (state.isDownloading) "Đang tải..." else "Cập nhật ngay", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    enabled = !state.isDownloading,
                    onClick = onOpenGitHub
                ) {
                    Text("GitHub", maxLines = 1, softWrap = false)
                }
                TextButton(
                    enabled = !state.isDownloading,
                    onClick = onDismiss
                ) {
                    Text("Để sau", maxLines = 1, softWrap = false)
                }
            }
        }
    )
}

fun formatPlaybackSpeed(speed: Float): String {
    val rounded = (kotlin.math.round(speed * 100f) / 100f)
    return if (rounded == rounded.toInt().toFloat()) {
        "${rounded.toInt()}x"
    } else {
        "${"%.2f".format(java.util.Locale.US, rounded).trimEnd('0').trimEnd('.')}x"
    }
}

@Composable
private fun PlaybackSpeedDialog(
    currentSpeed: Float,
    onDismiss: () -> Unit,
    onSelect: (Float) -> Unit
) {
    val presets = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    var sliderSpeed by remember(currentSpeed) { mutableFloatStateOf(currentSpeed.coerceIn(0.25f, 2.5f)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Speed, contentDescription = null) },
        title = { Text("Tốc độ phát") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Hiện tại: ${formatPlaybackSpeed(sliderSpeed)}" + if (kotlin.math.abs(sliderSpeed - 1.0f) < 0.01f) " (Chuẩn)" else "",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Slider(
                    value = sliderSpeed,
                    onValueChange = { raw ->
                        val snapped = (kotlin.math.round(raw * 20f) / 20f).coerceIn(0.25f, 2.5f)
                        sliderSpeed = snapped
                    },
                    onValueChangeFinished = { onSelect(sliderSpeed) },
                    valueRange = 0.25f..2.5f
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { preset ->
                        val active = kotlin.math.abs(currentSpeed - preset) < 0.02f
                        FilterChip(
                            selected = active,
                            onClick = {
                                sliderSpeed = preset
                                onSelect(preset)
                                onDismiss()
                            },
                            label = { Text(formatPlaybackSpeed(preset), maxLines = 1, softWrap = false) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (kotlin.math.abs(currentSpeed - 1.0f) >= 0.02f) {
                TextButton(onClick = {
                    onSelect(1.0f)
                    onDismiss()
                }) { Text("Mặc định 1x") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        }
    )
}

@Composable
private fun VideoQualityDialog(
    qualities: List<com.museek.app.model.VideoQualityOption>,
    selectedPref: String,
    activeLabel: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    val maxLabel = qualities.firstOrNull()?.label ?: activeLabel ?: "Cao nhất"
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.HighQuality, contentDescription = null) },
        title = { Text("Chọn độ phân giải MV") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect("max") }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                ) {
                    RadioButton(selected = selectedPref == "max", onClick = { onSelect("max") })
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tối đa ($maxLabel)", fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("Tự động phát ở độ phân giải cao nhất của MV", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
                qualities.forEach { q ->
                    val prefKey = "${q.height}p"
                    val isSelected = selectedPref.equals(prefKey, ignoreCase = true)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(prefKey) }
                            .padding(vertical = 6.dp, horizontal = 4.dp)
                    ) {
                        RadioButton(selected = isSelected, onClick = { onSelect(prefKey) })
                        Text(
                            q.label,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.weight(1f)
                        )
                        if (activeLabel == q.label) {
                            Text("Đang phát", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        }
    )
}

@Composable
private fun SleepTimerDialog(
    state: SleepTimerState,
    onDismiss: () -> Unit,
    onSelectMinutes: (Int) -> Unit,
    onSelectEndOfTrack: () -> Unit,
    onCancelTimer: () -> Unit
) {
    var customMinText by remember { mutableStateOf("") }
    val presets = listOf(5, 15, 30, 45, 60)

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Timer, contentDescription = null) },
        title = { Text("Hẹn giờ tắt nhạc") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.active) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (state.endOfTrack) "Đang bật: Dừng sau khi hết bài hiện tại"
                            else "Đang đếm ngược: còn ${formatDuration(state.remainingSec)}",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { m ->
                        FilledTonalButton(
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            onClick = { onSelectMinutes(m) }
                        ) {
                            Text("${m}p", maxLines = 1, softWrap = false)
                        }
                    }
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onSelectEndOfTrack
                ) {
                    Text("Dừng sau khi hết bài hiện tại", maxLines = 1, softWrap = false)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customMinText,
                        onValueChange = { s -> customMinText = s.filter { it.isDigit() }.take(3) },
                        label = { Text("Tùy chỉnh (phút)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        enabled = (customMinText.toIntOrNull() ?: 0) > 0,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        onClick = {
                            val m = customMinText.toIntOrNull() ?: return@Button
                            if (m > 0) onSelectMinutes(m)
                        }
                    ) {
                        Text("Đặt", maxLines = 1, softWrap = false)
                    }
                }
            }
        },
        confirmButton = {
            if (state.active) {
                TextButton(onClick = onCancelTimer) { Text("Hủy hẹn giờ", color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        }
    )
}
