package com.mytv.iptvplayer.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.MediaCodecList
import android.net.Uri
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.mytv.iptvplayer.data.ChannelItem
import com.mytv.iptvplayer.data.IptvRepository
import com.mytv.iptvplayer.data.NetworkClient
import com.mytv.iptvplayer.data.OxaxResolver
import com.mytv.iptvplayer.data.ProbeMeta
import com.mytv.iptvplayer.data.ProxyNode
import com.mytv.iptvplayer.data.ProxyUriParser
import com.mytv.iptvplayer.proxy.SingBoxManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StatusState {
    IDLE,
    LOADING,
    PLAYING,
    ERROR,
}

data class PlayerUiState(
    val isLoggedIn: Boolean = false,
    val isLoggingIn: Boolean = false,
    val loginError: String? = null,
    val feedUrl: String = IptvRepository.DEFAULT_FEED_URL,
    val password: String = "",
    val rememberLogin: Boolean = true,

    val isBootstrappingProxy: Boolean = false,
    val proxyBootstrapMessage: String = "正在启动本地代理引擎...",
    val proxyCoreAvailable: Boolean = false,
    val proxyNodes: List<ProxyNode> = emptyList(),
    val activeNodeId: String? = null,
    val isTestingNodes: Boolean = false,
    val showNodeDialog: Boolean = false,

    val isLoadingChannels: Boolean = false,
    val allChannels: List<ChannelItem> = emptyList(),
    val searchQuery: String = "",
    val collapsedGroups: Set<String> = emptySet(),
    val currentChannel: ChannelItem? = null,
    val probeMeta: ProbeMeta = ProbeMeta(),

    val statusState: StatusState = StatusState.IDLE,
    val statusText: String = "就绪",
    val nowTitle: String = "请选择频道开始播放",
    val showOverlay: Boolean = true,
    val overlayText: String = "👈 请点击「频道列表」选择一个电视频道",
    val overlaySpinning: Boolean = false,

    val isDrawerOpen: Boolean = false,
    val isTabletSidebarVisible: Boolean = true,
    val isFullscreen: Boolean = false,
    val showSubDialog: Boolean = false,
    val showDiagDialog: Boolean = false,
    val diagText: String = "点击下方按钮开始检测...",
    val isDiagRunning: Boolean = false,
) {
    val activeNode: ProxyNode?
        get() = proxyNodes.firstOrNull { it.id == activeNodeId }

    val filteredChannels: List<ChannelItem>
        get() {
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            return if (q.isEmpty()) allChannels
            else allChannels.filter {
                it.name.lowercase(Locale.ROOT).contains(q) || it.group.lowercase(Locale.ROOT).contains(q)
            }
        }

    val groupedChannels: Map<String, List<ChannelItem>>
        get() = filteredChannels.groupBy { it.group.ifBlank { "默认分组" } }

    fun probeBannerText(): String {
        val dt = if (probeMeta.testedAt > 0L) {
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(probeMeta.testedAt * 1000L))
        } else {
            "内置精选"
        }
        val ox = "${probeMeta.oxaxPassedCount}/${probeMeta.oxaxTotalScanned}"
        val ex = "${probeMeta.passedCount}/${probeMeta.totalScanned}"
        return "✅ 4H云端巡检 ($dt)：精选TV $ox | 附加 $ex"
    }
}

@OptIn(UnstableApi::class)
class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = IptvRepository(application)
    private val singBox = SingBoxManager(application)
    private val hevcSupported: Boolean = checkDeviceHevcSupport()

    private val directClient: OkHttpClient = NetworkClient.createOkHttpClient(application, null)

    @Volatile
    private var activeHttpClient: OkHttpClient = directClient

    // Dynamic Call.Factory routes ExoPlayer immediately through whichever proxy port is selected
    // and applies upstream-specific headers required for continuous TS / Oxax playback.
    private val dynamicCallFactory = Call.Factory { req ->
        val host = req.url.host
        val currentCh = _uiState.value.currentChannel
        val isOxaxReq = host.contains("oxax.tv", ignoreCase = true) || currentCh?.isOxax == true
        val finalReq = when {
            host.contains("ns1026264", ignoreCase = true) -> {
                req.newBuilder()
                    .header("User-Agent", "VLC/3.0.18 LibVLC/3.0.18")
                    .build()
            }
            isOxaxReq -> {
                req.newBuilder()
                    .header("User-Agent", OxaxResolver.OXAX_UA)
                    .header("Referer", "https://oxax.tv/")
                    .header("Origin", "https://oxax.tv")
                    .build()
            }
            else -> req
        }
        activeHttpClient.newCall(finalReq)
    }

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            feedUrl = repo.getSavedFeedUrl(),
            rememberLogin = repo.isRememberEnabled(),
            proxyNodes = repo.getProxyNodes(),
            activeNodeId = repo.getSelectedNodeId(),
            proxyCoreAvailable = singBox.hasBinary(),
        )
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val streamErrorPolicy = object : DefaultLoadErrorHandlingPolicy(6) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val ex = loadErrorInfo.exception
            if (ex is HttpDataSource.InvalidResponseCodeException && ex.responseCode in setOf(401, 403, 404, 410)) {
                return C.TIME_UNSET
            }
            return (loadErrorInfo.errorCount * 500L).coerceAtMost(2_000L)
        }
    }

    private val hlsMediaSourceFactory: HlsMediaSource.Factory by lazy {
        val dataSourceFactory = OkHttpDataSource.Factory(dynamicCallFactory)
            .setUserAgent(OxaxResolver.OXAX_UA)
        val tsFlags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
        HlsMediaSource.Factory(dataSourceFactory)
            .setExtractorFactory(DefaultHlsExtractorFactory(tsFlags, true))
            .setAllowChunklessPreparation(true)
            .setLoadErrorHandlingPolicy(streamErrorPolicy)
    }

    val player: ExoPlayer = buildExoPlayer(application)

    private var playJob: Job? = null
    private var retryJob: Job? = null
    private var retryCount = 0
    private var manualPaused = false
    private var lastPlaybackFailure = "网络波动或源响应超时"

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val ch = _uiState.value.currentChannel ?: return
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    _uiState.update {
                        it.copy(
                            statusState = StatusState.LOADING,
                            statusText = "缓冲直播流中...",
                        )
                    }
                }
                Player.STATE_READY -> {
                    if (player.playWhenReady) {
                        retryCount = 0
                        _uiState.update {
                            it.copy(
                                statusState = StatusState.PLAYING,
                                statusText = if (ch.isHevc) "HEVC 直出播放中" else "代理直连播放中",
                                showOverlay = false,
                                overlaySpinning = false,
                            )
                        }
                    }
                }
                Player.STATE_ENDED -> {
                    if (!manualPaused) {
                        scheduleReconnect("上游断流，自动续连")
                    }
                }
                Player.STATE_IDLE -> Unit
            }
        }

        override fun onRenderedFirstFrame() {
            val ch = _uiState.value.currentChannel ?: return
            retryCount = 0
            _uiState.update {
                it.copy(
                    statusState = StatusState.PLAYING,
                    statusText = if (ch.isHevc) "HEVC 直出播放中" else "代理直连播放中",
                    showOverlay = false,
                    overlaySpinning = false,
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0 && player.playbackState == Player.STATE_READY) {
                _uiState.update { it.copy(showOverlay = false, overlaySpinning = false) }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val detail = describePlaybackError(error)
            lastPlaybackFailure = detail
            scheduleReconnect(detail)
        }
    }

    private fun describePlaybackError(error: PlaybackException): String {
        val cause = error.cause
        return when {
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> {
                "解码异常（流分片损坏或硬解不兼容）"
            }
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> {
                "流封装解析异常（上游切片异常）"
            }
            cause is HttpDataSource.InvalidResponseCodeException -> {
                "上游返回 HTTP ${cause.responseCode}"
            }
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> {
                "代理链路超时或源响应中断"
            }
            else -> "网络波动或源响应超时 (${error.errorCodeName})"
        }
    }

    init {
        player.addListener(playerListener)
        if (repo.isUnlocked()) {
            _uiState.update { it.copy(isLoggedIn = true) }
            bootstrapProxyAndChannels()
        }
    }

    private fun buildExoPlayer(context: Context): ExoPlayer {
        val dataSourceFactory = OkHttpDataSource.Factory(dynamicCallFactory)
            .setUserAgent(OxaxResolver.OXAX_UA)
        val tsFlags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setTsExtractorFlags(tsFlags)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
            .setLoadErrorHandlingPolicy(streamErrorPolicy)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 4_500, 6_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)

        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    private fun checkDeviceHevcSupport(): Boolean {
        return runCatching {
            val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            infos.any { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(MimeTypes.VIDEO_H265, ignoreCase = true) }
            }
        }.getOrDefault(true)
    }

    fun updateFeedUrl(url: String) {
        _uiState.update { it.copy(feedUrl = url) }
        repo.saveFeedUrl(url)
    }

    fun updatePassword(pwd: String) {
        _uiState.update { it.copy(password = pwd, loginError = null) }
    }

    fun updateRememberLogin(remember: Boolean) {
        _uiState.update { it.copy(rememberLogin = remember) }
    }

    fun login() {
        val state = _uiState.value
        if (!repo.verifyPasswordLocal(state.password)) {
            _uiState.update { it.copy(loginError = "访问密码错误，请重新输入") }
            return
        }
        repo.saveFeedUrl(state.feedUrl)
        repo.saveUnlockState(unlocked = true, remember = state.rememberLogin)
        _uiState.update {
            it.copy(
                isLoggedIn = true,
                loginError = null,
            )
        }
        bootstrapProxyAndChannels()
    }

    fun logout() {
        playJob?.cancel()
        retryJob?.cancel()
        player.stop()
        player.clearMediaItems()
        singBox.stop()
        activeHttpClient = directClient
        OxaxResolver.clearCache()
        repo.clearUnlockState()
        _uiState.update {
            PlayerUiState(
                feedUrl = repo.getSavedFeedUrl(),
                rememberLogin = repo.isRememberEnabled(),
                proxyNodes = repo.getProxyNodes(),
                activeNodeId = repo.getSelectedNodeId(),
                proxyCoreAvailable = singBox.hasBinary(),
            )
        }
    }

    /**
     * Startup pipeline:
     * 1) Launch embedded sing-box local loopback proxy ports (127.0.0.1:1810x)
     * 2) Probe all configured nodes concurrently and select lowest-latency node
     * 3) Load verified channel list (remote GitHub Actions JSON -> fallback bundled seed)
     */
    fun bootstrapProxyAndChannels() {
        viewModelScope.launch {
            val nodes = _uiState.value.proxyNodes.ifEmpty { repo.getProxyNodes() }
            _uiState.update {
                it.copy(
                    isBootstrappingProxy = true,
                    proxyBootstrapMessage = "正在启动本地代理内核并测速筛选最低延迟节点...",
                    proxyNodes = nodes,
                )
            }

            val started = singBox.startWithNodes(nodes)
            if (started) {
                val results = singBox.probeAllNodes(nodes, directClient)
                val updatedNodes = nodes.map { node ->
                    val r = results.firstOrNull { it.nodeId == node.id }
                    node.copy(latencyMs = r?.latencyMs, lastError = r?.error)
                }
                val best = updatedNodes
                    .filter { it.latencyMs != null }
                    .minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
                    ?: updatedNodes.firstOrNull()

                if (best != null) {
                    applySelectedNode(best.id, updatedNodes)
                } else {
                    _uiState.update { it.copy(proxyNodes = updatedNodes, proxyCoreAvailable = true) }
                }
            } else {
                activeHttpClient = directClient
                _uiState.update {
                    it.copy(
                        proxyCoreAvailable = false,
                        activeNodeId = null,
                        proxyBootstrapMessage = "未检测到内置代理核心，已进入直连模式...",
                    )
                }
            }

            _uiState.update { it.copy(proxyBootstrapMessage = "正在获取最新 4 小时巡检频道清单...") }
            loadChannelsInternal()
            _uiState.update { it.copy(isBootstrappingProxy = false) }
        }
    }

    private fun applySelectedNode(nodeId: String, nodesList: List<ProxyNode> = _uiState.value.proxyNodes) {
        val port = singBox.getPortForNode(nodeId)
        activeHttpClient = if (port != null) {
            NetworkClient.createOkHttpClient(getApplication(), port)
        } else {
            directClient
        }
        repo.saveSelectedNodeId(nodeId)
        OxaxResolver.clearCache()
        _uiState.update {
            it.copy(
                proxyCoreAvailable = port != null,
                proxyNodes = nodesList,
                activeNodeId = nodeId,
            )
        }
    }

    fun selectProxyNode(nodeId: String) {
        val node = _uiState.value.proxyNodes.firstOrNull { it.id == nodeId } ?: return
        if (!singBox.hasBinary()) {
            toast("当前安装包未含代理核心，无法切换")
            return
        }
        applySelectedNode(nodeId)
        toast("已切换线路：${node.name}")
        _uiState.value.currentChannel?.let { playChannel(it, closeDrawerAfter = false) }
    }

    fun retestAllProxyNodes(autoPickBest: Boolean = true) {
        viewModelScope.launch {
            val nodes = _uiState.value.proxyNodes
            if (nodes.isEmpty()) return@launch
            _uiState.update { it.copy(isTestingNodes = true) }
            val started = if (singBox.getPortForNode(nodes.first().id) == null) {
                singBox.startWithNodes(nodes)
            } else true

            if (!started) {
                _uiState.update { it.copy(isTestingNodes = false, proxyCoreAvailable = false) }
                toast("未找到本地代理内核 (libsingbox.so)")
                return@launch
            }

            val results = singBox.probeAllNodes(nodes, directClient)
            val updated = nodes.map { node ->
                val r = results.firstOrNull { it.nodeId == node.id }
                node.copy(latencyMs = r?.latencyMs, lastError = r?.error)
            }
            if (autoPickBest) {
                val best = updated.filter { it.latencyMs != null }.minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
                if (best != null) {
                    applySelectedNode(best.id, updated)
                    toast("已优选延迟最低节点：${best.name} (${best.latencyMs}ms)")
                } else {
                    _uiState.update { it.copy(proxyNodes = updated) }
                    toast("所有节点测速超时，请检查网络")
                }
            } else {
                _uiState.update { it.copy(proxyNodes = updated) }
            }
            _uiState.update { it.copy(isTestingNodes = false) }
        }
    }

    fun addNodesFromInput(rawInput: String) {
        val text = rawInput.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            val parsed = if (text.startsWith("http://") || text.startsWith("https://")) {
                toast("正在拉取订阅...")
                repo.fetchSubscriptionText(text, activeHttpClient).getOrElse { err ->
                    toast(err.message ?: "订阅拉取失败")
                    emptyList()
                }
            } else {
                ProxyUriParser.parseBatch(text)
            }

            if (parsed.isEmpty()) {
                toast("未识别到有效的代理节点链接 (支持 hysteria2 / vless / vmess / trojan / ss)")
                return@launch
            }

            val existing = _uiState.value.proxyNodes.toMutableList()
            var added = 0
            for (n in parsed) {
                if (existing.none { it.rawUri == n.rawUri }) {
                    existing.add(n)
                    added++
                }
            }
            repo.saveProxyNodes(existing)
            _uiState.update { it.copy(proxyNodes = existing) }
            toast("成功添加 $added 个节点，正在重测延迟...")
            singBox.startWithNodes(existing)
            retestAllProxyNodes(autoPickBest = true)
        }
    }

    fun deleteProxyNode(nodeId: String) {
        val current = _uiState.value.proxyNodes.filterNot { it.id == nodeId }
        if (current.isEmpty()) {
            toast("至少保留 1 个节点")
            return
        }
        repo.saveProxyNodes(current)
        _uiState.update { it.copy(proxyNodes = current) }
        if (_uiState.value.activeNodeId == nodeId) {
            applySelectedNode(current.first().id, current)
        }
    }

    fun resetDefaultNodes() {
        val defaults = ProxyUriParser.defaultNodes()
        repo.saveProxyNodes(defaults)
        _uiState.update { it.copy(proxyNodes = defaults) }
        viewModelScope.launch {
            singBox.startWithNodes(defaults)
            retestAllProxyNodes(autoPickBest = true)
        }
    }

    fun openNodeDialog() {
        _uiState.update { it.copy(showNodeDialog = true) }
    }

    fun loadChannels() {
        viewModelScope.launch {
            loadChannelsInternal()
        }
    }

    private suspend fun loadChannelsInternal() {
        val state = _uiState.value
        _uiState.update {
            it.copy(
                isLoadingChannels = true,
                statusState = StatusState.LOADING,
                statusText = "加载精选列表...",
            )
        }

        val remote = if (state.feedUrl.isNotBlank()) {
            repo.fetchRemoteFeed(state.feedUrl, activeHttpClient).getOrNull()
        } else null

        val resp = remote ?: repo.loadSeedChannels()
        if (resp == null || resp.channels.isEmpty()) {
            _uiState.update {
                it.copy(
                    isLoadingChannels = false,
                    statusState = StatusState.ERROR,
                    statusText = "频道列表为空",
                )
            }
            return
        }

        val visible = resp.channels.filter { !it.isHevc || hevcSupported }
        _uiState.update { cur ->
            val defaultTitle = if (cur.currentChannel == null && visible.isNotEmpty()) {
                "共 ${visible.size} 个精选频道 · 点击播放"
            } else {
                cur.nowTitle
            }
            cur.copy(
                isLoadingChannels = false,
                allChannels = visible,
                probeMeta = resp.probeMeta,
                statusState = if (cur.currentChannel == null) StatusState.IDLE else cur.statusState,
                statusText = if (cur.currentChannel == null) "共 ${visible.size} 个流畅频道" else cur.statusText,
                nowTitle = defaultTitle,
            )
        }
    }

    fun updateSearchQuery(q: String) {
        _uiState.update { it.copy(searchQuery = q) }
    }

    fun toggleGroup(group: String) {
        _uiState.update { cur ->
            val next = cur.collapsedGroups.toMutableSet()
            if (group in next) next.remove(group) else next.add(group)
            cur.copy(collapsedGroups = next)
        }
    }

    fun toggleAllGroups(expand: Boolean) {
        _uiState.update { cur ->
            val next = if (expand) emptySet() else cur.groupedChannels.keys.toSet()
            cur.copy(collapsedGroups = next)
        }
    }

    fun openDrawer() {
        _uiState.update { it.copy(isDrawerOpen = true) }
    }

    fun closeDrawer() {
        _uiState.update { it.copy(isDrawerOpen = false) }
    }

    fun toggleTabletSidebar() {
        _uiState.update { it.copy(isTabletSidebarVisible = !it.isTabletSidebarVisible) }
    }

    fun toggleFullscreen() {
        _uiState.update { it.copy(isFullscreen = !it.isFullscreen, isDrawerOpen = false) }
    }

    fun exitFullscreen() {
        _uiState.update { it.copy(isFullscreen = false) }
    }

    fun playChannel(channel: ChannelItem, closeDrawerAfter: Boolean = false) {
        playJob?.cancel()
        retryJob?.cancel()
        retryCount = 0
        manualPaused = false
        startPlaybackAsync(channel, closeDrawerAfter, forceResolveOxax = false)
    }

    private fun startPlaybackAsync(
        channel: ChannelItem,
        closeDrawerAfter: Boolean,
        forceResolveOxax: Boolean,
    ) {
        playJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    currentChannel = channel,
                    nowTitle = channel.name,
                    statusState = StatusState.LOADING,
                    statusText = if (channel.isOxax) "解析频道流地址中..." else "连接直播流中...",
                    showOverlay = true,
                    overlayText = if (channel.isOxax) "⚡ 正在通过当前代理节点解析直播流..." else "正在缓冲直播流...",
                    overlaySpinning = true,
                    isDrawerOpen = if (closeDrawerAfter) false else it.isDrawerOpen,
                )
            }

            val resolvedUrl = if (channel.isOxax || channel.url.startsWith("oxax://")) {
                val slug = channel.slug.ifBlank {
                    channel.url.removePrefix("oxax://").trim('/')
                }
                OxaxResolver.resolvePlayUrl(slug, activeHttpClient, forceResolveOxax).getOrElse { err ->
                    _uiState.update {
                        it.copy(
                            statusState = StatusState.ERROR,
                            statusText = "频道解析失败",
                            showOverlay = true,
                            overlayText = "⚠️ 解析失败：${err.message ?: "请尝试切换代理节点或重连"}",
                            overlaySpinning = false,
                        )
                    }
                    return@launch
                }
            } else {
                channel.directStreamUrl()
            }

            val mime = if (channel.isHlsStream()) MimeTypes.APPLICATION_M3U8 else MimeTypes.VIDEO_MP2T
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.parse(resolvedUrl))
                .setMimeType(mime)
                .build()
            player.stop()
            if (channel.isHlsStream()) {
                player.setMediaSource(hlsMediaSourceFactory.createMediaSource(mediaItem))
            } else {
                player.setMediaItem(mediaItem)
            }
            player.prepare()
            player.playWhenReady = true
        }
    }

    fun reloadCurrentChannel() {
        val ch = _uiState.value.currentChannel ?: return
        playJob?.cancel()
        retryJob?.cancel()
        retryCount = 0
        manualPaused = false
        startPlaybackAsync(ch, closeDrawerAfter = false, forceResolveOxax = true)
    }

    fun switchRelative(delta: Int) {
        val list = _uiState.value.filteredChannels.ifEmpty { _uiState.value.allChannels }
        if (list.isEmpty()) return
        val cur = _uiState.value.currentChannel
        val curIdx = if (cur == null) -1 else list.indexOfFirst { it.url == cur.url && it.name == cur.name }
        val nextIdx = if (curIdx == -1) 0 else ((curIdx + delta) % list.size + list.size) % list.size
        playChannel(list[nextIdx], closeDrawerAfter = false)
    }

    private fun scheduleReconnect(reason: String) {
        val ch = _uiState.value.currentChannel ?: return
        if (manualPaused) return
        if (retryCount >= 5) {
            _uiState.update {
                it.copy(
                    statusState = StatusState.ERROR,
                    statusText = lastPlaybackFailure,
                    showOverlay = true,
                    overlayText = "⚠️ $lastPlaybackFailure，请点击「重连」或切换代理节点",
                    overlaySpinning = false,
                )
            }
            return
        }
        retryCount++
        _uiState.update {
            it.copy(
                statusState = StatusState.LOADING,
                statusText = "$reason · 重连 ($retryCount/5)",
                showOverlay = true,
                overlayText = "🔄 $reason · 正在自动重连 ($retryCount/5)...",
                overlaySpinning = true,
            )
        }
        retryJob?.cancel()
        retryJob = viewModelScope.launch {
            delay(1200L)
            if (_uiState.value.currentChannel == ch && !manualPaused) {
                startPlaybackAsync(ch, closeDrawerAfter = false, forceResolveOxax = retryCount >= 1)
            }
        }
    }

    fun copyCurrentStreamUrl() {
        val ch = _uiState.value.currentChannel
        if (ch == null) {
            toast("请先选择一个频道")
            return
        }
        val streamUrl = ch.directStreamUrl()
        copyToClipboard("IPTV源地址", streamUrl)
        _uiState.update { it.copy(statusState = StatusState.PLAYING, statusText = "已复制原生流地址") }
        toast("已复制频道原生流地址到剪贴板")
    }

    fun openSubDialog() {
        _uiState.update { it.copy(showSubDialog = true) }
    }

    fun closeDialogs() {
        _uiState.update {
            it.copy(
                showSubDialog = false,
                showDiagDialog = false,
                showNodeDialog = false,
            )
        }
    }

    fun openDiagDialog() {
        _uiState.update { it.copy(showDiagDialog = true) }
        runDiagnostics()
    }

    fun runDiagnostics() {
        val state = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(isDiagRunning = true, diagText = "正在检测当前代理链路质量与吞吐速度...") }
            val active = state.activeNode
            val port = active?.let { singBox.getPortForNode(it.id) }
            val speedRes = repo.measureProxyThroughput(activeHttpClient)

            val sb = StringBuilder()
            sb.appendLine("🛡️ 代理模式：${if (port != null) "App 内置局部回环代理 (127.0.0.1:$port)" else "直连模式（未加载内核）"}")
            if (active != null) {
                val lat = active.latencyMs?.let { "${it} ms" } ?: (active.lastError ?: "未测试")
                sb.appendLine("🚀 当前节点：${active.name} (${active.protocol.uppercase()}) · 延迟 $lat")
            }
            sb.appendLine("🎬 设备硬解 HEVC：${if (hevcSupported) "支持" else "不支持（已自动隐藏）"}")
            sb.appendLine("📺 已加载频道：共 ${state.allChannels.size} 个 (${state.probeBannerText()})")
            sb.appendLine("🔗 远程清单地址：${state.feedUrl.ifBlank { "未配置（使用内置最新巡检库）" }}")
            sb.appendLine()
            speedRes.onSuccess { (ms, mbps) ->
                val formatted = String.format(Locale.US, "%.2f", mbps)
                sb.appendLine("⚡ 当前节点实测下行：$formatted Mbps（1MB 耗时 ${ms} ms）")
            }.onFailure {
                sb.appendLine("⚠️ 节点吞吐测速失败：${it.message}")
            }

            _uiState.update { it.copy(isDiagRunning = false, diagText = sb.toString().trim()) }
        }
    }

    fun exportAllChannelsM3u(): String {
        val sb = StringBuilder("#EXTM3U\n")
        for (ch in _uiState.value.allChannels) {
            if (ch.isOxax) continue
            sb.append("#EXTINF:-1 group-title=\"${ch.group}\",${ch.name}\n")
            sb.append("${ch.directStreamUrl()}\n")
        }
        return sb.toString()
    }

    fun copyM3uExport() {
        copyToClipboard("IPTV原生M3U", exportAllChannelsM3u())
        toast("已复制直连 M3U 清单")
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun toast(msg: String) {
        Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()
    }

    override fun onCleared() {
        playJob?.cancel()
        retryJob?.cancel()
        player.removeListener(playerListener)
        player.release()
        singBox.stop()
        super.onCleared()
    }
}
