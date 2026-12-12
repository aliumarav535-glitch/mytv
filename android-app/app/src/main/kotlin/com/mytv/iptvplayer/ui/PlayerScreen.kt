package com.mytv.iptvplayer.ui

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mytv.iptvplayer.data.BadgeKind
import com.mytv.iptvplayer.data.ChannelItem
import com.mytv.iptvplayer.data.ProxyNode
import com.mytv.iptvplayer.ui.theme.AccentBlue
import com.mytv.iptvplayer.ui.theme.AccentSky
import com.mytv.iptvplayer.ui.theme.AccentSoft
import com.mytv.iptvplayer.ui.theme.AccentYellow
import com.mytv.iptvplayer.ui.theme.AmberWarn
import com.mytv.iptvplayer.ui.theme.BgMain
import com.mytv.iptvplayer.ui.theme.BgPanel
import com.mytv.iptvplayer.ui.theme.BgSidebar
import com.mytv.iptvplayer.ui.theme.BgStage
import com.mytv.iptvplayer.ui.theme.BorderColor
import com.mytv.iptvplayer.ui.theme.GreenLight
import com.mytv.iptvplayer.ui.theme.GreenOk
import com.mytv.iptvplayer.ui.theme.RedErr
import com.mytv.iptvplayer.ui.theme.TextMain
import com.mytv.iptvplayer.ui.theme.TextMuted

@Composable
fun PlayerScreen(
    state: PlayerUiState,
    player: ExoPlayer,
    onSearchChange: (String) -> Unit,
    onToggleGroup: (String) -> Unit,
    onToggleAllGroups: (Boolean) -> Unit,
    onRefreshChannels: () -> Unit,
    onSelectChannel: (ChannelItem, Boolean) -> Unit,
    onOpenDrawer: () -> Unit,
    onCloseDrawer: () -> Unit,
    onToggleTabletSidebar: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onExitFullscreen: () -> Unit,
    onPrevChannel: () -> Unit,
    onNextChannel: () -> Unit,
    onReconnect: () -> Unit,
    onCopyStream: () -> Unit,
    onOpenDiag: () -> Unit,
    onRunDiag: () -> Unit,
    onOpenSub: () -> Unit,
    onCopyM3uExport: () -> Unit,
    onFeedUrlChange: (String) -> Unit,
    onOpenNodes: () -> Unit,
    onSelectNode: (String) -> Unit,
    onRetestNodes: () -> Unit,
    onAddNodesInput: (String) -> Unit,
    onDeleteNode: (String) -> Unit,
    onResetNodes: () -> Unit,
    onCloseDialogs: () -> Unit,
    onLogout: () -> Unit,
) {
    if (state.isBootstrappingProxy) {
        ProxyBootstrapScreen(state = state)
        return
    }

    BackHandler(enabled = state.showSubDialog || state.showDiagDialog || state.showNodeDialog || state.isDrawerOpen || state.isFullscreen) {
        when {
            state.showSubDialog || state.showDiagDialog || state.showNodeDialog -> onCloseDialogs()
            state.isDrawerOpen -> onCloseDrawer()
            state.isFullscreen -> onExitFullscreen()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(BgStage)
    ) {
        val isTabletLayout = maxWidth >= 600.dp

        if (state.isFullscreen) {
            FullscreenPlayerLayout(
                state = state,
                player = player,
                onExitFullscreen = onExitFullscreen,
                onOpenDrawer = onOpenDrawer,
                onPrevChannel = onPrevChannel,
                onNextChannel = onNextChannel,
                onReconnect = onReconnect,
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                if (isTabletLayout && state.isTabletSidebarVisible) {
                    ChannelSidebar(
                        state = state,
                        modifier = Modifier
                            .width(305.dp)
                            .fillMaxHeight()
                            .navigationBarsPadding(),
                        onSearchChange = onSearchChange,
                        onToggleGroup = onToggleGroup,
                        onToggleAllGroups = onToggleAllGroups,
                        onRefreshChannels = onRefreshChannels,
                        onOpenSub = onOpenSub,
                        onOpenNodes = onOpenNodes,
                        onSelectChannel = { ch -> onSelectChannel(ch, false) },
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(BorderColor)
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(BgStage)
                ) {
                    TopControlBar(
                        state = state,
                        isTabletLayout = isTabletLayout,
                        onOpenDrawer = onOpenDrawer,
                        onToggleTabletSidebar = onToggleTabletSidebar,
                        onLogout = onLogout,
                    )

                    VideoStage(
                        state = state,
                        player = player,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        onToggleFullscreen = onToggleFullscreen,
                    )

                    BottomActionBar(
                        isCompact = !isTabletLayout,
                        onPrevChannel = onPrevChannel,
                        onReconnect = onReconnect,
                        onCopyStream = onCopyStream,
                        onOpenDiag = onOpenDiag,
                        onNextChannel = onNextChannel,
                    )
                }
            }
        }

        // Slide-over drawer for Phone (and Fullscreen); tap outside scrim closes drawer cleanly.
        AnimatedVisibility(
            visible = state.isDrawerOpen,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.56f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onCloseDrawer,
                    )
            ) {
                AnimatedVisibility(
                    visible = state.isDrawerOpen,
                    enter = slideInHorizontally(initialOffsetX = { -it }, animationSpec = tween(220)),
                    exit = slideOutHorizontally(targetOffsetX = { -it }, animationSpec = tween(200)),
                    modifier = Modifier.align(Alignment.CenterStart),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .widthIn(min = 260.dp, max = 330.dp)
                            .fillMaxWidth(0.82f)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            )
                            .statusBarsPadding()
                            .navigationBarsPadding(),
                    ) {
                        ChannelSidebar(
                            state = state,
                            modifier = Modifier.fillMaxSize(),
                            onSearchChange = onSearchChange,
                            onToggleGroup = onToggleGroup,
                            onToggleAllGroups = onToggleAllGroups,
                            onRefreshChannels = onRefreshChannels,
                            onOpenSub = onOpenSub,
                            onOpenNodes = onOpenNodes,
                            onSelectChannel = { ch -> onSelectChannel(ch, true) },
                        )
                    }
                }
            }
        }

        if (state.showNodeDialog) {
            ProxyNodesDialog(
                state = state,
                onSelectNode = onSelectNode,
                onRetestAll = onRetestNodes,
                onAddNodes = onAddNodesInput,
                onDeleteNode = onDeleteNode,
                onResetDefaults = onResetNodes,
                onDismiss = onCloseDialogs,
            )
        }

        if (state.showSubDialog) {
            SubscriptionDialog(
                feedUrl = state.feedUrl,
                onFeedUrlChange = onFeedUrlChange,
                onApplyFeed = {
                    onRefreshChannels()
                    onCloseDialogs()
                },
                onCopyM3uExport = onCopyM3uExport,
                onDismiss = onCloseDialogs,
            )
        }

        if (state.showDiagDialog) {
            DiagnosticsDialog(
                diagText = state.diagText,
                isRunning = state.isDiagRunning,
                onRefresh = onRunDiag,
                onOpenNodes = {
                    onCloseDialogs()
                    onOpenNodes()
                },
                onDismiss = onCloseDialogs,
            )
        }
    }
}

@Composable
private fun ProxyBootstrapScreen(state: PlayerUiState) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgMain)
            .statusBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(BgPanel)
                .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CircularProgressIndicator(color = AccentBlue, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
            Text(
                text = "正在优选极速代理线路",
                color = TextMain,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = state.proxyBootstrapMessage,
                color = TextMuted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.25f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                state.proxyNodes.forEach { n ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("• ${n.name}", color = TextMain, fontSize = 12.sp)
                        Text(
                            text = n.latencyMs?.let { "${it} ms" } ?: "测速中...",
                            color = GreenLight,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopControlBar(
    state: PlayerUiState,
    isTabletLayout: Boolean,
    onOpenDrawer: () -> Unit,
    onToggleTabletSidebar: () -> Unit,
    onLogout: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(BgSidebar.copy(alpha = 0.92f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!isTabletLayout) {
            AnimatedChannelListButton(onClick = onOpenDrawer)
        } else {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, BorderColor, RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleTabletSidebar)
                    .padding(horizontal = 9.dp, vertical = 6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ViewSidebar,
                        contentDescription = "显示/隐藏频道栏",
                        tint = TextMain,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (state.isTabletSidebarVisible) "收起列表" else "频道列表",
                        color = TextMain,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AutoFitTwoLineText(
                text = state.nowTitle,
                color = TextMain,
                fontWeight = FontWeight.SemiBold,
                maxFontSizeSp = if (isTabletLayout) 15f else 13f,
                minFontSizeSp = 7f,
                modifier = Modifier.weight(1.15f),
            )

            StatusPill(
                statusState = state.statusState,
                statusText = state.statusText,
                maxFontSizeSp = if (isTabletLayout) 12f else 11f,
                modifier = Modifier.weight(0.85f, fill = false),
            )
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .border(1.dp, BorderColor, RoundedCornerShape(8.dp))
                .clickable(onClick = onLogout)
                .padding(horizontal = 9.dp, vertical = 6.dp),
        ) {
            Text(
                text = "🚪 退出",
                color = TextMain,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
    }
    HorizontalDivider(color = BorderColor, thickness = 1.dp)
}

@Composable
private fun AnimatedChannelListButton(onClick: () -> Unit) {
    val infinite = rememberInfiniteTransition(label = "menu_cue")
    val borderColor by infinite.animateColor(
        initialValue = AccentSky,
        targetValue = AccentYellow,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "border_color",
    )
    val handOffsetY by infinite.animateFloat(
        initialValue = 1f,
        targetValue = -3.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "hand_y",
    )
    val handScale by infinite.animateFloat(
        initialValue = 1.0f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "hand_scale",
    )

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(AccentBlue.copy(alpha = 0.24f))
            .border(1.5.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(start = 9.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = "☰ 频道列表",
                color = TextMain,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Text(
                text = "👆",
                fontSize = 14.sp,
                modifier = Modifier
                    .offset(y = handOffsetY.dp)
                    .scale(handScale),
            )
        }
    }
}

@Composable
private fun AutoFitTwoLineText(
    text: String,
    color: Color,
    fontWeight: FontWeight,
    maxFontSizeSp: Float,
    minFontSizeSp: Float = 7f,
    modifier: Modifier = Modifier,
) {
    var fontSize by remember(text, maxFontSizeSp) { mutableFloatStateOf(maxFontSizeSp) }

    Text(
        text = text,
        color = color,
        fontWeight = fontWeight,
        fontSize = fontSize.sp,
        lineHeight = (fontSize * 1.18f).sp,
        maxLines = 2,
        softWrap = true,
        overflow = TextOverflow.Visible,
        onTextLayout = { result ->
            if ((result.hasVisualOverflow || result.didOverflowHeight || result.didOverflowWidth) && fontSize > minFontSizeSp) {
                fontSize = (fontSize - 0.5f).coerceAtLeast(minFontSizeSp)
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun StatusPill(
    statusState: StatusState,
    statusText: String,
    maxFontSizeSp: Float,
    modifier: Modifier = Modifier,
) {
    val dotColor = when (statusState) {
        StatusState.IDLE -> TextMuted
        StatusState.LOADING -> AmberWarn
        StatusState.PLAYING -> GreenOk
        StatusState.ERROR -> RedErr
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        AutoFitTwoLineText(
            text = statusText,
            color = TextMuted,
            fontWeight = FontWeight.Normal,
            maxFontSizeSp = maxFontSizeSp,
            minFontSizeSp = 6.5f,
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoStage(
    state: PlayerUiState,
    player: ExoPlayer,
    modifier: Modifier = Modifier,
    onToggleFullscreen: () -> Unit,
) {
    Box(
        modifier = modifier.background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    this.player = player
                    useController = true
                    controllerAutoShow = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    keepScreenOn = true
                }
            },
            update = { view ->
                if (view.player !== player) view.player = player
                view.keepScreenOn = true
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (state.showOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(BgStage.copy(alpha = 0.74f))
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.overlaySpinning) {
                        CircularProgressIndicator(
                            color = AccentBlue,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Text(
                        text = state.overlayText,
                        color = Color(0xFFE5E7EB),
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        IconButton(
            onClick = onToggleFullscreen,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.55f)),
        ) {
            Icon(
                imageVector = if (state.isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                contentDescription = if (state.isFullscreen) "退出全屏" else "全屏播放",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun FullscreenPlayerLayout(
    state: PlayerUiState,
    player: ExoPlayer,
    onExitFullscreen: () -> Unit,
    onOpenDrawer: () -> Unit,
    onPrevChannel: () -> Unit,
    onNextChannel: () -> Unit,
    onReconnect: () -> Unit,
) {
    var showChrome by remember { mutableStateOf(true) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        VideoStage(
            state = state,
            player = player,
            modifier = Modifier.fillMaxSize(),
            onToggleFullscreen = onExitFullscreen,
        )

        if (showChrome) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmallChipButton("退出全屏", onClick = onExitFullscreen)
                SmallChipButton("☰ 频道", onClick = onOpenDrawer)
                Text(
                    text = state.nowTitle,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                SmallChipButton("⏮", onClick = onPrevChannel)
                SmallChipButton("🔁", onClick = onReconnect)
                SmallChipButton("⏭", onClick = onNextChannel)
                SmallChipButton("隐藏栏", onClick = { showChrome = false })
            }
        } else {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { showChrome = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("显示控制", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun SmallChipButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(Color.White.copy(alpha = 0.14f))
            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(text, color = Color.White, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun BottomActionBar(
    isCompact: Boolean,
    onPrevChannel: () -> Unit,
    onReconnect: () -> Unit,
    onCopyStream: () -> Unit,
    onOpenDiag: () -> Unit,
    onNextChannel: () -> Unit,
) {
    val actions = listOf(
        Triple("⏮", "上一台", onPrevChannel),
        Triple("🔁", "重连", onReconnect),
        Triple("📋", "复制流", onCopyStream),
        Triple("🩺", "诊断", onOpenDiag),
        Triple("⏭", "下一台", onNextChannel),
    )
    HorizontalDivider(color = BorderColor, thickness = 1.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgSidebar.copy(alpha = 0.94f))
            .navigationBarsPadding()
            .padding(horizontal = if (isCompact) 8.dp else 16.dp, vertical = if (isCompact) 6.dp else 8.dp),
        horizontalArrangement = if (isCompact) Arrangement.spacedBy(5.dp) else Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEach { (icon, label, action) ->
            val btnModifier = (if (isCompact) Modifier.weight(1f) else Modifier)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .border(1.dp, BorderColor, RoundedCornerShape(8.dp))
                .clickable(onClick = action)
                .padding(horizontal = if (isCompact) 2.dp else 14.dp, vertical = if (isCompact) 6.dp else 7.dp)

            if (isCompact) {
                Column(
                    modifier = btnModifier,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(icon, fontSize = 14.sp, lineHeight = 16.sp)
                    Text(label, color = TextMain, fontSize = 11.sp, maxLines = 1)
                }
            } else {
                Row(
                    modifier = btnModifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(icon, fontSize = 13.sp)
                    Text(label, color = TextMain, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ChannelSidebar(
    state: PlayerUiState,
    modifier: Modifier = Modifier,
    onSearchChange: (String) -> Unit,
    onToggleGroup: (String) -> Unit,
    onToggleAllGroups: (Boolean) -> Unit,
    onRefreshChannels: () -> Unit,
    onOpenSub: () -> Unit,
    onOpenNodes: () -> Unit,
    onSelectChannel: (ChannelItem) -> Unit,
) {
    val grouped = state.groupedChannels
    val isSearching = state.searchQuery.isNotBlank()
    val activeNode = state.activeNode

    Column(
        modifier = modifier.background(BgSidebar),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("📺 IPTV 工作台", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(GreenOk.copy(alpha = 0.16f))
                            .border(1.dp, GreenOk.copy(alpha = 0.36f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text("4H优选", color = GreenLight, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                IconButton(
                    onClick = onRefreshChannels,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新列表", tint = TextMain, modifier = Modifier.size(18.dp))
                }
            }

            // Active Proxy Node Quick Card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AccentBlue.copy(alpha = 0.14f))
                    .border(1.dp, AccentSky.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenNodes)
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val label = if (state.proxyCoreAvailable && activeNode != null) {
                    "🚀 ${activeNode.name}"
                } else {
                    "🌐 直连模式 (点击管理节点)"
                }
                val lat = if (state.proxyCoreAvailable && activeNode != null) {
                    activeNode.latencyMs?.let { "${it}ms" } ?: "切换"
                } else "节点"

                Text(
                    text = label,
                    color = TextMain,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "$lat ▾",
                    color = GreenLight,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("搜索可用频道...", color = TextMuted, fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(17.dp)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentBlue,
                    unfocusedBorderColor = BorderColor,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = AccentSky,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SidebarToolChip("全部展开", Modifier.weight(1f)) { onToggleAllGroups(true) }
                SidebarToolChip("全部折叠", Modifier.weight(1f)) { onToggleAllGroups(false) }
                SidebarToolChip("⚙️ 源/订阅", Modifier.weight(1f), onClick = onOpenSub)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.03f))
                    .border(1.dp, BorderColor, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Text(
                    text = state.probeBannerText(),
                    color = TextMuted,
                    fontSize = 11.sp,
                )
            }
        }

        HorizontalDivider(color = BorderColor, thickness = 1.dp)

        if (state.isLoadingChannels && grouped.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AccentBlue, modifier = Modifier.size(28.dp))
            }
        } else if (grouped.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(20.dp)) {
                Text("没有匹配的频道", color = TextMuted, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                grouped.forEach { (groupName, channels) ->
                    val isCollapsed = !isSearching && (groupName in state.collapsedGroups)
                    item(key = "header_$groupName") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.04f))
                                .clickable { onToggleGroup(groupName) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${if (isCollapsed) "▶" else "▼"} $groupName",
                                color = Color(0xFFD1D5DB),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = channels.size.toString(),
                                color = TextMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }

                    if (!isCollapsed) {
                        items(
                            items = channels,
                            key = { ch -> "${groupName}_${ch.name}_${ch.url}" },
                        ) { ch ->
                            val isActive = state.currentChannel?.url == ch.url && state.currentChannel.name == ch.name
                            ChannelRow(
                                channel = ch,
                                isActive = isActive,
                                onClick = { onSelectChannel(ch) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarToolChip(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, BorderColor, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = TextMuted, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun ChannelRow(
    channel: ChannelItem,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (isActive) AccentSoft else Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("TV", color = TextMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            text = channel.name,
            color = if (isActive) Color(0xFF93C5FD) else Color(0xFFE5E7EB),
            fontSize = 13.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val badge = channel.badgeInfo()
        if (badge != null) {
            val (badgeText, kind) = badge
            val (bBg, bFg) = when (kind) {
                BadgeKind.GREEN -> GreenOk.copy(alpha = 0.16f) to GreenLight
                BadgeKind.SPEED -> AccentBlue.copy(alpha = 0.18f) to Color(0xFF93C5FD)
                BadgeKind.PIN -> AmberWarn.copy(alpha = 0.20f) to Color(0xFFFBBF24)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(bBg)
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(badgeText, color = bFg, fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ProxyNodesDialog(
    state: PlayerUiState,
    onSelectNode: (String) -> Unit,
    onRetestAll: () -> Unit,
    onAddNodes: (String) -> Unit,
    onDeleteNode: (String) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit,
) {
    var inputText by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(BgPanel)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("🚀 代理节点管理与延迟优选", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = TextMuted)
                }
            }

            if (!state.proxyCoreAvailable) {
                Text(
                    text = "⚠️ 当前构建未检测到内置 libsingbox.so，节点仅作保存展示。",
                    color = AmberWarn,
                    fontSize = 11.sp,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                state.proxyNodes.forEach { node ->
                    ProxyNodeCard(
                        node = node,
                        isActive = node.id == state.activeNodeId,
                        onSelect = { onSelectNode(node.id) },
                        onDelete = { onDeleteNode(node.id) },
                    )
                }
            }

            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = { Text("粘贴新节点 (hysteria2://, vless://, vmess://, trojan://, ss://) 或订阅链接", fontSize = 11.sp) },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentBlue,
                    unfocusedBorderColor = BorderColor,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        onAddNodes(inputText)
                        inputText = ""
                    },
                    enabled = inputText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.14f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("➕ 导入节点", fontSize = 12.sp, color = TextMain)
                }
                Button(
                    onClick = onResetDefaults,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.08f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("恢复默认", fontSize = 11.sp, color = TextMuted)
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = onRetestAll,
                    enabled = !state.isTestingNodes,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(if (state.isTestingNodes) "测速中..." else "⚡ 重测优选", fontSize = 12.sp, color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun ProxyNodeCard(
    node: ProxyNode,
    isActive: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val bg = if (isActive) AccentBlue.copy(alpha = 0.2f) else Color.Black.copy(alpha = 0.25f)
    val border = if (isActive) AccentSky else BorderColor
    val latencyText = when {
        node.latencyMs != null -> "${node.latencyMs} ms"
        !node.lastError.isNullOrBlank() -> "超时"
        else -> "待测"
    }
    val latColor = when {
        node.latencyMs == null -> TextMuted
        node.latencyMs <= 180 -> GreenLight
        node.latencyMs <= 450 -> AmberWarn
        else -> RedErr
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onSelect)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = (if (isActive) "✓ " else "") + node.name,
                color = TextMain,
                fontSize = 13.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${node.protocol.uppercase()} · ${node.server}:${if (node.serverPorts.isNotBlank()) node.serverPorts else node.port}",
                color = TextMuted,
                fontSize = 10.sp,
            )
        }
        Text(
            text = latencyText,
            color = latColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
            Icon(Icons.Default.Delete, contentDescription = "删除节点", tint = TextMuted, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun SubscriptionDialog(
    feedUrl: String,
    onFeedUrlChange: (String) -> Unit,
    onApplyFeed: () -> Unit,
    onCopyM3uExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(BgPanel)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("⚙️ 云端巡检源与订阅导出", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = TextMuted)
                }
            }

            Text("4H GitHub Actions 巡检清单 Raw JSON 地址：", color = TextMain, fontSize = 12.sp)
            OutlinedTextField(
                value = feedUrl,
                onValueChange = onFeedUrlChange,
                placeholder = { Text("https://raw.githubusercontent.com/<用户>/<仓库>/main/data/channels_verified.json", fontSize = 11.sp) },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentBlue,
                    unfocusedBorderColor = BorderColor,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                Button(
                    onClick = onCopyM3uExport,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("📋 复制原生M3U", fontSize = 12.sp, color = TextMain)
                }
                Button(
                    onClick = onApplyFeed,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("保存并刷新列表", fontSize = 12.sp, color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsDialog(
    diagText: String,
    isRunning: Boolean,
    onRefresh: () -> Unit,
    onOpenNodes: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(BgPanel)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("🩺 代理链路与测速诊断", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = TextMuted)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp, max = 280.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.38f))
                    .border(1.dp, BorderColor, RoundedCornerShape(10.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(
                    text = diagText,
                    color = Color(0xFFD1D5DB),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 18.sp,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                Button(
                    onClick = onOpenNodes,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("🚀 切换节点", fontSize = 12.sp, color = TextMain)
                }
                Button(
                    onClick = onRefresh,
                    enabled = !isRunning,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(if (isRunning) "检测中..." else "🚀 刷新测速", fontSize = 12.sp, color = Color.White)
                }
            }
        }
    }
}
