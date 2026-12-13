package dev.satotek.cellscope.data.speed

import android.content.Context
import android.util.Log
import dev.satotek.cellscope.data.model.CellEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

object Ndt7Client {
    private const val TAG = "Speed"
    private const val LOCATE = "https://locate.measurementlab.net/v2/nearest/ndt/ndt7"
    private const val SUBPROTOCOL = "net.measurementlab.ndt.v7"
    private const val SKIP_MS = 2_000L
    private const val QUEUE_CAP = 8L * 1024 * 1024
    private const val MSG_MIN = 8 * 1024
    private const val MSG_MAX = 1 * 1024 * 1024
    private const val IDLE_PROBES = 8
    private const val IDLE_GAP_MS = 150L
    private const val LOADED_PROBE_START_MS = 1_000L
    private const val LOADED_PROBE_GAP_MS = 500L

    fun run(context: Context, customServer: String?, serving: CellEntry?, servingSubId: Int? = null, plan: SpeedPlan = SpeedPlan()): Flow<SpeedProgress> = channelFlow {
        val ver = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0"
        val ua = "CellScope/$ver"
        trySend(SpeedProgress(SpeedPhase.LOCATE))
        withContext(Dispatchers.IO) {
            val bound = CellularNetwork.bind(context)
            val measuredSubId = bound.subscriptionId()
            // Only attach a cell observed on the same subscription as the bound network.
            val measuredCell = serving.takeIf { measuredSubId != null && measuredSubId == servingSubId }
            val client = bound.client(ua)
            Log.i(TAG, "viaCellular=${bound.viaCellular} serverPref=${customServer ?: "mlab"}")
            try {
                trySend(SpeedProgress(SpeedPhase.LOCATE, viaCellular = bound.viaCellular))
                if (bound.viaCellular) delay(300)
                val ep = if (customServer.isNullOrBlank()) locate(client) else parseCustom(customServer)
                trySend(SpeedProgress(SpeedPhase.LOCATE, server = ep.label, viaCellular = bound.viaCellular))
                Log.i(TAG, "viaCellular=${bound.viaCellular} server=${ep.label}")

                val startedAt = System.currentTimeMillis()
                var minRtt: Double? = null

                val probeAddr = probeAddress(bound, ep.download)
                val idle = ArrayList<Double>()
                if (probeAddr != null) {
                    // The first handshake also pays for waking the radio and creating NAT state, so it
                    // is thrown away: kept, it alone would set the jitter.
                    bound.connectRttMs(probeAddr)
                    repeat(IDLE_PROBES) {
                        bound.connectRttMs(probeAddr)?.let { ms -> idle.add(ms) }
                        trySend(
                            SpeedProgress(
                                SpeedPhase.LATENCY,
                                elapsedMs = (it + 1) * SpeedPlan.MAX_PHASE_MS / IDLE_PROBES,
                                minRttMs = idle.minOrNull(),
                                server = ep.label,
                                viaCellular = bound.viaCellular,
                                live = SpeedDetail(idleRttMs = idle.toList()),
                            ),
                        )
                        delay(IDLE_GAP_MS)
                    }
                }
                minRtt = minOfRtt(minRtt, idle.minOrNull())

                val dl = if (plan.kind == SpeedKind.LATENCY) {
                    null
                } else {
                    measure(client, bound, probeAddr, ep.download, upload = false, plan, server = ep.label, via = bound.viaCellular) { p, trace ->
                        minRtt = minOfRtt(minRtt, p.minRttMs)
                        val live = SpeedDetail(idleRttMs = idle.toList(), download = trace)
                        trySend(p.copy(minRttMs = minRtt, server = ep.label, viaCellular = bound.viaCellular, live = live))
                    }
                }
                minRtt = minOfRtt(minRtt, dl?.minRtt)

                val ul = if (plan.kind != SpeedKind.FULL) {
                    null
                } else {
                    measure(client, bound, probeAddr, ep.upload, upload = true, plan, server = ep.label, via = bound.viaCellular) { p, trace ->
                        minRtt = minOfRtt(minRtt, p.minRttMs)
                        val live = SpeedDetail(idleRttMs = idle.toList(), download = dl?.trace, upload = trace, clientIp = dl?.clientIp)
                        trySend(p.copy(minRttMs = minRtt, server = ep.label, viaCellular = bound.viaCellular, downloadMbps = dl?.avg, live = live))
                    }
                }
                minRtt = minOfRtt(minRtt, ul?.minRtt)
                val detail = SpeedDetail(idleRttMs = idle.toList(), download = dl?.trace, upload = ul?.trace, clientIp = dl?.clientIp ?: ul?.clientIp)

                val stableSubId = measuredSubId.takeIf { it == bound.subscriptionId() }
                val resultCell = measuredCell.takeIf { stableSubId != null }
                val result = SpeedResult(
                    t = startedAt,
                    // The columns are NOT NULL; [SpeedResult.measuredDownload] tells a skipped phase from a dead link.
                    dlMbps = dl?.avg ?: 0.0,
                    ulMbps = ul?.avg ?: 0.0,
                    minRttMs = minRtt,
                    server = ep.label,
                    rat = resultCell?.rat?.name ?: "—",
                    band = resultCell?.bandLabel ?: "—",
                    pci = resultCell?.pci,
                    rsrp = resultCell?.rsrp,
                    viaCellular = bound.viaCellular,
                    subId = stableSubId,
                    cellId = resultCell?.cellId,
                    sinr = resultCell?.sinr,
                    detail = detail,
                )
                Log.i(TAG, "viaCellular=${bound.viaCellular} server=${ep.label} dl=${result.dlMbps} ul=${result.ulMbps} minRtt=$minRtt")
                trySend(
                    SpeedProgress(
                        SpeedPhase.DONE,
                        elapsedMs = plan.phaseMs,
                        phaseMs = plan.phaseMs,
                        mbps = ul?.avg,
                        avgMbps = ul?.avg,
                        minRttMs = minRtt,
                        server = ep.label,
                        viaCellular = bound.viaCellular,
                        result = result,
                        live = detail,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "error viaCellular=${bound.viaCellular}", e)
                val (kind, detail) = speedError(e)
                trySend(SpeedProgress(SpeedPhase.ERROR, viaCellular = bound.viaCellular, errorKind = kind, errorDetail = detail))
            } finally {
                bound.close()
                val _ = runCatching { client.dispatcher.executorService.shutdown() }
            }
        }
    }

    private data class Endpoints(val download: String, val upload: String, val label: String)

    internal fun speedError(e: Exception): Pair<SpeedErrorKind, String?> = when (e) {
        is UnknownHostException -> SpeedErrorKind.DNS to null
        is java.net.SocketTimeoutException -> SpeedErrorKind.TIMEOUT to null
        is java.net.ConnectException -> SpeedErrorKind.CONNECT to null
        else -> SpeedErrorKind.OTHER to (e.message?.take(80) ?: e.javaClass.simpleName)
    }

    private fun locate(client: OkHttpClient): Endpoints {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                return locateOnce(client)
            } catch (e: Exception) {
                last = e
                if (e is CancellationException) throw e
                if (attempt == 2) throw e
                Thread.sleep(400L * (attempt + 1))
            }
        }
        throw last ?: IllegalStateException("locate")
    }

    private fun locateOnce(client: OkHttpClient): Endpoints {
        val req = Request.Builder().url(LOCATE).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("locate HTTP ${resp.code}")
            val body = resp.body.string()
            val r0 = JSONObject(body).getJSONArray("results").getJSONObject(0)
            val urls = r0.getJSONObject("urls")
            val dl = urls.getString("wss:///ndt/v7/download")
            val ul = urls.getString("wss:///ndt/v7/upload")
            val city = r0.optJSONObject("location")?.optString("city").orEmpty()
            val host = runCatching { URI(dl).host }.getOrNull() ?: dl
            val label = if (city.isBlank()) host else "$host · $city"
            return Endpoints(dl, ul, label)
        }
    }

    private fun parseCustom(raw: String): Endpoints {
        var base = raw.trim().trimEnd('/')
        when {
            base.endsWith("/download") -> base = base.removeSuffix("/download")
            base.endsWith("/upload") -> base = base.removeSuffix("/upload")
        }
        if (!base.contains("/ndt/v7")) base = "$base/ndt/v7"
        val host = runCatching { URI(base).host }.getOrNull() ?: base
        return Endpoints("$base/download", "$base/upload", host)
    }

    private data class Measure(val avg: Double, val minRtt: Double?, val trace: PhaseTrace, val clientIp: String?)

    /** The test server's TLS port, resolved once so probes time the handshake and not DNS. */
    private fun probeAddress(bound: CellularBind, wsUrl: String): InetSocketAddress? = runCatching {
        val uri = URI(wsUrl)
        val port = if (uri.port > 0) uri.port else if (uri.scheme == "ws") 80 else 443
        InetSocketAddress(bound.resolve(uri.host).first(), port)
    }.getOrNull()

    private suspend fun measure(
        client: OkHttpClient,
        bound: CellularBind,
        probeAddr: InetSocketAddress?,
        url: String,
        upload: Boolean,
        plan: SpeedPlan,
        server: String,
        via: Boolean,
        onProgress: (SpeedProgress, PhaseTrace) -> Unit,
    ): Measure = coroutineScope {
        val opened = CompletableDeferred<WebSocket>()
        val failed = AtomicReference<Throwable?>(null)
        val localBytes = AtomicLong(0)
        val serverBytes = AtomicLong(0)
        val minRtt = AtomicReference<Double?>(null)
        val retrans = AtomicReference<Pair<Long, Long>?>(null)
        val clientIp = AtomicReference<String?>(null)
        val loaded = java.util.concurrent.CopyOnWriteArrayList<Double>()
        val lastProbe = AtomicReference<Double?>(null)
        // Written by the ticker, read again once the phase ends, possibly before the ticker has stopped.
        val points = java.util.concurrent.CopyOnWriteArrayList<TracePoint>()

        val req = Request.Builder()
            .url(url)
            .header("Sec-WebSocket-Protocol", SUBPROTOCOL)
            .build()
        val ws = client.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.complete(webSocket)
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (!upload) localBytes.addAndGet(bytes.size.toLong())
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    parseTcp(text, minRtt, serverBytes, retrans.takeIf { !upload })
                    if (clientIp.get() == null) clientIp.set(parseClientIp(text))
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!opened.isCompleted) opened.completeExceptionally(t)
                    failed.compareAndSet(null, t)
                }
            },
        )
        try {
            withTimeout(15_000) { opened.await() }
            val t0 = System.nanoTime()
            val startT = System.currentTimeMillis()
            fun elapsed() = (System.nanoTime() - t0) / 1_000_000L
            val phaseMs = plan.phaseMs
            val cap = plan.capBytes
            var capped = false
            fun trace() = PhaseTrace(
                startT = startT,
                durationMs = phaseMs,
                capped = capped,
                points = points.toList(),
                loadedRttMs = loaded.toList(),
                retransPct = retrans.get()?.let { (re, sent) -> if (sent > 0) re * 100.0 / sent else null },
            )

            // Bytes actually on the wire. Download: what we received. Upload: the server's TCPInfo
            // count is authoritative; until it arrives, subtract OkHttp's send queue from what we
            // enqueued, otherwise up to 8 MiB of queued-but-unsent data would inflate the number.
            fun wired(): Long = if (!upload) {
                localBytes.get()
            } else {
                val sb = serverBytes.get()
                if (sb > 0) sb else (localBytes.get() - ws.queueSize()).coerceAtLeast(0)
            }
            var at2s = -1L // wired() when the slow-start skip ended
            val window = ArrayDeque<Pair<Long, Long>>() // (elapsedMs, wired) — 1 s sliding window
            fun avg(e: Long): Double? {
                val total = wired()
                return if (e > SKIP_MS && at2s >= 0 && total > at2s) {
                    mbps(total - at2s, e - SKIP_MS)
                } else if (total > 0) {
                    mbps(total, e.coerceAtLeast(1))
                } else {
                    null
                }
            }

            val ticker = launch {
                while (isActive && elapsed() < phaseMs) {
                    delay(250)
                    val e = elapsed()
                    val w = wired()
                    if (e >= SKIP_MS && at2s < 0) at2s = w
                    window.addLast(e to w)
                    while (window.size > 1 && e - window.first().first > 1_000L) window.removeFirst()
                    val (e1, w1) = window.first()
                    val inst = if (e - e1 >= 200L) mbps(w - w1, e - e1) else 0.0
                    points.add(TracePoint(e.toInt(), inst, lastProbe.get()))
                    onProgress(
                        SpeedProgress(
                            if (upload) SpeedPhase.UPLOAD else SpeedPhase.DOWNLOAD,
                            elapsedMs = e,
                            phaseMs = phaseMs,
                            mbps = inst,
                            avgMbps = avg(e),
                            minRttMs = minRtt.get(),
                            server = server,
                            viaCellular = via,
                        ),
                        trace(),
                    )
                }
            }
            // A fresh handshake queues behind the test's own data, so its time is what a game or a
            // call would feel while this transfer runs: the bufferbloat Cloudflare calls loaded latency.
            val prober = probeAddr?.let { addr ->
                launch {
                    delay(LOADED_PROBE_START_MS)
                    while (isActive) {
                        // A blocking connect ignores cancellation, so never let one outlive the phase.
                        val left = (phaseMs - elapsed()).toInt()
                        if (left < 200) break
                        bound.connectRttMs(addr, timeoutMs = minOf(2_000, left))?.let { ms ->
                            loaded.add(ms)
                            lastProbe.set(ms)
                        }
                        delay(LOADED_PROBE_GAP_MS)
                    }
                }
            }
            val uploadCapHit = java.util.concurrent.atomic.AtomicBoolean(false)
            val sender = if (upload) launch { sendUpload(ws, t0, localBytes, phaseMs, cap, uploadCapHit) } else null
            try {
                while (elapsed() < phaseMs && isActive) {
                    failed.get()?.let { throw it }
                    // Upload stops at what was handed to the socket: what is queued will still be sent.
                    if (cap != null && (if (upload) uploadCapHit.get() else wired() >= cap)) {
                        capped = true
                        break
                    }
                    delay(50)
                }
            } finally {
                ticker.cancel()
                sender?.cancel()
                prober?.cancel()
            }
            val e = elapsed().coerceAtLeast(1)
            if (upload) delay(300) // let the last TCPInfo counter message land before reading it
            if (e >= SKIP_MS && at2s < 0) at2s = wired()
            Log.i(TAG, "measure upload=$upload local=${localBytes.get()} server=${serverBytes.get()} wired=${wired()} minRtt=${minRtt.get()}")
            Measure(avg(e) ?: 0.0, minRtt.get(), trace(), clientIp.get())
        } finally {
            val _ = runCatching { ws.close(1000, null) }
        }
    }

    private suspend fun sendUpload(
        ws: WebSocket,
        t0: Long,
        sent: AtomicLong,
        phaseMs: Long,
        cap: Long?,
        capHit: java.util.concurrent.atomic.AtomicBoolean,
    ) {
        val buf = ByteArray(MSG_MAX)
        val pat = ByteArray(4096) { it.toByte() }
        var off = 0
        while (off < buf.size) {
            val n = minOf(pat.size, buf.size - off)
            System.arraycopy(pat, 0, buf, off, n)
            off += n
        }
        var size = MSG_MIN
        while ((System.nanoTime() - t0) / 1_000_000L < phaseMs) {
            val elapsed = { (System.nanoTime() - t0) / 1_000_000L }
            if (cap != null && sent.get() + size > cap) {
                capHit.set(true)
                break
            }
            while (ws.queueSize() + size > QUEUE_CAP && elapsed() < phaseMs) delay(8)
            if (elapsed() >= phaseMs) break
            if (ws.queueSize() + size > QUEUE_CAP) {
                // 16 MiB messages don't fit in an 8 MiB queue: hold at the largest size that does.
                size = QUEUE_CAP.toInt() / 2
                continue
            }
            if (ws.send(buf.toByteString(0, size))) {
                sent.addAndGet(size.toLong())
                if (size < MSG_MAX) size = (size * 2).coerceAtMost(MSG_MAX)
            } else {
                delay(20)
            }
        }
    }

    /** [retrans], when given, receives the server's (BytesRetrans, BytesSent): it sends on download. */
    internal fun parseTcp(
        text: String,
        minRtt: AtomicReference<Double?>,
        serverBytes: AtomicLong,
        retrans: AtomicReference<Pair<Long, Long>?>? = null,
    ) {
        val _ = runCatching {
            val o = JSONObject(text)
            val tcp = o.optJSONObject("TCPInfo") ?: return
            if (tcp.has("MinRTT")) {
                val ms = tcp.getLong("MinRTT") / 1000.0
                if (ms > 0) minRtt.updateAndGet { cur -> if (cur == null || ms < cur) ms else cur }
            }
            if (retrans != null && tcp.has("BytesSent")) {
                val sent = tcp.getLong("BytesSent")
                if (sent > 0) retrans.set(tcp.optLong("BytesRetrans", 0L) to sent)
            }
            if (tcp.has("BytesReceived")) {
                val n = tcp.getLong("BytesReceived")
                if (n > 0) serverBytes.set(n)
            }
            val app = o.optJSONObject("AppInfo")
            if (app != null && app.has("NumBytes")) {
                val n = app.getLong("NumBytes")
                if (n > serverBytes.get()) serverBytes.set(n)
            }
        }
    }

    /** ndt7's ConnectionInfo.Client is "host:port", with IPv6 hosts bracketed. */
    internal fun parseClientIp(text: String): String? = runCatching {
        val info = com.google.gson.JsonParser.parseString(text).asJsonObject.getAsJsonObject("ConnectionInfo")
        val client = info?.get("Client")?.asString.orEmpty()
        when {
            client.isEmpty() -> null
            client.startsWith("[") -> client.substring(1, client.indexOf(']'))
            client.count { it == ':' } == 1 -> client.substringBefore(':')
            else -> client
        }
    }.getOrNull()

    internal fun mbps(bytes: Long, ms: Long): Double {
        if (ms <= 0L || bytes <= 0L) return 0.0
        return bytes * 8.0 / ms / 1_000.0
    }

    private fun minOfRtt(a: Double?, b: Double?): Double? = when {
        a == null -> b
        b == null -> a
        else -> minOf(a, b)
    }
}
