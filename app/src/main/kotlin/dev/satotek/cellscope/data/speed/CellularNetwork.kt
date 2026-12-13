package dev.satotek.cellscope.data.speed

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ext.SdkExtensions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Binds an OkHttp client to TRANSPORT_CELLULAR so a speed test ignores Wi-Fi. */
class CellularBind(
    private val cm: ConnectivityManager,
    private val callback: ConnectivityManager.NetworkCallback?,
    val network: Network?,
    val viaCellular: Boolean,
) {
    fun subscriptionId(): Int? = network?.let { n ->
        if (Build.VERSION.SDK_INT >= 35 || SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 12) {
            cm.getNetworkCapabilities(n)?.subscriptionIds?.singleOrNull()
        } else {
            null
        }
    }

    /** Resolves on the cellular network first, falling back to the system resolver. */
    fun resolve(hostname: String): List<java.net.InetAddress> {
        val n = network ?: return Dns.SYSTEM.lookup(hostname)
        // Some carriers' DNS misses measurementlab.net; sockets still go through [n] either way.
        val cellular = runCatching { n.getAllByName(hostname).toList() }.getOrNull().orEmpty()
        if (cellular.isNotEmpty()) return cellular
        return Dns.SYSTEM.lookup(hostname)
    }

    /**
     * One TCP handshake to [addr], in ms. A handshake is a single round trip with no server-side
     * work behind it, so it reads the path itself; null when it times out or is refused.
     */
    fun connectRttMs(addr: java.net.InetSocketAddress, timeoutMs: Int = 2_000): Double? {
        val socket = (network?.socketFactory ?: javax.net.SocketFactory.getDefault()).createSocket()
        return socket.use {
            val t0 = System.nanoTime()
            runCatching { it.connect(addr, timeoutMs) }.getOrNull() ?: return null
            (System.nanoTime() - t0) / 1e6
        }
    }

    fun client(userAgent: String): OkHttpClient {
        val b = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .pingInterval(0, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
            }
        network?.let { n ->
            b.socketFactory(n.socketFactory)
            b.dns(object : Dns {
                override fun lookup(hostname: String): List<java.net.InetAddress> = resolve(hostname)
            })
        }
        return b.build()
    }

    fun close() {
        callback?.let { val _ = runCatching { cm.unregisterNetworkCallback(it) } }
    }
}

object CellularNetwork {
    suspend fun bind(context: Context, timeoutMs: Long = 5_000): CellularBind {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val fallback = CellularBind(cm, null, null, false)
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val main = Handler(Looper.getMainLooper())
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        android.util.Log.i("Speed", "cellular onAvailable $network")
                        if (!cont.isActive) return
                        // A VPN that does not allow bypass (Tailscale, for one) makes the kernel refuse
                        // sockets bound outside it with EPERM. Every request would then fail, so test
                        // once and measure over the default route instead, as with no cellular at all.
                        if (!canBind(network)) {
                            android.util.Log.i("Speed", "binding to $network refused; using the default route")
                            val _ = runCatching { cm.unregisterNetworkCallback(this) }
                            cont.resume(fallback)
                            return
                        }
                        cont.resume(CellularBind(cm, this, network, true))
                    }
                    override fun onUnavailable() {
                        android.util.Log.i("Speed", "cellular onUnavailable")
                        if (cont.isActive) cont.resume(fallback)
                    }
                }
                cont.invokeOnCancellation { val _ = runCatching { cm.unregisterNetworkCallback(cb) } }
                try {
                    cm.requestNetwork(req, cb, main)
                    android.util.Log.i("Speed", "requestNetwork cellular posted")
                } catch (e: Exception) {
                    android.util.Log.i("Speed", "requestNetwork failed: $e")
                    if (cont.isActive) cont.resume(fallback)
                }
            }
        } ?: fallback
    }

    private fun canBind(network: Network): Boolean = runCatching {
        java.net.Socket().use { network.bindSocket(it) }
    }.isSuccess
}
