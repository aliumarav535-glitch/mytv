package com.mytv.iptvplayer.data

import android.content.Context
import com.mytv.iptvplayer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class IptvRepository(private val context: Context) {
    private val prefs = context.getSharedPreferences("iptv_serverless_prefs", Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun getSavedFeedUrl(): String =
        prefs.getString(KEY_FEED_URL, DEFAULT_FEED_URL)?.trim().orEmpty()

    fun saveFeedUrl(url: String) {
        prefs.edit().putString(KEY_FEED_URL, url.trim()).apply()
    }

    fun isRememberEnabled(): Boolean = prefs.getBoolean(KEY_REMEMBER, true)

    fun isUnlocked(): Boolean = prefs.getBoolean(KEY_UNLOCKED, false)

    fun verifyPasswordLocal(pwd: String): Boolean = pwd == APP_ACCESS_PASSWORD

    fun saveUnlockState(unlocked: Boolean, remember: Boolean) {
        prefs.edit()
            .putBoolean(KEY_REMEMBER, remember)
            .putBoolean(KEY_UNLOCKED, unlocked && remember)
            .apply()
    }

    fun clearUnlockState() {
        prefs.edit().putBoolean(KEY_UNLOCKED, false).apply()
    }

    fun getProxyNodes(): List<ProxyNode> {
        val raw = prefs.getString(KEY_NODES_JSON, null)
        if (!raw.isNullOrBlank()) {
            val parsed = runCatching { json.decodeFromString<List<ProxyNode>>(raw) }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
        }
        val defaults = ProxyUriParser.defaultNodes()
        saveProxyNodes(defaults)
        return defaults
    }

    fun saveProxyNodes(nodes: List<ProxyNode>) {
        prefs.edit().putString(KEY_NODES_JSON, json.encodeToString(nodes)).apply()
    }

    fun getSelectedNodeId(): String? = prefs.getString(KEY_SELECTED_NODE_ID, null)

    fun saveSelectedNodeId(nodeId: String) {
        prefs.edit().putString(KEY_SELECTED_NODE_ID, nodeId).apply()
    }

    fun loadSeedChannels(): ChannelsResponse? {
        return runCatching {
            context.resources.openRawResource(R.raw.channels_seed).bufferedReader().use { r ->
                val resp = json.decodeFromString<ChannelsResponse>(r.readText())
                if (resp.oxaxBks.isNotEmpty()) OxaxResolver.updateBks(resp.oxaxBks)
                resp
            }
        }.getOrNull()
    }

    suspend fun fetchRemoteFeed(feedUrl: String, client: OkHttpClient): Result<ChannelsResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = feedUrl.trim()
                if (!target.startsWith("http://") && !target.startsWith("https://")) {
                    throw IllegalArgumentException("未配置远程清单地址，使用本地内置精选源")
                }
                val req = Request.Builder()
                    .url(target)
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("拉取清单失败: HTTP ${resp.code}")
                    val body = resp.body?.string().orEmpty()
                    val parsed = json.decodeFromString<ChannelsResponse>(body)
                    if (parsed.oxaxBks.isNotEmpty()) OxaxResolver.updateBks(parsed.oxaxBks)
                    parsed
                }
            }
        }

    suspend fun fetchSubscriptionText(subUrl: String, client: OkHttpClient): Result<List<ProxyNode>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(subUrl.trim())
                    .header("User-Agent", "v2rayNG/1.8.23")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("订阅拉取失败: HTTP ${resp.code}")
                    val text = resp.body?.string().orEmpty()
                    val nodes = ProxyUriParser.parseBatch(text)
                    if (nodes.isEmpty()) error("订阅中未解析到可用节点链接")
                    nodes
                }
            }
        }

    suspend fun measureProxyThroughput(client: OkHttpClient): Result<Pair<Long, Double>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val t0 = System.nanoTime()
                val req = Request.Builder()
                    .url("https://speed.cloudflare.com/__down?bytes=1048576")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("测速响应 HTTP ${resp.code}")
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    val ms = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                    val mbps = (bytes.size * 8.0) / (ms / 1000.0) / 1_000_000.0
                    ms to mbps
                }
            }
        }

    companion object {
        val APP_ACCESS_PASSWORD: String
            get() = com.mytv.iptvplayer.BuildConfig.APP_PASSWORD.ifBlank { "0516" }
        const val DEFAULT_FEED_URL = "https://raw.githubusercontent.com/aliumarav535-glitch/mytv/main/data/channels_verified.json"
        private const val KEY_FEED_URL = "feed_url"
        private const val KEY_REMEMBER = "remember_unlock"
        private const val KEY_UNLOCKED = "unlocked"
        private const val KEY_NODES_JSON = "proxy_nodes_json"
        private const val KEY_SELECTED_NODE_ID = "selected_node_id"
    }
}
