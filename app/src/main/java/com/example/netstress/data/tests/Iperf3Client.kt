package com.example.netstress.data.tests

import com.example.netstress.core.safety.NetworkGuardrailEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight iperf3-compatible TCP client + raw LAN HTTP load streamer.
 * Strictly validates targets via NetworkGuardrailEngine before opening sockets.
 */
object Iperf3Client {

    private const val STATE_TEST_START = 1
    private const val STATE_TEST_RUNNING = 2
    private const val STATE_TEST_END = 4
    private const val STATE_PARAM_EXCHANGE = 9
    private const val STATE_CREATE_STREAMS = 10
    private const val STATE_SERVER_TERMINATE = 11
    private const val STATE_CLIENT_TERMINATE = 12
    private const val STATE_EXCHANGE_RESULTS = 13
    private const val STATE_DISPLAY_RESULTS = 14
    private const val STATE_IPERF_DONE = 16
    private const val STATE_ACCESS_DENIED = -1

    data class StreamRunResult(
        val success: Boolean,
        val avgMbps: Float,
        val totalBytes: Long,
        val errorMessage: String? = null
    )

    suspend fun runTcpThroughput(
        targetIp: String,
        port: Int,
        streams: Int,
        durationSec: Int,
        detectedGatewayIp: String?,
        authorizedTargets: Set<String>,
        reverseDownload: Boolean = false,
        onThroughputSample: (elapsedSec: Float, mbps: Float) -> Unit = { _, _ -> }
    ): StreamRunResult = withContext(Dispatchers.IO) {
        val safeIp = NetworkGuardrailEngine.requirePrivateTarget(targetIp, detectedGatewayIp, authorizedTargets)
        val safeStreams = streams.coerceIn(1, 16)
        val safeDuration = durationSec.coerceIn(2, NetworkGuardrailEngine.MAX_STRESS_DURATION_SEC)
        val safePort = port.coerceIn(1, 65535)

        val cookie = UUID.randomUUID().toString().padEnd(36, '0').take(36) + "\u0000"
        val cookieBytes = cookie.toByteArray(Charsets.US_ASCII)

        val controlSocket = Socket()
        val dataSockets = mutableListOf<Socket>()
        val bytesTransferred = AtomicLong(0L)

        try {
            controlSocket.soTimeout = 4000
            controlSocket.connect(InetSocketAddress(safeIp, safePort), 2500)
            val ctrlOut = controlSocket.getOutputStream()
            val ctrlIn = controlSocket.getInputStream()

            ctrlOut.write(cookieBytes)
            ctrlOut.flush()

            val firstState = ctrlIn.read()
            if (firstState == STATE_ACCESS_DENIED || firstState < 0) {
                return@withContext StreamRunResult(
                    success = false,
                    avgMbps = 0f,
                    totalBytes = 0L,
                    errorMessage = "iperf3 server busy or denied connection on $safeIp:$safePort"
                )
            }

            if (firstState == STATE_PARAM_EXCHANGE) {
                val params = JSONObject().apply {
                    put("tcp", true)
                    put("omit", 0)
                    put("time", safeDuration)
                    put("parallel", safeStreams)
                    put("len", 65536)
                    if (reverseDownload) put("reverse", true)
                    put("client_version", "3.16")
                }.toString().toByteArray(Charsets.UTF_8)

                val lenBuf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(params.size).array()
                ctrlOut.write(lenBuf)
                ctrlOut.write(params)
                ctrlOut.flush()
            }

            // Wait for CREATE_STREAMS
            var state = ctrlIn.read()
            if (state != STATE_CREATE_STREAMS && state != STATE_TEST_START) {
                return@withContext StreamRunResult(
                    success = false,
                    avgMbps = 0f,
                    totalBytes = 0L,
                    errorMessage = "Unexpected iperf3 handshake state ($state)"
                )
            }

            // Open parallel data streams
            repeat(safeStreams) {
                val ds = Socket()
                ds.tcpNoDelay = false
                ds.soTimeout = 3000
                ds.connect(InetSocketAddress(safeIp, safePort), 2500)
                ds.getOutputStream().write(cookieBytes)
                ds.getOutputStream().flush()
                dataSockets += ds
            }

            // Advance until TEST_RUNNING
            while (isActive) {
                state = ctrlIn.read()
                if (state == STATE_TEST_RUNNING) break
                if (state < 0 || state == STATE_ACCESS_DENIED || state == STATE_SERVER_TERMINATE) {
                    return@withContext StreamRunResult(
                        success = false,
                        avgMbps = 0f,
                        totalBytes = 0L,
                        errorMessage = "iperf3 server closed before test start (state=$state)"
                    )
                }
            }

            val startNs = System.nanoTime()
            val endNs = startNs + safeDuration * 1_000_000_000L

            coroutineScope {
                val sampler = async {
                    var lastSampleNs = startNs
                    var lastBytes = 0L
                    while (isActive && System.nanoTime() < endNs) {
                        kotlinx.coroutines.delay(500L)
                        val now = System.nanoTime()
                        val totalNow = bytesTransferred.get()
                        val dtSec = ((now - lastSampleNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                        val deltaBytes = (totalNow - lastBytes).coerceAtLeast(0L)
                        val mbps = ((deltaBytes * 8.0) / dtSec / 1_000_000.0).toFloat()
                        val elapsedSec = ((now - startNs) / 1_000_000_000.0).toFloat()
                        onThroughputSample(elapsedSec, mbps)
                        lastSampleNs = now
                        lastBytes = totalNow
                    }
                }

                val workers = dataSockets.map { sock ->
                    async(Dispatchers.IO) {
                        val buf = ByteArray(65536)
                        if (reverseDownload) {
                            val ins: InputStream = sock.getInputStream()
                            while (isActive && System.nanoTime() < endNs) {
                                val read = runCatching { ins.read(buf) }.getOrDefault(-1)
                                if (read <= 0) break
                                bytesTransferred.addAndGet(read.toLong())
                            }
                        } else {
                            val outs: OutputStream = sock.getOutputStream()
                            while (isActive && System.nanoTime() < endNs) {
                                val ok = runCatching { outs.write(buf) }.isSuccess
                                if (!ok) break
                                bytesTransferred.addAndGet(buf.size.toLong())
                            }
                        }
                    }
                }

                workers.awaitAll()
                sampler.cancel()
            }

            runCatching {
                ctrlOut.write(STATE_TEST_END)
                ctrlOut.flush()
            }

            val actualSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
            val total = bytesTransferred.get()
            val avgMbps = ((total * 8.0) / actualSec / 1_000_000.0).toFloat()
            StreamRunResult(success = true, avgMbps = avgMbps, totalBytes = total)
        } catch (ce: CancellationException) {
            runCatching { controlSocket.getOutputStream().write(STATE_CLIENT_TERMINATE) }
            throw ce
        } catch (e: Exception) {
            StreamRunResult(
                success = false,
                avgMbps = 0f,
                totalBytes = bytesTransferred.get(),
                errorMessage = "Could not connect to iperf3 on $safeIp:$safePort (${e.message ?: "connection refused"}). Run `iperf3 -s` on your LAN host."
            )
        } finally {
            dataSockets.forEach { runCatching { it.close() } }
            runCatching { controlSocket.close() }
        }
    }

    /**
     * Fallback LAN HTTP/1.1 multi-stream load generator over raw Socket
     * for routers or local web/file servers when iperf3 is not installed.
     */
    suspend fun runHttpEndpointLoad(
        endpointUrl: String,
        streams: Int,
        durationSec: Int,
        detectedGatewayIp: String?,
        authorizedTargets: Set<String>,
        onThroughputSample: (elapsedSec: Float, mbps: Float) -> Unit = { _, _ -> }
    ): StreamRunResult = withContext(Dispatchers.IO) {
        val uri = runCatching { URI(endpointUrl) }.getOrNull()
        val host = uri?.host ?: return@withContext StreamRunResult(
            success = false, avgMbps = 0f, totalBytes = 0L, errorMessage = "Invalid HTTP endpoint URL"
        )
        val validation = NetworkGuardrailEngine.resolveAndValidateTarget(host, detectedGatewayIp)
        if (validation !is com.example.netstress.core.safety.TargetValidationResult.Valid) {
            val msg = (validation as com.example.netstress.core.safety.TargetValidationResult.Rejected).reason
            return@withContext StreamRunResult(success = false, avgMbps = 0f, totalBytes = 0L, errorMessage = msg)
        }
        val safeIp = validation.resolvedIp
        // Require either already authorized target or explicit gateway/private validated host
        if (!NetworkGuardrailEngine.isTargetAllowedIp(safeIp, detectedGatewayIp)) {
            return@withContext StreamRunResult(success = false, avgMbps = 0f, totalBytes = 0L, errorMessage = "Blocked non-private HTTP host")
        }
        val port = if (uri.port > 0) uri.port else 80
        val path = uri.rawPath?.takeIf { it.isNotBlank() } ?: "/"
        val safeStreams = streams.coerceIn(1, 16)
        val safeDuration = durationSec.coerceIn(2, NetworkGuardrailEngine.MAX_STRESS_DURATION_SEC)

        val totalBytes = AtomicLong(0L)
        val startNs = System.nanoTime()
        val endNs = startNs + safeDuration * 1_000_000_000L
        val reqBytes = "GET $path HTTP/1.1\r\nHost: $host:$port\r\nConnection: keep-alive\r\n\r\n"
            .toByteArray(Charsets.US_ASCII)

        var anyConnected = false

        coroutineScope {
            val sampler = async {
                var lastNs = startNs
                var lastBytes = 0L
                while (isActive && System.nanoTime() < endNs) {
                    kotlinx.coroutines.delay(500L)
                    val now = System.nanoTime()
                    val cur = totalBytes.get()
                    val dt = ((now - lastNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                    val mbps = (((cur - lastBytes).coerceAtLeast(0L) * 8.0) / dt / 1_000_000.0).toFloat()
                    onThroughputSample(((now - startNs) / 1_000_000_000.0).toFloat(), mbps)
                    lastNs = now
                    lastBytes = cur
                }
            }

            val workers = (0 until safeStreams).map {
                async(Dispatchers.IO) {
                    val buf = ByteArray(16384)
                    while (isActive && System.nanoTime() < endNs) {
                        runCatching {
                            Socket().use { sock ->
                                sock.soTimeout = 2000
                                sock.connect(InetSocketAddress(safeIp, port), 1500)
                                anyConnected = true
                                val outs = sock.getOutputStream()
                                val ins = sock.getInputStream()
                                while (isActive && System.nanoTime() < endNs) {
                                    outs.write(reqBytes)
                                    outs.flush()
                                    val read = ins.read(buf)
                                    if (read <= 0) break
                                    totalBytes.addAndGet(read.toLong())
                                    // Drain burst briefly
                                    while (ins.available() > 0 && System.nanoTime() < endNs) {
                                        val extra = ins.read(buf)
                                        if (extra <= 0) break
                                        totalBytes.addAndGet(extra.toLong())
                                    }
                                }
                            }
                        }
                    }
                }
            }
            workers.awaitAll()
            sampler.cancel()
        }

        val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
        val total = totalBytes.get()
        val avgMbps = ((total * 8.0) / elapsedSec / 1_000_000.0).toFloat()
        if (!anyConnected) {
            StreamRunResult(
                success = false,
                avgMbps = 0f,
                totalBytes = 0L,
                errorMessage = "Could not connect to HTTP endpoint $safeIp:$port"
            )
        } else {
            StreamRunResult(success = true, avgMbps = avgMbps, totalBytes = total)
        }
    }
}
