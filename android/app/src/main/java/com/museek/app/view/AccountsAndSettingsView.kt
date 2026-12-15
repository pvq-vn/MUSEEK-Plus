package com.museek.app.view

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import com.museek.app.controller.MuseekController
import com.museek.app.model.ShuffleMode
import com.museek.app.model.ThemeMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun AccountsAndSettingsView(controller: MuseekController) {
    val accounts by controller.accounts.collectAsState()
    val history by controller.history.collectAsState()
    val themeMode by controller.themeMode.collectAsState()
    val shuffleMode by controller.shuffleMode.collectAsState()
    val ytThreshold by controller.ytThreshold.collectAsState()
    val playCountSec by controller.playCountSec.collectAsState()
    val backendUrl by controller.backendUrl.collectAsState()
    val dbStats by controller.dbStats.collectAsState()
    val isBusy by controller.isBusy.collectAsState()
    val syncProgress by controller.syncProgress.collectAsState()
    val updateState by controller.updateState.collectAsState()

    var webLoginPlatform by remember { mutableStateOf<String?>(null) }
    var urlText by remember(backendUrl) { mutableStateOf(backendUrl) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var ignoringBatteryOpt by remember {
        mutableStateOf(
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true
        )
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ignoringBatteryOpt = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                    ?.isIgnoringBatteryOptimizations(context.packageName) == true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (webLoginPlatform != null) {
        WebViewPlatformLogin(
            platform = webLoginPlatform!!,
            onCaptured = { cookie ->
                val p = webLoginPlatform!!
                webLoginPlatform = null
                controller.saveAccount(p, "${p.uppercase()} (WebView)", cookie, null)
            },
            onCancel = { webLoginPlatform = null }
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Local SQLite status summary
        item {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                    Text(
                        "CSDL SQLite trên máy: ${dbStats.playlistCount} playlist • ${dbStats.trackCount} bài hát • ${dbStats.totalPlays} lượt nghe",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        item {
            Text(
                "Tài khoản nền tảng",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Đăng nhập để tự động nhập playlist, tính View và chốt vạch đỏ 100% trên YouTube.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (syncProgress.isRunning) {
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Đang đồng bộ ${syncProgress.platform.uppercase()}: ${syncProgress.completedPlaylists}/${syncProgress.totalPlaylists}",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${syncProgress.currentName} • ${syncProgress.totalTracks} bài hát",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        items(accounts, key = { it.platform }) { acc ->
            val connected = acc.status == "connected"
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(acc.platform.uppercase(), fontWeight = FontWeight.Bold, maxLines = 1)
                            Text(
                                if (connected) "Đã kết nối: ${acc.displayName ?: acc.platform}" else "Chưa đăng nhập",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (connected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!connected) {
                            Button(
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                onClick = { webLoginPlatform = acc.platform }
                            ) {
                                Text("Đăng nhập", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    if (connected) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (acc.platform == "youtube" || acc.platform == "spotify") {
                                FilledTonalButton(
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    onClick = { controller.syncAccountPlaylists(acc.platform) }
                                ) {
                                    Text("Đồng bộ Playlist", maxLines = 1, softWrap = false)
                                }
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                onClick = { controller.disconnectAccount(acc.platform) }
                            ) {
                                Text("Đăng xuất", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }

        // Settings card (compact spacing — NO vertical gap!)
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Cài đặt Giao diện & Phát nhạc", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                    // Theme row — short labels fit cleanly on 1 single horizontal row
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Giao diện", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ThemeMode.entries.forEach { m ->
                                FilterChip(
                                    modifier = Modifier.weight(1f),
                                    selected = themeMode == m,
                                    onClick = { controller.setThemeMode(m) },
                                    label = {
                                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                            Text(m.labelVi, maxLines = 1, softWrap = false)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    HorizontalDivider()

                    // Shuffle mode
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Thuật toán Ngẫu nhiên thông minh", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ShuffleMode.entries.forEach { sm ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { controller.setShuffleMode(sm) }
                                    .padding(vertical = 3.dp)
                            ) {
                                RadioButton(selected = shuffleMode == sm, onClick = { controller.setShuffleMode(sm) })
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(sm.labelVi, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(sm.subtitleVi, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    Column {
                        Text("Số giây nghe để +1 lượt nghe: ${playCountSec}s", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = playCountSec.toFloat().coerceIn(1f, 30f),
                            onValueChange = { controller.setPlayCountThreshold(it.toInt()) },
                            valueRange = 1f..30f
                        )
                    }

                    Column {
                        Text("Ngưỡng chốt vạch đỏ 100% YouTube: ${(ytThreshold * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = ytThreshold,
                            onValueChange = { controller.setYtThreshold(it) },
                            valueRange = 0.80f..0.98f
                        )
                    }

                    HorizontalDivider()

                    // Screen-off Background Playback / OEM Battery Optimization Exemption
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.BatteryChargingFull,
                            contentDescription = null,
                            tint = if (ignoringBatteryOpt) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Phát nền khi tắt màn hình",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                if (ignoringBatteryOpt) {
                                    "Đã bỏ giới hạn pin — chuyển bài liên tục khi tắt màn hình"
                                } else {
                                    "Khuyên bật \"Không giới hạn pin\" để máy không ngắt mạng khi tắt màn hình"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (ignoringBatteryOpt) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!ignoringBatteryOpt) {
                            FilledTonalButton(
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                onClick = {
                                    try {
                                        @SuppressLint("BatteryLife")
                                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                        context.startActivity(intent)
                                    } catch (_: Exception) {
                                        try {
                                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                        } catch (_: Exception) {
                                        }
                                    }
                                }
                            ) {
                                Text("Cho phép", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    HorizontalDivider()

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Đồng bộ với Web Server MUSEEK+ (Tùy chọn)", style = MaterialTheme.typography.labelMedium)
                        OutlinedTextField(
                            value = urlText,
                            onValueChange = {
                                urlText = it
                                controller.setBackendUrl(it)
                            },
                            placeholder = { Text("http://192.168.1.10:3000", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (isBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                onClick = { controller.syncWithBackend(pull = true) }
                            ) { Text("Kéo từ Web", maxLines = 1, softWrap = false) }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                onClick = { controller.syncWithBackend(pull = false) }
                            ) { Text("Đẩy lên Web", maxLines = 1, softWrap = false) }
                        }
                    }

                    HorizontalDivider()

                    // App Update section inside Settings
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.SystemUpdate,
                            contentDescription = null,
                            tint = if (updateState.availableUpdate != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Kiểm tra cập nhật",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            val subText = when {
                                updateState.isChecking -> "Đang kiểm tra bản mới trên GitHub..."
                                updateState.availableUpdate != null -> "Phiên bản hiện tại: v${updateState.currentVersion} • Có bản mới v${updateState.availableUpdate!!.latestVersion}"
                                !updateState.errorMessage.isNullOrBlank() -> updateState.errorMessage!!
                                !updateState.statusMessage.isNullOrBlank() -> updateState.statusMessage!!
                                else -> "Phiên bản hiện tại: v${updateState.currentVersion}"
                            }
                            Text(
                                subText,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    updateState.availableUpdate != null -> MaterialTheme.colorScheme.primary
                                    !updateState.errorMessage.isNullOrBlank() -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        if (updateState.availableUpdate != null) {
                            Button(
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                onClick = { controller.openUpdateDialog() }
                            ) {
                                Text("Cập nhật", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                            }
                        } else {
                            FilledTonalButton(
                                enabled = !updateState.isChecking,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                onClick = { controller.checkForUpdates(manual = true) }
                            ) {
                                if (updateState.isChecking) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(14.dp)
                                    )
                                } else {
                                    Text("Kiểm tra", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Redesigned Play History section
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Lịch sử phát (${history.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Chạm để nghe lại",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (history.isEmpty()) {
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Chưa có lịch sử phát nhạc. Nghe 1 bài để bắt đầu ghi nhận lượt nghe và trạng thái đồng bộ.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        } else {
            items(history.take(40), key = { it.id }) { h ->
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth().clickable { controller.playHistoryEntry(h) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AsyncImage(
                            model = h.thumbnailUrl,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.small),
                            contentScale = ContentScale.Crop
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(h.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${h.artist} • ${formatRelativeTimeVi(h.playedAt)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    "${h.userPlayCount} lượt • ${formatDuration(h.watchedSec)}/${formatDuration(h.durationSec)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = when {
                                        h.completed && h.ytSynced -> MaterialTheme.colorScheme.secondaryContainer
                                        h.completed -> MaterialTheme.colorScheme.primaryContainer
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    }
                                ) {
                                    Text(
                                        when {
                                            h.completed && h.ytSynced -> "YT 100%"
                                            h.ytSynced -> "YT Sync"
                                            h.completed -> "Nghe hết"
                                            else -> "Cục bộ"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { controller.playHistoryEntry(h) }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Nghe lại")
                        }
                    }
                }
            }
        }
    }
}

private fun formatRelativeTimeVi(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val diffSec = ((System.currentTimeMillis() - epochMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "Vừa xong"
        diffSec < 3600L -> "${diffSec / 60L} phút trước"
        diffSec < 86400L -> "${diffSec / 3600L} giờ trước"
        else -> try {
            DateTimeFormatter.ofPattern("HH:mm dd/MM").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(epochMs))
        } catch (_: Exception) {
            ""
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebViewPlatformLogin(
    platform: String,
    onCaptured: (String) -> Unit,
    onCancel: () -> Unit
) {
    val targetUrl = when (platform) {
        "youtube" -> "https://accounts.google.com/ServiceLogin?service=youtube&continue=https://music.youtube.com"
        "spotify" -> "https://accounts.spotify.com/login"
        "zingmp3" -> "https://zingmp3.vn"
        else -> "https://www.nhaccuatui.com"
    }
    var currentUrl by remember { mutableStateOf(targetUrl) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onCancel) { Text("Hủy") }
            Text("Đăng nhập ${platform.uppercase()}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Button(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                onClick = {
                    val cm = CookieManager.getInstance()
                    val cookie = when (platform) {
                        "youtube" -> cm.getCookie("https://www.youtube.com") ?: cm.getCookie("https://music.youtube.com") ?: ""
                        else -> cm.getCookie(currentUrl) ?: ""
                    }
                    if (cookie.isNotBlank()) onCaptured(cookie)
                }
            ) {
                Text("Hoàn tất", maxLines = 1, softWrap = false)
            }
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (url != null) currentUrl = url
                            if (platform == "youtube" && url != null && (url.contains("youtube.com") && !url.contains("accounts.google.com"))) {
                                val c = CookieManager.getInstance().getCookie("https://www.youtube.com")
                                if (!c.isNullOrBlank() && (c.contains("SAPISID=") || c.contains("__Secure-3PAPISID="))) {
                                    onCaptured(c)
                                }
                            }
                        }
                    }
                    loadUrl(targetUrl)
                }
            }
        )
    }
}
