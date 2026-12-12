package com.mytv.iptvplayer.data

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
    @Test
    fun channelDirectUrlsAndHlsDetectionWork() {
        val privado = ChannelItem(
            name = "松視1台",
            group = "PRIVADO",
            url = "http://ns1026264.ip-15-204-105.us:25461/live/G2s9zK2n9m/xDtwVfWM8T/88.m3u8",
        )
        assertFalse(privado.isHlsStream())
        assertEquals(
            "http://ns1026264.ip-15-204-105.us:25461/G2s9zK2n9m/xDtwVfWM8T/88",
            privado.directStreamUrl(),
        )

        val publicHls = ChannelItem(
            name = "HLS Test",
            group = "附加频道",
            url = "http://cdn.adultiptv.net/teen.m3u8",
        )
        assertTrue(publicHls.isHlsStream())
        assertEquals(publicHls.url, publicHls.directStreamUrl())

        val oxax = ChannelItem(
            name = "Oxax Test",
            group = "精选TV",
            slug = "demo",
            url = "oxax://demo",
            isOxax = true,
        )
        assertTrue(oxax.isHlsStream())

        val rawTs = ChannelItem(
            name = "TS Stream",
            url = "http://example.com:8080/live/123",
        )
        assertFalse(rawTs.isHlsStream())
        assertEquals("http://example.com:8080/live/123", rawTs.directStreamUrl())
    }

    @Test
    fun hysteria2UriParsingAndOutboundConfigWork() {
        val sampleBatch = """
            hysteria2://pass1@example.com:51340?sni=www.bing.com&insecure=1#Node1
            hysteria2://pass2@hop.example.com:28443?sni=www.bing.com&insecure=1&mport=20000-40000#Node2
        """.trimIndent()
        val nodes = ProxyUriParser.parseBatch(sampleBatch)
        assertEquals(2, nodes.size)

        val n1 = nodes[0]
        assertEquals("Node1", n1.name)
        assertEquals("example.com", n1.server)
        assertEquals(51340, n1.port)
        assertEquals("", n1.serverPorts)
        val out1 = n1.toSingBoxOutbound("out_0")
        assertEquals("hysteria2", out1["type"]?.jsonPrimitive?.content)
        assertEquals("51340", out1["server_port"]?.jsonPrimitive?.content)
        assertFalse(out1.containsKey("server_ports"))
        assertEquals("true", out1["tls"]?.jsonObject?.get("insecure")?.jsonPrimitive?.content)

        val n2 = nodes[1]
        assertEquals("Node2", n2.name)
        assertEquals("hop.example.com", n2.server)
        assertEquals("20000:40000", n2.serverPorts)
        val out2 = n2.toSingBoxOutbound("out_1")
        assertEquals("28443", out2["server_port"]?.jsonPrimitive?.content)
        assertEquals("30", out2["up_mbps"]?.jsonPrimitive?.content)
        assertEquals("150", out2["down_mbps"]?.jsonPrimitive?.content)
        assertFalse(out2.containsKey("server_ports"))
    }
}
