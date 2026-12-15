package com.museek.app.view

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.museek.app.controller.MuseekController
import com.museek.app.model.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun SearchView(controller: MuseekController) {
    var query by remember { mutableStateOf("") }
    var localOnly by remember { mutableStateOf(false) }
    var showCountryPicker by remember { mutableStateOf(false) }

    val results by controller.searchResults.collectAsState()
    val playlists by controller.playlists.collectAsState()
    val isBusy by controller.isBusy.collectAsState()

    val chartCountryCode by controller.chartCountryCode.collectAsState()
    val chartsOverview by controller.chartsOverview.collectAsState()
    val activeChartTabId by controller.activeChartTabId.collectAsState()
    val chartTracks by controller.chartTracks.collectAsState()
    val chartTitle by controller.chartTitle.collectAsState()
    val chartSubtitle by controller.chartSubtitle.collectAsState()
    val isLoadingCharts by controller.isLoadingCharts.collectAsState()
    val chartsError by controller.chartsError.collectAsState()

    var pendingTrackForPlaylist by remember { mutableStateOf<Track?>(null) }
    val parsedUrl = remember(query) { MultiPlatformUrlParser.parse(query) }

    LaunchedEffect(Unit) {
        controller.ensureChartsLoaded()
    }

    val showingSearchResults = results.isNotEmpty() || (isBusy && query.isNotBlank())
    val activeTab = chartsOverview?.tabs?.firstOrNull { it.id == activeChartTabId }
    val activeCountryLabel = chartsOverview?.countryName ?: chartCountryCode

    val searchListState = rememberLazyListState()
    val artistListState = rememberLazyListState()
    val chartTrackListState = rememberLazyListState()
    val activeListState = when {
        showingSearchResults -> searchListState
        activeTab?.isArtistChart == true -> artistListState
        else -> chartTrackListState
    }

    var collapsibleHeaderHeightPx by remember { mutableIntStateOf(0) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }
    val collapsedFraction = if (collapsibleHeaderHeightPx > 0) {
        (-headerOffsetPx / collapsibleHeaderHeightPx.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val headerAnimScope = rememberCoroutineScope()
    var snapJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(showingSearchResults, activeChartTabId, chartCountryCode) {
        snapJob?.cancel()
        headerOffsetPx = 0f
    }

    val nestedScrollConnection = remember(activeListState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val maxCollapse = collapsibleHeaderHeightPx.toFloat()
                if (maxCollapse <= 0f) return Offset.Zero
                val deltaY = available.y
                if (deltaY == 0f) return Offset.Zero

                if (snapJob?.isActive == true) {
                    snapJob?.cancel()
                }

                return if (deltaY < 0f) {
                    // Swipe UP (scrolling down the list): smoothly collapse secondary header, pinning only Search Bar
                    val canCollapse = activeListState.canScrollForward ||
                        activeListState.firstVisibleItemIndex > 0 ||
                        activeListState.firstVisibleItemScrollOffset > 0 ||
                        headerOffsetPx < 0f
                    if (!canCollapse || headerOffsetPx <= -maxCollapse) {
                        Offset.Zero
                    } else {
                        val old = headerOffsetPx
                        val next = (old + deltaY).coerceIn(-maxCollapse, 0f)
                        headerOffsetPx = next
                        Offset(0f, next - old)
                    }
                } else {
                    // Swipe DOWN (scrolling up): smoothly reveal secondary header back into view
                    if (headerOffsetPx >= 0f) {
                        Offset.Zero
                    } else {
                        val old = headerOffsetPx
                        val next = (old + deltaY).coerceIn(-maxCollapse, 0f)
                        headerOffsetPx = next
                        Offset(0f, next - old)
                    }
                }
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val maxCollapse = collapsibleHeaderHeightPx.toFloat()
                if (maxCollapse > 0f && headerOffsetPx < 0f && headerOffsetPx > -maxCollapse) {
                    val target = when {
                        consumed.y < -150f -> -maxCollapse
                        consumed.y > 150f -> 0f
                        headerOffsetPx < -maxCollapse * 0.5f -> -maxCollapse
                        else -> 0f
                    }
                    snapJob?.cancel()
                    val start = headerOffsetPx
                    snapJob = headerAnimScope.launch {
                        animate(
                            initialValue = start,
                            targetValue = target,
                            animationSpec = tween(durationMillis = 180)
                        ) { value, _ ->
                            headerOffsetPx = value
                        }
                    }
                }
                return Velocity.Zero
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        // Pinned Search Bar (always visible at top)
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                if (it.isBlank()) controller.clearSearchResults()
            },
            placeholder = {
                Text(
                    "Tìm bài hát, nghệ sĩ hoặc dán link...",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                query = ""
                                controller.clearSearchResults()
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Xóa", modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(
                        onClick = { controller.search(query, localOnly) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "Tìm kiếm", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { controller.search(query, localOnly) }),
            modifier = Modifier.fillMaxWidth()
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .nestedScroll(nestedScrollConnection)
        ) {
            // Smoothly Collapsible Secondary Header (exact original UI/layout/style preserved)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                        val fullH = placeable.height
                        if (fullH > 0 && fullH != collapsibleHeaderHeightPx) {
                            collapsibleHeaderHeightPx = fullH
                        }
                        val clampedOffset = headerOffsetPx.coerceIn(-fullH.toFloat(), 0f)
                        val visibleHeight = (fullH + clampedOffset).roundToInt().coerceIn(0, fullH)
                        layout(placeable.width, visibleHeight) {
                            placeable.placeRelative(0, clampedOffset.roundToInt())
                        }
                    }
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 6.dp)
                    ) {
                        FilterChip(
                            selected = !localOnly,
                            onClick = { localOnly = false },
                            label = { Text("YouTube / Link", maxLines = 1, softWrap = false) }
                        )
                        FilterChip(
                            selected = localOnly,
                            onClick = { localOnly = true },
                            label = { Text("Thư viện đã lưu", maxLines = 1, softWrap = false) }
                        )
                        if (showingSearchResults) {
                            AssistChip(
                                onClick = {
                                    query = ""
                                    controller.clearSearchResults()
                                },
                                leadingIcon = { Icon(Icons.Default.Leaderboard, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Bảng xếp hạng", maxLines = 1, softWrap = false) }
                            )
                        }
                    }

                    if (!showingSearchResults) {
                        // Charts header + Country selector pill + Refresh
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Default.Leaderboard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Bảng xếp hạng YouTube",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "charts.youtube.com",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            FilledTonalButton(
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                onClick = { showCountryPicker = true }
                            ) {
                                Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(activeCountryLabel, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { controller.loadCharts(chartCountryCode, activeChartTabId, forceRefresh = true) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Làm mới BXH", modifier = Modifier.size(18.dp))
                            }
                        }

                        // Horizontal Scrollable Chart Type Tabs
                        val tabs = chartsOverview?.tabs.orEmpty()
                        if (tabs.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                tabs.forEach { tab ->
                                    val selected = tab.id == activeChartTabId
                                    FilterChip(
                                        selected = selected,
                                        onClick = { controller.selectChartTab(tab) },
                                        label = {
                                            Text(
                                                tab.shortLabel,
                                                maxLines = 1,
                                                softWrap = false,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        // Quick Actions strip when viewing a playable chart
                        if (activeTab != null && !activeTab.isArtistChart && chartTracks.isNotEmpty()) {
                            Surface(
                                tonalElevation = 2.dp,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            chartTitle.ifBlank { activeTab.fullTitle },
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            chartSubtitle.ifBlank { "${chartTracks.size} bài hát • $activeCountryLabel" },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    FilledTonalIconButton(
                                        onClick = { controller.playCurrentChart(smartShuffle = false) },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Phát BXH", modifier = Modifier.size(18.dp))
                                    }
                                    FilledTonalIconButton(
                                        onClick = { controller.playCurrentChart(smartShuffle = true) },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Default.Shuffle, contentDescription = "Trộn BXH", modifier = Modifier.size(17.dp))
                                    }
                                    FilledTonalIconButton(
                                        onClick = { controller.saveCurrentChartAsPlaylist() },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Lưu BXH thành Playlist", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (parsedUrl != null) {
                ElevatedCard(modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.AddLink, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Link ${parsedUrl.platform.uppercase()} (${parsedUrl.kind})",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                            Text(
                                "Bấm để nhập trực tiếp thành Playlist",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        Button(
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            onClick = { controller.importUrl(query.trim()) }
                        ) {
                            Text("Nhập", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            if (isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
            }

            if (showingSearchResults) {
                LazyColumn(
                    state = searchListState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(top = (collapsedFraction * 6f).dp, bottom = 12.dp)
                ) {
                    items(results, key = { it.id }) { t ->
                        TrackRowItem(
                            track = t,
                            onPlay = { controller.playNow(t) },
                            onPlayNext = { controller.playNext(t) },
                            onAddToEnd = { controller.addToEnd(t) },
                            onAddToPlaylist = { pendingTrackForPlaylist = t }
                        )
                    }
                }
            } else {
                if (isLoadingCharts) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                }

                if (chartsError != null && chartTracks.isEmpty() && chartsOverview?.topArtists.isNullOrEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Không thể tải bảng xếp hạng: $chartsError",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            FilledTonalButton(onClick = { controller.loadCharts(chartCountryCode, activeChartTabId, forceRefresh = true) }) {
                                Text("Thử lại")
                            }
                        }
                    }
                } else if (activeTab?.isArtistChart == true) {
                    val artists = chartsOverview?.topArtists.orEmpty()
                    LazyColumn(
                        state = artistListState,
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(top = (collapsedFraction * 6f).dp, bottom = 14.dp)
                    ) {
                        items(artists, key = { "${it.rank}_${it.name}" }) { artist ->
                            ChartArtistRow(
                                artist = artist,
                                onClick = {
                                    query = artist.name
                                    localOnly = false
                                    controller.search(artist.name, localOnly = false)
                                }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = chartTrackListState,
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(top = (collapsedFraction * 6f).dp, bottom = 14.dp)
                    ) {
                        items(chartTracks, key = { "${it.rank}_${it.track.id}" }) { entry ->
                            ChartRankedTrackRow(
                                entry = entry,
                                onPlay = { controller.playNow(entry.track) },
                                onPlayNext = { controller.playNext(entry.track) },
                                onAddToEnd = { controller.addToEnd(entry.track) },
                                onAddToPlaylist = { pendingTrackForPlaylist = entry.track }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCountryPicker) {
        ChartCountryPickerDialog(
            countries = chartsOverview?.countries.orEmpty(),
            selectedCode = chartCountryCode,
            onDismiss = { showCountryPicker = false },
            onSelect = { code ->
                showCountryPicker = false
                controller.selectChartCountry(code)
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
private fun ChartRankBadge(rank: Int, trend: ChartTrend) {
    val rankColor = when (rank) {
        1 -> Color(0xFFF59E0B)
        2 -> Color(0xFF94A3B8)
        3 -> Color(0xFFD97706)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val (trendSymbol, trendColor) = when (trend) {
        ChartTrend.UP -> "▲" to Color(0xFF22C55E)
        ChartTrend.DOWN -> "▼" to Color(0xFFEF4444)
        ChartTrend.NEUTRAL -> "•" to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    }
    Column(
        modifier = Modifier.width(30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            "$rank",
            fontWeight = if (rank <= 3) FontWeight.ExtraBold else FontWeight.Bold,
            fontSize = if (rank <= 3) 15.sp else 13.sp,
            color = rankColor,
            maxLines = 1
        )
        Text(
            trendSymbol,
            fontSize = 9.sp,
            color = trendColor,
            lineHeight = 10.sp
        )
    }
}

@Composable
private fun ChartRankedTrackRow(
    entry: ChartRankedTrack,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToEnd: () -> Unit,
    onAddToPlaylist: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val track = entry.track

    ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { onPlay() }) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ChartRankBadge(rank = entry.rank, trend = entry.trend)
            AsyncImage(
                model = track.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildList {
                    add(track.artist)
                    if (track.durationSec > 0) add(formatDuration(track.durationSec))
                    if (track.userPlayCount > 0) add("${track.userPlayCount} lượt")
                }.joinToString(" • ")
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Tùy chọn", modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Phát ngay") },
                        leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                        onClick = { menuExpanded = false; onPlay() }
                    )
                    DropdownMenuItem(
                        text = { Text("Phát kế tiếp") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
                        onClick = { menuExpanded = false; onPlayNext() }
                    )
                    DropdownMenuItem(
                        text = { Text("Thêm vào cuối hàng đợi") },
                        leadingIcon = { Icon(Icons.Default.AddToQueue, contentDescription = null) },
                        onClick = { menuExpanded = false; onAddToEnd() }
                    )
                    DropdownMenuItem(
                        text = { Text("Lưu vào Playlist") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                        onClick = { menuExpanded = false; onAddToPlaylist() }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChartArtistRow(
    artist: ChartArtistItem,
    onClick: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ChartRankBadge(rank = artist.rank, trend = artist.trend)
            AsyncImage(
                model = artist.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    artist.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (artist.subscribers.isNotBlank()) {
                    Text(
                        artist.subscribers,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                Icons.Default.Search,
                contentDescription = "Tìm nhạc nghệ sĩ này",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ChartCountryPickerDialog(
    countries: List<ChartCountry>,
    selectedCode: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    var search by remember { mutableStateOf("") }
    val pinnedCodes = remember { listOf("VN", "ZZ", "US", "KR", "JP", "GB", "TW", "TH", "ID", "FR", "DE", "AU", "CA", "IN") }
    val sortedCountries = remember(countries, search) {
        val q = search.trim().lowercase()
        val filtered = if (q.isBlank()) countries else countries.filter {
            it.name.lowercase().contains(q) || it.code.lowercase().contains(q)
        }
        val pinned = pinnedCodes.mapNotNull { code -> filtered.firstOrNull { it.code == code } }
        val rest = filtered.filter { c -> c.code !in pinnedCodes }
        pinned + rest
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Public, contentDescription = null) },
        title = { Text("Chọn quốc gia / Khu vực") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Tìm quốc gia (VN, Hàn Quốc, Mỹ...)") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(sortedCountries, key = { it.code }) { country ->
                        val active = country.code.equals(selectedCode, ignoreCase = true)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { onSelect(country.code) }
                                .padding(horizontal = 10.dp, vertical = 9.dp)
                        ) {
                            Text(
                                country.name,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (country.code == "ZZ") "GLOBAL" else country.code,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
