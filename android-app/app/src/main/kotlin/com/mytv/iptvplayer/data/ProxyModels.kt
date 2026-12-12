package com.mytv.iptvplayer.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.ByteString.Companion.decodeBase64
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

@Serializable
data class ProxyNode(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val protocol: String,
    val rawUri: String,
    val server: String,
    val port: Int,
    val serverPorts: String = "",
    val hopInterval: String = "30s",
    val password: String = "",
    val sni: String = "",
    val insecure: Boolean = false,
    val pinSha256: String = "",
    val network: String = "tcp",
    val security: String = "tls",
    val path: String = "",
    val hostHeader: String = "",
    val publicKey: String = "",
    val shortId: String = "",
    val fingerprint: String = "",
    val flow: String = "",
    val method: String = "",
    val alterId: Int = 0,
    val latencyMs: Long? = null,
    val lastError: String? = null,
) {
    fun toSingBoxOutbound(tag: String): JsonObject {
        return when (protocol.lowercase()) {
            "hysteria2", "hy2" -> buildJsonObject {
                put("type", "hysteria2")
                put("tag", tag)
                put("server", server)
                // Always use primary server_port: UDP port hopping across wide ranges causes
                // H3 stream resets / ISP NAT drops on mobile networks in sing-box.
                put("server_port", port)
                // Provide target bandwidth so Hysteria2 Brutal congestion control activates
                // instead of falling back to throttled BBR.
                put("up_mbps", 30)
                put("down_mbps", 150)
                put("password", password)
                put("tls", buildJsonObject {
                    put("enabled", true)
                    if (sni.isNotBlank()) put("server_name", sni)
                    put("insecure", insecure)
                })
            }

            "trojan" -> buildJsonObject {
                put("type", "trojan")
                put("tag", tag)
                put("server", server)
                put("server_port", port)
                put("password", password)
                put("tls", buildTlsJson())
                putTransport(this)
            }

            "vless" -> buildJsonObject {
                put("type", "vless")
                put("tag", tag)
                put("server", server)
                put("server_port", port)
                put("uuid", password)
                if (flow.isNotBlank()) put("flow", flow)
                if (security != "none") put("tls", buildTlsJson())
                putTransport(this)
            }

            "vmess" -> buildJsonObject {
                put("type", "vmess")
                put("tag", tag)
                put("server", server)
                put("server_port", port)
                put("uuid", password)
                put("alter_id", alterId)
                put("security", method.ifBlank { "auto" })
                if (security == "tls") put("tls", buildTlsJson())
                putTransport(this)
            }

            "ss", "shadowsocks" -> buildJsonObject {
                put("type", "shadowsocks")
                put("tag", tag)
                put("server", server)
                put("server_port", port)
                put("method", method.ifBlank { "aes-256-gcm" })
                put("password", password)
            }

            "socks", "socks5" -> buildJsonObject {
                put("type", "socks")
                put("tag", tag)
                put("server", server)
                put("server_port", port)
                put("version", "5")
                if (password.isNotBlank()) put("password", password)
            }

            else -> buildJsonObject {
                put("type", "direct")
                put("tag", tag)
            }
        }
    }

    private fun buildTlsJson(): JsonObject = buildJsonObject {
        put("enabled", true)
        if (sni.isNotBlank()) put("server_name", sni)
        put("insecure", insecure)
        if (fingerprint.isNotBlank()) {
            put("utls", buildJsonObject {
                put("enabled", true)
                put("fingerprint", fingerprint)
            })
        }
        if (security == "reality" && publicKey.isNotBlank()) {
            put("reality", buildJsonObject {
                put("enabled", true)
                put("public_key", publicKey)
                if (shortId.isNotBlank()) put("short_id", shortId)
            })
        }
    }

    private fun putTransport(builder: kotlinx.serialization.json.JsonObjectBuilder) {
        when (network.lowercase()) {
            "ws" -> builder.put("transport", buildJsonObject {
                put("type", "ws")
                if (path.isNotBlank()) put("path", path)
                if (hostHeader.isNotBlank()) {
                    put("headers", buildJsonObject { put("Host", hostHeader) })
                }
            })
            "grpc" -> builder.put("transport", buildJsonObject {
                put("type", "grpc")
                if (path.isNotBlank()) put("service_name", path)
            })
            "http", "h2" -> builder.put("transport", buildJsonObject {
                put("type", "http")
                if (path.isNotBlank()) put("path", path)
                if (hostHeader.isNotBlank()) {
                    put("host", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(hostHeader)) })
                }
            })
        }
    }
}

object ProxyUriParser {
    fun defaultNodes(): List<ProxyNode> {
        val b64 = com.mytv.iptvplayer.BuildConfig.DEFAULT_NODES_B64.trim()
        if (b64.isEmpty()) return emptyList()
        return parseBatch(b64).mapIndexed { idx, node ->
            node.copy(id = "default_$idx")
        }
    }

    fun parseBatch(rawText: String): List<ProxyNode> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return emptyList()
        val decoded = if (!trimmed.contains("://")) {
            decodeB64(trimmed) ?: trimmed
        } else {
            trimmed
        }
        return decoded.lines()
            .map { it.trim() }
            .filter { it.contains("://") }
            .mapNotNull { parseSingle(it) }
    }

    fun parseSingle(rawUri: String): ProxyNode? {
        val line = rawUri.trim()
        return when {
            line.startsWith("hysteria2://", ignoreCase = true) || line.startsWith("hy2://", ignoreCase = true) ->
                parseHysteria2(line)
            line.startsWith("vless://", ignoreCase = true) ->
                parseVlessOrTrojan(line, "vless")
            line.startsWith("trojan://", ignoreCase = true) ->
                parseVlessOrTrojan(line, "trojan")
            line.startsWith("vmess://", ignoreCase = true) ->
                parseVmess(line)
            line.startsWith("ss://", ignoreCase = true) ->
                parseShadowsocks(line)
            else -> null
        }
    }

    private fun parseHysteria2(raw: String): ProxyNode? {
        return runCatching {
            val normalized = if (raw.startsWith("hy2://", true)) "hysteria2://" + raw.substring(6) else raw
            val uri = URI(normalized)
            val host = uri.host ?: return null
            val port = uri.port.takeIf { it > 0 } ?: 443
            val password = decode(uri.rawUserInfo ?: "")
            val params = parseQueryParams(uri.rawQuery)
            val sni = params["sni"].orEmpty()
            val insecure = params["insecure"] in listOf("1", "true", "TRUE")
            val pin = params["pinSHA256"].orEmpty()
            val mport = params["mport"].orEmpty().trim()
            val hopRange = if (mport.contains("-")) mport.replace("-", ":") else ""
            val remark = decode(uri.rawFragment ?: "").ifBlank { "$host:$port" }

            ProxyNode(
                name = remark,
                protocol = "hysteria2",
                rawUri = raw,
                server = host,
                port = port,
                serverPorts = hopRange,
                hopInterval = "30s",
                password = password,
                sni = sni,
                insecure = insecure,
                pinSha256 = pin,
            )
        }.getOrNull()
    }

    private fun parseVlessOrTrojan(raw: String, proto: String): ProxyNode? {
        return runCatching {
            val uri = URI(raw)
            val host = uri.host ?: return null
            val port = uri.port.takeIf { it > 0 } ?: 443
            val secret = decode(uri.rawUserInfo ?: "")
            val params = parseQueryParams(uri.rawQuery)
            val security = params["security"] ?: "tls"
            val sni = params["sni"] ?: host
            val insecure = params["allowInsecure"] in listOf("1", "true")
            val type = params["type"] ?: "tcp"
            val path = params["path"] ?: params["serviceName"] ?: ""
            val hostHdr = params["host"] ?: ""
            val pbk = params["pbk"] ?: ""
            val sid = params["sid"] ?: ""
            val fp = params["fp"] ?: ""
            val flow = params["flow"] ?: ""
            val remark = decode(uri.rawFragment ?: "").ifBlank { "$host:$port" }

            ProxyNode(
                name = remark,
                protocol = proto,
                rawUri = raw,
                server = host,
                port = port,
                password = secret,
                sni = sni,
                insecure = insecure,
                network = type,
                security = security,
                path = path,
                hostHeader = hostHdr,
                publicKey = pbk,
                shortId = sid,
                fingerprint = fp,
                flow = flow,
            )
        }.getOrNull()
    }

    private fun parseVmess(raw: String): ProxyNode? {
        return runCatching {
            val payload = raw.substring(8).trim()
            val decoded = decodeB64(payload) ?: return null
            val obj = Json.parseToJsonElement(decoded).jsonObject
            val host = obj["add"]?.jsonPrimitive?.content.orEmpty()
            if (host.isBlank()) return null
            val port = obj["port"]?.jsonPrimitive?.content?.toIntOrNull() ?: 443
            val uuid = obj["id"]?.jsonPrimitive?.content.orEmpty()
            val aid = obj["aid"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
            val net = obj["net"]?.jsonPrimitive?.content ?: "tcp"
            val tls = obj["tls"]?.jsonPrimitive?.content.orEmpty()
            val sni = obj["sni"]?.jsonPrimitive?.content?.ifBlank { null }
                ?: obj["host"]?.jsonPrimitive?.content?.ifBlank { null }
                ?: host
            val path = obj["path"]?.jsonPrimitive?.content.orEmpty()
            val hostHdr = obj["host"]?.jsonPrimitive?.content.orEmpty()
            val remark = obj["ps"]?.jsonPrimitive?.content?.ifBlank { null } ?: "$host:$port"

            ProxyNode(
                name = remark,
                protocol = "vmess",
                rawUri = raw,
                server = host,
                port = port,
                password = uuid,
                alterId = aid,
                network = net,
                security = if (tls.equals("tls", true)) "tls" else "none",
                sni = sni,
                path = path,
                hostHeader = hostHdr,
                insecure = true,
            )
        }.getOrNull()
    }

    private fun parseShadowsocks(raw: String): ProxyNode? {
        return runCatching {
            val withoutScheme = raw.substring(5)
            val hashIdx = withoutScheme.indexOf('#')
            val remarkPart = if (hashIdx >= 0) decode(withoutScheme.substring(hashIdx + 1)) else ""
            val mainPart = if (hashIdx >= 0) withoutScheme.substring(0, hashIdx) else withoutScheme
            val atIdx = mainPart.lastIndexOf('@')
            if (atIdx < 0) {
                val decoded = decodeB64(mainPart) ?: return null
                return parseShadowsocks("ss://$decoded#${URLEncoder.encode(remarkPart, "UTF-8")}")
            }
            val userInfoRaw = mainPart.substring(0, atIdx)
            val userInfo = if (userInfoRaw.contains(":")) userInfoRaw else (decodeB64(userInfoRaw) ?: userInfoRaw)
            val colon1 = userInfo.indexOf(':')
            if (colon1 < 0) return null
            val method = userInfo.substring(0, colon1)
            val password = userInfo.substring(colon1 + 1)
            val hostPort = mainPart.substring(atIdx + 1).split("?")[0]
            val colon2 = hostPort.lastIndexOf(':')
            if (colon2 < 0) return null
            val host = hostPort.substring(0, colon2)
            val port = hostPort.substring(colon2 + 1).toIntOrNull() ?: return null
            ProxyNode(
                name = remarkPart.ifBlank { "$host:$port" },
                protocol = "ss",
                rawUri = raw,
                server = host,
                port = port,
                method = method,
                password = password,
            )
        }.getOrNull()
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = decode(pair.substring(0, idx))
                val v = decode(pair.substring(idx + 1))
                map[k] = v
            }
        }
        return map
    }

    private fun decodeB64(input: String): String? {
        val cleaned = input.replace("\n", "").replace("\r", "").trim()
            .replace('-', '+').replace('_', '/')
        val padded = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            else -> cleaned
        }
        return padded.decodeBase64()?.utf8()
    }

    private fun decode(v: String): String = runCatching {
        URLDecoder.decode(v, "UTF-8")
    }.getOrDefault(v)
}
