package com.example.netstress.data.tests

import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileDescriptor
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class PingSample(
    val seq: Int,
    val success: Boolean,
    val rttMs: Float,
    val transportUsed: String
)

data class PingStats(
    val sent: Int,
    val received: Int,
    val lossPercent: Float,
    val minMs: Float?,
    val avgMs: Float?,
    val maxMs: Float?,
    val jitterMs: Float?
)

/**
 * Real ICMP / system-ping / TCP-SYN RTT engine with RFC 3550-style jitter computation.
 */
object PingEngine {

    private val PING_TIME_REGEX = Regex("""time[=<]\s*([0-9]+(?:\.[0-9]+)?)\s*ms""", RegexOption.IGNORE_CASE)

    fun probeSingle(targetIp: String, timeoutMs: Int = 1000, seq: Int = 1): PingSample {
        // 1. Prefer /system/bin/ping for exact kernel ICMP RTT
        val systemPing = runSystemPingOnce(targetIp, timeoutMs)
        if (systemPing != null) {
            return PingSample(seq = seq, success = systemPing >= 0f, rttMs = systemPing.coerceAtLeast(0f), transportUsed = "ICMP (/system/bin/ping)")
        }

        // 2. Fallback to InetAddress.isReachable
        val startNs = System.nanoTime()
        val reachable = runCatching { InetAddress.getByName(targetIp).isReachable(timeoutMs) }.getOrDefault(false)
        if (reachable) {
            val rtt = ((System.nanoTime() - startNs) / 1_000_000.0).toFloat()
            return PingSample(seq = seq, success = true, rttMs = rtt, transportUsed = "ICMP/Reachable")
        }

        // 3. Fallback TCP-SYN probe on common LAN ports (ConnectException = RST = live RTT)
        for (port in intArrayOf(80, 443, 53, 22)) {
            val tcpStart = System.nanoTime()
            val alive = try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(targetIp, port), timeoutMs.coerceAtMost(400))
                    true
                }
            } catch (_: ConnectException) {
                true
            } catch (_: Exception) {
                false
            }
            if (alive) {
                val rtt = ((System.nanoTime() - tcpStart) / 1_000_000.0).toFloat()
                return PingSample(seq = seq, success = true, rttMs = rtt, transportUsed = "TCP:$port RTT")
            }
        }

        return PingSample(seq = seq, success = false, rttMs = 0f, transportUsed = "Timeout")
    }

    private fun runSystemPingOnce(targetIp: String, timeoutMs: Int): Float? {
        return runCatching {
            val waitSec = (timeoutMs / 1000).coerceAtLeast(1)
            val proc = ProcessBuilder("/system/bin/ping", "-n", "-c", "1", "-W", waitSec.toString(), targetIp)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            val exit = proc.waitFor()
            if (exit == 0) {
                PING_TIME_REGEX.find(out)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 1.0f
            } else {
                -1f
            }
        }.getOrNull()
    }

    fun computeStats(samples: List<PingSample>): PingStats {
        val sent = samples.size
        val successes = samples.filter { it.success }
        val received = successes.size
        val lossPct = if (sent == 0) 0f else ((sent - received).toFloat() / sent.toFloat()) * 100f
        if (successes.isEmpty()) {
            return PingStats(
                sent = sent,
                received = 0,
                lossPercent = lossPct,
                minMs = null,
                avgMs = null,
                maxMs = null,
                jitterMs = null
            )
        }
        val rtts = successes.map { it.rttMs }
        val min = rtts.minOrNull()
        val max = rtts.maxOrNull()
        val avg = rtts.average().toFloat()
        val jitter = if (rtts.size >= 2) {
            var sumDiff = 0f
            for (i in 1 until rtts.size) {
                sumDiff += abs(rtts[i] - rtts[i - 1])
            }
            sumDiff / (rtts.size - 1)
        } else 0f

        return PingStats(
            sent = sent,
            received = received,
            lossPercent = lossPct,
            minMs = min,
            avgMs = avg,
            maxMs = max,
            jitterMs = jitter
        )
    }

    /**
     * Unprivileged ICMP DGRAM socket for high-rate flood ping (10-500 pps) on Android.
     * Falls back cleanly if the kernel/sandbox forbids SOCK_DGRAM + IPPROTO_ICMP.
     */
    class IcmpDgramSession(private val targetIp: String) : AutoCloseable {
        private var fd: FileDescriptor? = null
        private val targetAddr: InetAddress = InetAddress.getByName(targetIp)
        private val sessionId: Int = (System.nanoTime() and 0xFFFF).toInt()
        val isAvailable: Boolean

        init {
            isAvailable = runCatching {
                if (targetAddr !is Inet4Address) return@runCatching false
                val sock = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP)
                Os.connect(sock, targetAddr, 0)
                fd = sock
                true
            }.getOrDefault(false)
        }

        fun sendEcho(seq: Int): Long {
            val sock = fd ?: return -1L
            val sentNs = System.nanoTime()
            val pkt = buildIcmpEchoPacket(sessionId, seq, sentNs)
            return try {
                Os.write(sock, pkt, 0, pkt.size)
                sentNs
            } catch (_: Exception) {
                -1L
            }
        }

        fun pollReplies(sentTimestampsNs: MutableMap<Int, Long>, waitMs: Int = 20): List<Pair<Int, Float>> {
            val sock = fd ?: return emptyList()
            val results = mutableListOf<Pair<Int, Float>>()
            val pfd = StructPollfd().apply {
                fd = sock
                events = OsConstants.POLLIN.toShort()
            }
            val ready = runCatching { Os.poll(arrayOf(pfd), waitMs) }.getOrDefault(0)
            if (ready <= 0) return emptyList()

            val rx = ByteArray(256)
            while (true) {
                val n = runCatching {
                    val check = Os.poll(arrayOf(pfd), 0)
                    if (check <= 0) -1 else Os.read(sock, rx, 0, rx.size)
                }.getOrDefault(-1)
                if (n < 8) break
                val type = rx[0].toInt() and 0xFF
                if (type == 0 && n >= 16) { // ICMP Echo Reply
                    val buf = ByteBuffer.wrap(rx, 0, n).order(ByteOrder.BIG_ENDIAN)
                    val seq = buf.getShort(6).toInt() and 0xFFFF
                    val sentNs = sentTimestampsNs.remove(seq)
                    val rttMs = if (sentNs != null) {
                        ((System.nanoTime() - sentNs) / 1_000_000.0).toFloat()
                    } else {
                        val embeddedNs = buf.getLong(8)
                        ((System.nanoTime() - embeddedNs) / 1_000_000.0).toFloat().coerceAtLeast(0.05f)
                    }
                    results += (seq to rttMs)
                }
            }
            return results
        }

        override fun close() {
            fd?.let { runCatching { Os.close(it) } }
            fd = null
        }

        companion object {
            fun buildIcmpEchoPacket(id: Int, seq: Int, timestampNs: Long): ByteArray {
                val buf = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
                buf.put(8.toByte()) // Type 8: Echo Request
                buf.put(0.toByte()) // Code 0
                buf.putShort(0.toShort()) // Checksum placeholder
                buf.putShort(id.toShort())
                buf.putShort(seq.toShort())
                buf.putLong(timestampNs)
                val arr = buf.array()
                val sum = internetChecksum(arr)
                arr[2] = ((sum ushr 8) and 0xFF).toByte()
                arr[3] = (sum and 0xFF).toByte()
                return arr
            }

            private fun internetChecksum(data: ByteArray): Int {
                var sum = 0L
                var i = 0
                while (i < data.size - 1) {
                    val word = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
                    sum += word
                    i += 2
                }
                if (i < data.size) {
                    sum += (data[i].toInt() and 0xFF) shl 8
                }
                while ((sum ushr 16) != 0L) {
                    sum = (sum and 0xFFFF) + (sum ushr 16)
                }
                return sum.inv().toInt() and 0xFFFF
            }
        }
    }
}
