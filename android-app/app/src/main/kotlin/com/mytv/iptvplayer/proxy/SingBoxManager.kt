package com.mytv.iptvplayer.proxy

import android.content.Context
import android.util.Log
import com.mytv.iptvplayer.data.ProxyNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class NodeTestResult(
    val nodeId: String,
    val latencyMs: Long?,
    val error: String? = null,
)

class SingBoxManager(private val context: Context) {
    private var process: Process? = null
    private var activePorts: Map<String, Int> = emptyMap()
    private val configFile = File(context.filesDir, "singbox_local.json")
    private val jsonPretty = Json { prettyPrint = true }

    fun hasBinary(): Boolean = resolveBinary()?.canExecute() == true

    private fun resolveBinary(): File? {
        val libDir = File(context.applicationInfo.nativeLibraryDir)
        val candidate = File(libDir, "libsingbox.so")
        return if (candidate.exists()) candidate else null
    }

    @Synchronized
    fun stop() {
        runCatching {
            process?.destroy()
            process = null
        }
        activePorts = emptyMap()
    }

    suspend fun startWithNodes(nodes: List<ProxyNode>): Boolean = withContext(Dispatchers.IO) {
        stop()
        val binary = resolveBinary()
        if (binary == null || !binary.exists()) {
            Log.w(TAG, "libsingbox.so not found in ${context.applicationInfo.nativeLibraryDir}")
            return@withContext false
        }
        if (nodes.isEmpty()) return@withContext false

        val portMap = LinkedHashMap<String, Int>()
        val inbounds = buildJsonArray {
            nodes.forEachIndexed { index, node ->
                val listenPort = BASE_LOCAL_PORT + index
                portMap[node.id] = listenPort
                add(buildJsonObject {
                    put("type", "mixed")
                    put("tag", "in_$index")
                    put("listen", "127.0.0.1")
                    put("listen_port", listenPort)
                })
            }
        }
        val outbounds = buildJsonArray {
            nodes.forEachIndexed { index, node ->
                add(node.toSingBoxOutbound("out_$index"))
            }
            add(buildJsonObject {
                put("type", "direct")
                put("tag", "direct")
            })
        }
        val rules = buildJsonArray {
            nodes.forEachIndexed { index, _ ->
                add(buildJsonObject {
                    put("inbound", buildJsonArray { add(JsonPrimitive("in_$index")) })
                    put("outbound", "out_$index")
                })
            }
        }

        val cfg = buildJsonObject {
            put("log", buildJsonObject { put("level", "warn") })
            put("inbounds", inbounds)
            put("outbounds", outbounds)
            put("route", buildJsonObject {
                put("rules", rules)
                put("final", "direct")
            })
        }
        configFile.writeText(jsonPretty.encodeToString(cfg))

        runCatching {
            val pb = ProcessBuilder(binary.absolutePath, "run", "-c", configFile.absolutePath)
                .directory(context.filesDir)
                .redirectErrorStream(true)
            val proc = pb.start()
            process = proc
            activePorts = portMap
            thread(isDaemon = true, name = "singbox-log") {
                runCatching {
                    proc.inputStream.bufferedReader().forEachLine { line ->
                        Log.d(TAG, line)
                    }
                }
            }
            delay(650L)
            true
        }.getOrElse { err ->
            Log.e(TAG, "Failed to start sing-box", err)
            false
        }
    }

    fun getPortForNode(nodeId: String): Int? = activePorts[nodeId]

    suspend fun probeAllNodes(
        nodes: List<ProxyNode>,
        baseClient: OkHttpClient,
    ): List<NodeTestResult> = coroutineScope {
        nodes.map { node ->
            async(Dispatchers.IO) {
                val port = activePorts[node.id]
                    ?: return@async NodeTestResult(node.id, null, "代理端口未启动")
                testSinglePort(node.id, port, baseClient)
            }
        }.awaitAll()
    }

    private fun testSinglePort(
        nodeId: String,
        localPort: Int,
        baseClient: OkHttpClient,
    ): NodeTestResult {
        val proxied = baseClient.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", localPort)))
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .build()

        val testUrls = listOf(
            "http://cp.cloudflare.com/generate_204",
            "https://oxax.tv/vz_spi.php",
        )
        var bestMs: Long? = null
        var lastErr: String? = null
        for (url in testUrls) {
            val t0 = System.nanoTime()
            val ok = runCatching {
                val req = Request.Builder().url(url).head().build()
                proxied.newCall(req).execute().use { resp ->
                    if (resp.code in 200..399) {
                        bestMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                    } else {
                        lastErr = "HTTP ${resp.code}"
                    }
                }
            }.onFailure { e ->
                lastErr = e.message ?: "连接失败"
            }
            if (ok.isSuccess && bestMs != null) break
        }
        return NodeTestResult(nodeId, bestMs, if (bestMs != null) null else lastErr)
    }

    companion object {
        private const val TAG = "SingBoxManager"
        private const val BASE_LOCAL_PORT = 18100
    }
}
