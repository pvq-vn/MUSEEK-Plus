package com.museek.app.view

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.museek.app.controller.MuseekController
import com.museek.app.model.RepeatMode
import kotlinx.coroutines.delay

/**
 * Cinematic landscape fullscreen MV player crafted after Cinepvq Android PlayerControls & PlayerScreen:
 * - Auto-rotates to sensor landscape & hides system bars (immersive transient swipe)
 * - Clean gradient hero Play/Pause circle with crisp border + icon-only Prev/Next/Shuffle/Repeat controls
 * - Thin razor bottom progress line when hidden; compact sleek scrubber + clean icon toolbar when visible
 * - Left/Right double-tap +/-10s seek with directional HUD; Left/Right vertical swipe for Brightness/Volume
 * - Resolution picker (up to 4K 2160p), Fit/Fill toggle, Sleep Timer (clock), Screen Lock
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullscreenMvPlayer(
    controller: MuseekController,
    onExitFullscreen: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenQualityPicker: () -> Unit,
    onOpenSpeedPicker: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = context as? Activity
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = remember(audioManager) { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    val playback by controller.playback.collectAsState()
    val sleepTimer by controller.sleepTimer.collectAsState()
    val cur = playback.currentTrack ?: return

    var controlsVisible by remember { mutableStateOf(true) }
    var interactionNonce by remember { mutableIntStateOf(0) }
    var isLocked by remember { mutableStateOf(false) }
    var showLockHint by remember { mutableStateOf(false) }
    var fillScreen by remember { mutableStateOf(false) }

    // Directional double-tap seek HUD
    var seekHudSide by remember { mutableIntStateOf(0) } // -1 left, 1 right, 0 hidden
    var seekHudSec by remember { mutableIntStateOf(0) }
    var seekHudNonce by remember { mutableIntStateOf(0) }

    // Brightness / Volume vertical drag HUDs
    var brightnessLevel by remember {
        mutableFloatStateOf(
            activity?.window?.attributes?.screenBrightness?.takeIf { it in 0f..1f } ?: 0.55f
        )
    }
    var showBrightnessHud by remember { mutableStateOf(false) }
    var volumeLevel by remember {
        mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume.toFloat())
    }
    var showVolumeHud by remember { mutableStateOf(false) }

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosMs by remember { mutableLongStateOf(0L) }

    val brandGradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.tertiary
        )
    )

    // Auto-rotate to landscape + immersive system bars + keep screen awake
    DisposableEffect(Unit) {
        val window = activity?.window
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val insets = WindowCompat.getInsetsController(window, view)
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val insets = WindowCompat.getInsetsController(window, view)
                insets.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    BackHandler(enabled = true) {
        if (isLocked) {
            showLockHint = true
        } else {
            onExitFullscreen()
        }
    }

    LaunchedEffect(controlsVisible, interactionNonce, playback.isPlaying, isScrubbing) {
        if (controlsVisible && playback.isPlaying && !isScrubbing) {
            delay(3800L)
            controlsVisible = false
        }
    }

    LaunchedEffect(seekHudNonce) {
        if (seekHudSide != 0) {
            delay(850L)
            seekHudSide = 0
            seekHudSec = 0
        }
    }

    LaunchedEffect(showLockHint) {
        if (showLockHint) {
            delay(2500L)
            showLockHint = false
        }
    }

    val durMs = playback.durationMs.coerceAtLeast(1L)
    val effectivePosMs = if (isScrubbing) scrubPosMs else playback.positionMs.coerceIn(0L, durMs)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Video Surface + Gesture layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(isLocked) {
                    detectTapGestures(
                        onTap = {
                            if (isLocked) {
                                showLockHint = true
                            } else {
                                controlsVisible = !controlsVisible
                                interactionNonce++
                            }
                        },
                        onDoubleTap = { offset ->
                            if (isLocked) {
                                showLockHint = true
                                return@detectTapGestures
                            }
                            val isLeft = offset.x < size.width / 2f
                            val deltaMs = if (isLeft) -10_000L else 10_000L
                            val target = (playback.positionMs + deltaMs).coerceIn(0L, durMs)
                            controller.seekTo(target)
                            val newSide = if (isLeft) -1 else 1
                            seekHudSec = if (seekHudSide == newSide) seekHudSec + 10 else 10
                            seekHudSide = newSide
                            seekHudNonce++
                            interactionNonce++
                        }
                    )
                }
                .pointerInput(isLocked) {
                    var draggingLeft = true
                    detectVerticalDragGestures(
                        onDragStart = { startOffset ->
                            if (isLocked) return@detectVerticalDragGestures
                            draggingLeft = startOffset.x < (size.width / 2f)
                            if (draggingLeft) {
                                showBrightnessHud = true
                            } else {
                                volumeLevel = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume.toFloat()
                                showVolumeHud = true
                            }
                        },
                        onDragEnd = {
                            showBrightnessHud = false
                            showVolumeHud = false
                        },
                        onDragCancel = {
                            showBrightnessHud = false
                            showVolumeHud = false
                        },
                        onVerticalDrag = { _, dragAmount ->
                            if (isLocked) return@detectVerticalDragGestures
                            val delta = -dragAmount / (size.height.coerceAtLeast(1) * 0.72f)
                            if (draggingLeft) {
                                brightnessLevel = (brightnessLevel + delta).coerceIn(0.05f, 1.0f)
                                activity?.window?.let { w ->
                                    val lp = w.attributes
                                    lp.screenBrightness = brightnessLevel
                                    w.attributes = lp
                                }
                            } else {
                                volumeLevel = (volumeLevel + delta).coerceIn(0f, 1f)
                                val targetVol = (volumeLevel * maxVolume).toInt().coerceIn(0, maxVolume)
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            val videoModifier = if (fillScreen) {
                Modifier
                    .fillMaxSize()
                    .graphicsLayer(scaleX = 1.24f, scaleY = 1.24f)
            } else {
                Modifier
                    .fillMaxHeight()
                    .aspectRatio(16f / 9f)
            }
            MvTextureViewSurface(
                controller = controller,
                modifier = videoModifier
            )
        }

        // 1. Razor-thin bottom progress line when controls are hidden (Cinepvq signature detail)
        if (!controlsVisible && !isLocked) {
            val frac = (effectivePosMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { frac },
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.White.copy(alpha = 0.18f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .align(Alignment.BottomCenter)
            )
        }

        // Buffering spinner when controls are hidden
        if (playback.isBuffering && !controlsVisible) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 3.dp,
                modifier = Modifier.size(44.dp).align(Alignment.Center)
            )
        }

        // Directional Double-Tap Seek HUD (left or right side)
        AnimatedVisibility(
            visible = seekHudSide != 0,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(if (seekHudSide < 0) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 56.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.Black.copy(alpha = 0.65f)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        if (seekHudSide < 0) Icons.Default.FastRewind else Icons.Default.FastForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        if (seekHudSide < 0) "-${seekHudSec}s" else "+${seekHudSec}s",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // Sleek Vertical Bar Gesture HUD (Brightness on left / Volume on right)
        if (showBrightnessHud || showVolumeHud) {
            val level = if (showBrightnessHud) brightnessLevel else volumeLevel
            val icon = if (showBrightnessHud) Icons.Default.Brightness6 else if (level <= 0.01f) Icons.Default.VolumeOff else Icons.Default.VolumeUp
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(if (showBrightnessHud) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 28.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Box(
                        modifier = Modifier
                            .width(5.dp)
                            .height(100.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(level.coerceIn(0f, 1f))
                                .clip(RoundedCornerShape(999.dp))
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                    Text("${(level * 100).toInt()}%", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Screen Lock Floating Unlock Button
        AnimatedVisibility(
            visible = isLocked && showLockHint,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 24.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier
                    .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(999.dp))
                    .clickable {
                        isLocked = false
                        showLockHint = false
                        controlsVisible = true
                        interactionNonce++
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.LockOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Text("Mở khóa", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 2. Cinematic Controls Overlay (Cinepvq style)
        AnimatedVisibility(
            visible = controlsVisible && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
            ) {
                // Top Gradient Bar: Back + Title/Artist + Lock
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.80f), Color.Transparent)))
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IconButton(onClick = onExitFullscreen, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Thu nhỏ", tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            cur.title,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            cur.artist,
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Playback Speed Pill (e.g. 1x, 1.25x, 1.5x)
                    val speedActive = kotlin.math.abs(playback.playbackSpeed - 1.0f) >= 0.02f
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (speedActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.14f),
                        modifier = Modifier
                            .border(
                                1.dp,
                                if (speedActive) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.25f),
                                RoundedCornerShape(8.dp)
                            )
                            .clickable {
                                interactionNonce++
                                onOpenSpeedPicker()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Default.Speed,
                                contentDescription = "Tốc độ phát",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                formatPlaybackSpeed(playback.playbackSpeed),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    // Crisp Quality Pill (e.g. 2160p (4K) / 1080p)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier
                            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                            .clickable {
                                interactionNonce++
                                onOpenQualityPicker()
                            }
                    ) {
                        Text(
                            playback.videoQualityLabel ?: "Tối đa",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            isLocked = true
                            controlsVisible = false
                            showLockHint = true
                        },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(Icons.Default.LockOpen, contentDescription = "Khóa màn hình", tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(21.dp))
                    }
                }

                // Center Hero Controls: [Shuffle] [Prev] [Gradient Hero Play/Pause] [Next] [Repeat-1]
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(26.dp)
                ) {
                    PlayerToggleIconButton(
                        active = playback.smartShuffleEnabled,
                        activeColor = MaterialTheme.colorScheme.primary,
                        inactiveColor = Color.White.copy(alpha = 0.85f),
                        onClick = {
                            interactionNonce++
                            controller.shuffleQueue()
                        }
                    ) { tint ->
                        Icon(Icons.Default.Shuffle, contentDescription = "Xáo trộn phiên bản mới", tint = tint, modifier = Modifier.size(22.dp))
                    }

                    IconButton(
                        onClick = {
                            interactionNonce++
                            controller.prevTrack()
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Bài trước", tint = Color.White, modifier = Modifier.size(30.dp))
                    }

                    // Prominent Cinepvq-style Gradient Hero Play/Pause Button
                    IconButton(
                        onClick = {
                            interactionNonce++
                            controller.togglePlayPause()
                        },
                        modifier = Modifier
                            .size(64.dp)
                            .background(brush = brandGradient, shape = CircleShape)
                            .border(width = 1.5.dp, color = Color.White.copy(alpha = 0.38f), shape = CircleShape)
                    ) {
                        if (playback.isBuffering) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(28.dp)
                            )
                        } else {
                            Icon(
                                if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Phát hoặc tạm dừng",
                                tint = Color.White,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            interactionNonce++
                            controller.nextTrack()
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Bài tiếp theo", tint = Color.White, modifier = Modifier.size(30.dp))
                    }

                    PlayerToggleIconButton(
                        active = playback.repeatMode == RepeatMode.ONE,
                        activeColor = MaterialTheme.colorScheme.primary,
                        inactiveColor = Color.White.copy(alpha = 0.85f),
                        onClick = {
                            interactionNonce++
                            controller.cycleRepeatMode()
                        }
                    ) { tint ->
                        Icon(
                            if (playback.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                            contentDescription = "Lặp lại bài hiện tại",
                            tint = tint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                // Bottom Gradient Bar: Sleek thin scrubber above minimal icon action bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))))
                        .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 10.dp)
                ) {
                    Slider(
                        value = effectivePosMs.toFloat(),
                        onValueChange = {
                            isScrubbing = true
                            scrubPosMs = it.toLong()
                            interactionNonce++
                        },
                        onValueChangeFinished = {
                            controller.seekTo(scrubPosMs)
                            isScrubbing = false
                            interactionNonce++
                        },
                        valueRange = 0f..durMs.toFloat(),
                        modifier = Modifier.fillMaxWidth().height(26.dp),
                        thumb = {
                            Box(
                                modifier = Modifier
                                    .size(13.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                            )
                        },
                        track = { sliderState ->
                            val fraction = ((sliderState.value - sliderState.valueRange.start) /
                                (sliderState.valueRange.endInclusive - sliderState.valueRange.start).coerceAtLeast(1f))
                                .coerceIn(0f, 1f)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.5.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White.copy(alpha = 0.26f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fraction)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(brush = brandGradient)
                                )
                            }
                        }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "${formatDuration((effectivePosMs / 1000L).toInt())} / ${formatDuration((durMs / 1000L).toInt())}",
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            // Sleep Timer (Clock icon!) + live countdown if active
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        interactionNonce++
                                        onOpenSleepTimer()
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    Icons.Default.Timer,
                                    contentDescription = "Hẹn giờ tắt",
                                    tint = if (sleepTimer.active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.size(20.dp)
                                )
                                if (sleepTimer.active) {
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        if (sleepTimer.endOfTrack) "Hết bài" else formatDuration(sleepTimer.remainingSec),
                                        color = MaterialTheme.colorScheme.primary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    fillScreen = !fillScreen
                                    interactionNonce++
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    if (fillScreen) Icons.Default.FitScreen else Icons.Default.AspectRatio,
                                    contentDescription = if (fillScreen) "Vừa khung 16:9" else "Phóng đầy màn hình",
                                    tint = Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            IconButton(
                                onClick = onExitFullscreen,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    Icons.Default.FullscreenExit,
                                    contentDescription = "Thoát toàn màn hình",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MvTextureViewSurface(
    controller: MuseekController,
    modifier: Modifier = Modifier
) {
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            textureViewRef?.let { controller.detachVideoTextureView(it) }
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).also { tv ->
                textureViewRef = tv
                controller.attachVideoTextureView(tv)
            }
        },
        update = { tv ->
            controller.attachVideoTextureView(tv)
        }
    )
}

/**
 * Reusable Player control icon button with clear visual active state (glowing dot + tinted pill),
 * used for both Shuffle and Repeat-1 in Full Player and Fullscreen MV Player.
 */
@Composable
fun PlayerToggleIconButton(
    active: Boolean,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    inactiveColor: Color = LocalContentColor.current,
    onClick: () -> Unit,
    icon: @Composable (tint: Color) -> Unit
) {
    val tint = if (active) activeColor else inactiveColor
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) activeColor.copy(alpha = 0.16f) else Color.Transparent)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            icon(tint)
            Spacer(Modifier.height(2.dp))
            Box(
                modifier = Modifier
                    .size(if (active) 5.dp else 0.dp)
                    .clip(CircleShape)
                    .background(activeColor)
            )
        }
    }
}
