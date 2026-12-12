package com.mytv.iptvplayer.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChannelItem(
    val name: String = "",
    val group: String = "",
    val logo: String = "",
    val tvgId: String = "",
    val slug: String = "",
    val oxaxPath: String = "",
    val url: String = "",
    val rawUrl: String = "",
    val relayKey: String = "",
    val isRelay: Boolean = false,
    val isHevc: Boolean = false,
    val isOxax: Boolean = false,
    val isAsian: Boolean = false,
    val res: String = "",
    val codec: String = "",
    val speedMbps: Double = 0.0,
    val eofProne: Boolean = false,
) {
    fun badgeInfo(): Pair<String, BadgeKind>? = when {
        isHevc -> "HEVC原画" to BadgeKind.SPEED
        group == "PRIVADO" -> "720P 稳" to BadgeKind.GREEN
        isOxax -> {
            val hd = when {
                res.startsWith("1920") -> "1080P "
                res.startsWith("1280") -> "720P "
                else -> ""
            }
            val spd = if (speedMbps > 0) "${formatMbps(speedMbps)}M" else "直出"
            "$hd$spd" to BadgeKind.SPEED
        }
        isAsian -> {
            val txt = if (eofProne || speedMbps <= 0.0) "必留·直连" else "必留 ${formatMbps(speedMbps)}M"
            txt to BadgeKind.PIN
        }
        speedMbps > 0.0 -> "${formatMbps(speedMbps)}M·稳" to BadgeKind.SPEED
        else -> null
    }

    fun isHlsStream(): Boolean {
        val target = directStreamUrl()
        return isOxax || target.startsWith("oxax://") || target.contains(".m3u8", ignoreCase = true)
    }

    fun directStreamUrl(): String {
        val chosen = when {
            rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
            else -> url
        }
        // ns1026264 /live/{id}.m3u8 gets rate-limited with HTTP 403; raw MPEG-TS /{id} stays 200 OK.
        if (chosen.contains("ns1026264", ignoreCase = true) &&
            chosen.contains("/live/") &&
            chosen.endsWith(".m3u8", ignoreCase = true)
        ) {
            return chosen.replace("/live/", "/").dropLast(5)
        }
        return chosen
    }
}

enum class BadgeKind {
    GREEN,
    SPEED,
    PIN,
}

private fun formatMbps(value: Double): String {
    val rounded = kotlin.math.round(value * 10.0) / 10.0
    return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
}

@Serializable
data class ProbeMeta(
    @SerialName("tested_at") val testedAt: Long = 0L,
    @SerialName("tested_at_str") val testedAtStr: String = "",
    @SerialName("in_progress") val inProgress: Boolean = false,
    @SerialName("total_scanned") val totalScanned: Int = 0,
    @SerialName("passed_count") val passedCount: Int = 0,
    @SerialName("oxax_total_scanned") val oxaxTotalScanned: Int = 0,
    @SerialName("oxax_passed_count") val oxaxPassedCount: Int = 0,
    @SerialName("oxax_tested_at") val oxaxTestedAt: Long = 0L,
    @SerialName("oxax_tested_at_str") val oxaxTestedAtStr: String = "",
)

@Serializable
data class ChannelsResponse(
    val channels: List<ChannelItem> = emptyList(),
    val count: Int = 0,
    @SerialName("probe_meta") val probeMeta: ProbeMeta = ProbeMeta(),
    @SerialName("oxax_bks") val oxaxBks: List<String> = emptyList(),
)
