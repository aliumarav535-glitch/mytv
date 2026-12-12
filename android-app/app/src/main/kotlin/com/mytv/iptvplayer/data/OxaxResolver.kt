package com.mytv.iptvplayer.data

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Native Kotlin port of OxaxResolver so the Android app can resolve fresh oxax.tv
 * streaming URLs directly via the active local proxy without relying on a VPS backend.
 */
object OxaxResolver {
    private val defaultBks = listOf("556G3", "556G3D", "556G3DQ", "556G3DQ1", "556G3DQ1V")
    private const val CACHE_TTL_MS = 30 * 60 * 1000L
    const val OXAX_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    private data class CachedEntry(val resolvedUrl: String, val tsMs: Long)

    private val cache = ConcurrentHashMap<String, CachedEntry>()

    @Volatile
    private var bks: List<String> = defaultBks

    fun updateBks(newBks: List<String>) {
        if (newBks.size >= 5) bks = newBks
    }

    fun clearCache() {
        cache.clear()
    }

    suspend fun resolvePlayUrl(
        slug: String,
        client: OkHttpClient,
        forceRefresh: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val cached = cache[slug]
            if (cached != null && now - cached.tsMs < CACHE_TTL_MS) {
                return@withContext Result.success(cached.resolvedUrl)
            }
        }

        runCatching {
            val pageReq = Request.Builder()
                .url("https://oxax.tv/$slug.html")
                .header("User-Agent", OXAX_UA)
                .header("Referer", "https://oxax.tv/")
                .header("Origin", "https://oxax.tv")
                .build()
            val html = client.newCall(pageReq).execute().use { resp ->
                if (!resp.isSuccessful) error("oxax 页面返回 HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }

            val entryUrl = decodeEntryUrl(html) ?: error("未能解析频道播放密钥")
            val m3uReq = Request.Builder()
                .url(entryUrl)
                .header("User-Agent", OXAX_UA)
                .header("Referer", "https://oxax.tv/")
                .header("Origin", "https://oxax.tv")
                .build()
            val resolvedUrl = client.newCall(m3uReq).execute().use { resp ->
                if (!resp.isSuccessful) error("oxax 播放列表返回 HTTP ${resp.code}")
                val text = resp.body?.string().orEmpty()
                if (!text.contains("#EXTM3U")) error("oxax 上游未返回有效 M3U8")
                resp.request.url.toString()
            }
            cache[slug] = CachedEntry(resolvedUrl, System.currentTimeMillis())
            resolvedUrl
        }
    }

    internal fun decodeEntryUrl(pageHtml: String): String? {
        val kodk = Regex("""var\s+kodk\s*=\s*"([^"]+)"""").find(pageHtml)?.groupValues?.get(1) ?: return null
        val kos = Regex("""var\s+kos\s*=\s*"([^"]+)"""").find(pageHtml)?.groupValues?.get(1) ?: return null
        val pstr = Regex("""new\s+Playerjs\("([^"]+)"\)""").find(pageHtml)?.groupValues?.get(1) ?: return null
        if (!pstr.startsWith("#F")) return null

        var a = pstr.substring(2)
        val keys = bks
        for (i in 4 downTo 0) {
            val token = "F" + Base64.encodeToString(keys[i].toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            a = a.replaceFirst(token, "")
        }
        val decodedJson = String(Base64.decode(a, Base64.DEFAULT), Charsets.UTF_8)
        val fileExpr = JSONObject(decodedJson).getString("file")
        val template = fileExpr.split(" or ").first()
        return template.replace("{v1}", kodk).replace("{v2}", kos)
    }
}
