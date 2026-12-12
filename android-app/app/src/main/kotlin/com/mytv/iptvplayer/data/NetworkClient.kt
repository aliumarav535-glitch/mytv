package com.mytv.iptvplayer.data

import android.content.Context
import android.os.Build
import com.mytv.iptvplayer.R
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

object NetworkClient {
    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    private val memoryCookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val host = url.host
            val list = cookieStore.getOrPut(host) { mutableListOf() }
            synchronized(list) {
                for (cookie in cookies) {
                    list.removeAll { it.name == cookie.name }
                    list.add(cookie)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val list = cookieStore[url.host] ?: return emptyList()
            synchronized(list) {
                list.removeAll { it.expiresAt < now }
                return list.toList()
            }
        }
    }

    fun clearCookies() {
        cookieStore.clear()
    }

    fun createOkHttpClient(context: Context, localProxyPort: Int? = null): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .cookieJar(memoryCookieJar)
            .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)

        if (localProxyPort != null && localProxyPort > 0) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", localProxyPort)))
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) {
            runCatching {
                val trustManager = buildCombinedTrustManager(context)
                val sslContext = SSLContext.getInstance("TLSv1.2").apply {
                    init(null, arrayOf(trustManager), null)
                }
                builder.sslSocketFactory(Tls12SocketFactory(sslContext.socketFactory), trustManager)
                val legacySpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                    .tlsVersions(TlsVersion.TLS_1_2)
                    .build()
                builder.connectionSpecs(listOf(legacySpec, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
            }
        } else {
            builder.connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
        }

        return builder.build()
    }

    private fun buildCombinedTrustManager(context: Context): X509TrustManager {
        val systemTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(null as KeyStore?)
        }
        val systemTm = systemTmf.trustManagers.filterIsInstance<X509TrustManager>().first()

        val combinedKeyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            systemTm.acceptedIssuers.forEachIndexed { idx, cert ->
                setCertificateEntry("sys_$idx", cert)
            }
            context.resources.openRawResource(R.raw.isrg_root_x1).use { input ->
                val cf = CertificateFactory.getInstance("X.509")
                val isrgCert = cf.generateCertificate(input)
                setCertificateEntry("isrg_root_x1", isrgCert)
            }
        }

        val combinedTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(combinedKeyStore)
        }
        return combinedTmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private class Tls12SocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
            patch(delegate.createSocket(s, host, port, autoClose))

        override fun createSocket(host: String?, port: Int): Socket =
            patch(delegate.createSocket(host, port))

        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            patch(delegate.createSocket(host, port, localHost, localPort))

        override fun createSocket(host: InetAddress?, port: Int): Socket =
            patch(delegate.createSocket(host, port))

        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            patch(delegate.createSocket(address, port, localAddress, localPort))

        private fun patch(socket: Socket): Socket {
            if (socket is SSLSocket) {
                socket.enabledProtocols = arrayOf("TLSv1.2")
            }
            return socket
        }
    }
}
