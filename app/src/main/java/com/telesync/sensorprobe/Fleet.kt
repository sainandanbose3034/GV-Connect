package com.telesync.sensorprobe

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Privacy-scoped telemetry snapshot shared within a paired GV-Connect fleet.
 * Intentionally excludes live instantaneous speed, Car IMU badge, and any location data.
 */
data class FleetSnapshot(
    val deviceId: String,
    val deviceName: String,
    val tripId: String?,
    val completed: Boolean,
    val driverName: String,
    val state: String,
    val startTimeMs: Long,
    val updatedAtMs: Long,
    val durationMs: Long,
    val distanceKm: Double,
    val avgSpeedKmh: Double,
    val maxSpeedKmh: Double,
    val safetyScore: Int?,
    val ratingBand: String,
    val activeAlerts: List<String>,
    val harshBrakeCount: Int,
    val rapidAccelCount: Int,
    val sharpCornerCount: Int,
    val bumpCount: Int,
    val accelBeforeTurnCount: Int,
    val brakeAfterTurnCount: Int,
    val frequentAccelBrakeCount: Int,
    val prolongedDrivingCount: Int,
    val overSpeedCount: Int,
    val overSpeedMs: Long,
    val peakHoursEventCount: Int,
    val leisureHoursEventCount: Int,
    val routePreview: List<RoutePoint> = emptyList()
) {
    companion object {
        fun fromTrip(
            deviceId: String,
            deviceName: String,
            trip: Trip?,
            driverName: String,
            stateLabel: String,
            activeAlerts: List<String>,
            completed: Boolean,
            nowWallMs: Long,
            routePreview: List<RoutePoint> = emptyList()
        ): FleetSnapshot {
            val hb = trip?.harshBrakeCount ?: 0
            val ha = trip?.rapidAccelCount ?: 0
            val ht = trip?.sharpCornerCount ?: 0
            val bump = trip?.bumpCount ?: 0
            val abt = trip?.accelBeforeTurnCount ?: 0
            val bat = trip?.brakeAfterTurnCount ?: 0
            val fab = trip?.frequentAccelBrakeCount ?: 0
            val pd = trip?.prolongedDrivingCount ?: 0
            val osl = trip?.overSpeedCount ?: 0
            val peak = trip?.peakHoursEventCount ?: 0
            val total = hb + ha + ht + bump + abt + bat + fab + pd + osl
            val leisure = (total - peak).coerceAtLeast(0)
            val score = trip?.smoothnessScore
            return FleetSnapshot(
                deviceId = deviceId,
                deviceName = deviceName,
                tripId = trip?.id,
                completed = completed,
                driverName = trip?.driverName ?: driverName,
                state = if (completed) "COMPLETED" else stateLabel,
                startTimeMs = trip?.startTimeMs ?: 0L,
                updatedAtMs = nowWallMs,
                durationMs = trip?.durationMs ?: 0L,
                distanceKm = trip?.distanceKm ?: 0.0,
                avgSpeedKmh = trip?.avgSpeedKmh ?: 0.0,
                maxSpeedKmh = trip?.maxSpeedKmh ?: 0.0,
                safetyScore = score,
                ratingBand = safetyBand(score),
                activeAlerts = activeAlerts,
                harshBrakeCount = hb,
                rapidAccelCount = ha,
                sharpCornerCount = ht,
                bumpCount = bump,
                accelBeforeTurnCount = abt,
                brakeAfterTurnCount = bat,
                frequentAccelBrakeCount = fab,
                prolongedDrivingCount = pd,
                overSpeedCount = osl,
                overSpeedMs = trip?.overSpeedMs ?: 0L,
                peakHoursEventCount = peak,
                leisureHoursEventCount = leisure,
                routePreview = routePreview
            )
        }
    }
}

internal object FleetJson {
    fun encode(s: FleetSnapshot): JSONObject {
        val alerts = JSONArray()
        s.activeAlerts.forEach { alerts.put(it) }
        return JSONObject()
            .put("deviceId", s.deviceId)
            .put("deviceName", s.deviceName)
            .put("tripId", s.tripId ?: JSONObject.NULL)
            .put("completed", s.completed)
            .put("driverName", s.driverName)
            .put("state", s.state)
            .put("startTimeMs", s.startTimeMs)
            .put("updatedAtMs", s.updatedAtMs)
            .put("durationMs", s.durationMs)
            .put("distanceKm", s.distanceKm)
            .put("avgSpeedKmh", s.avgSpeedKmh)
            .put("maxSpeedKmh", s.maxSpeedKmh)
            .put("safetyScore", s.safetyScore ?: JSONObject.NULL)
            .put("ratingBand", s.ratingBand)
            .put("activeAlerts", alerts)
            .put("harshBrakeCount", s.harshBrakeCount)
            .put("rapidAccelCount", s.rapidAccelCount)
            .put("sharpCornerCount", s.sharpCornerCount)
            .put("bumpCount", s.bumpCount)
            .put("accelBeforeTurnCount", s.accelBeforeTurnCount)
            .put("brakeAfterTurnCount", s.brakeAfterTurnCount)
            .put("frequentAccelBrakeCount", s.frequentAccelBrakeCount)
            .put("prolongedDrivingCount", s.prolongedDrivingCount)
            .put("overSpeedCount", s.overSpeedCount)
            .put("overSpeedMs", s.overSpeedMs)
            .put("peakHoursEventCount", s.peakHoursEventCount)
            .put("leisureHoursEventCount", s.leisureHoursEventCount)
            .also { obj ->
                if (s.routePreview.isNotEmpty()) {
                    obj.put("routePreview", RouteJson.encode(s.routePreview))
                }
            }
    }

    fun decode(o: JSONObject): FleetSnapshot {
        val alertArray = o.optJSONArray("activeAlerts")
        val alerts = if (alertArray != null) {
            List(alertArray.length()) { alertArray.optString(it) }.filter { it.isNotBlank() }
        } else emptyList()
        return FleetSnapshot(
            deviceId = o.getString("deviceId"),
            deviceName = o.optString("deviceName", "GV Phone"),
            tripId = if (o.isNull("tripId")) null else o.optString("tripId").takeIf { it.isNotBlank() },
            completed = o.optBoolean("completed", false),
            driverName = o.optString("driverName", "Driver"),
            state = o.optString("state", "IDLE"),
            startTimeMs = o.optLong("startTimeMs", 0L),
            updatedAtMs = o.optLong("updatedAtMs", 0L),
            durationMs = o.optLong("durationMs", 0L),
            distanceKm = o.optDouble("distanceKm", 0.0),
            avgSpeedKmh = o.optDouble("avgSpeedKmh", 0.0),
            maxSpeedKmh = o.optDouble("maxSpeedKmh", 0.0),
            safetyScore = if (o.isNull("safetyScore")) null else o.optInt("safetyScore"),
            ratingBand = o.optString("ratingBand", "N/A"),
            activeAlerts = alerts,
            harshBrakeCount = o.optInt("harshBrakeCount", 0),
            rapidAccelCount = o.optInt("rapidAccelCount", 0),
            sharpCornerCount = o.optInt("sharpCornerCount", 0),
            bumpCount = o.optInt("bumpCount", 0),
            accelBeforeTurnCount = o.optInt("accelBeforeTurnCount", 0),
            brakeAfterTurnCount = o.optInt("brakeAfterTurnCount", 0),
            frequentAccelBrakeCount = o.optInt("frequentAccelBrakeCount", 0),
            prolongedDrivingCount = o.optInt("prolongedDrivingCount", 0),
            overSpeedCount = o.optInt("overSpeedCount", 0),
            overSpeedMs = o.optLong("overSpeedMs", 0L),
            peakHoursEventCount = o.optInt("peakHoursEventCount", 0),
            leisureHoursEventCount = o.optInt("leisureHoursEventCount", 0),
            routePreview = o.optJSONArray("routePreview")?.let(RouteJson::decode).orEmpty()
        )
    }

    fun encodeRequest(deviceId: String, requestedAtMs: Long): JSONObject =
        JSONObject()
            .put("msgType", "request")
            .put("deviceId", deviceId)
            .put("requestedAtMs", requestedAtMs)

    fun isRequest(o: JSONObject): Boolean = o.optString("msgType") == "request"
}

/** AES-256-GCM authenticated encryption keyed from the shared Fleet Pairing Code. */
internal object FleetCrypto {
    private val MAGIC = byteArrayOf('G'.code.toByte(), 'V'.code.toByte(), 'F'.code.toByte(), 1)
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    fun normalizeCode(code: String): String =
        code.uppercase().replace(Regex("[^A-Z0-9]"), "").take(12)

    fun generateCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(6) {
            repeat(6) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    fun topicPrefix(code: String): String {
        val normalized = normalizeCode(code)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("gv-connect-topic-v1:$normalized".toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return "gvcf/v1/$hex"
    }

    private fun deriveKey(code: String): SecretKeySpec {
        val normalized = normalizeCode(code)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("gv-connect-fleet-v1:$normalized".toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest, "AES")
    }

    fun encrypt(payload: String, code: String): ByteArray {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(code), GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        return MAGIC + iv + ciphertext
    }

    fun decrypt(packet: ByteArray, length: Int, code: String): String? {
        if (length <= MAGIC.size + IV_BYTES + 16) return null
        for (i in MAGIC.indices) if (packet[i] != MAGIC[i]) return null
        val iv = packet.copyOfRange(MAGIC.size, MAGIC.size + IV_BYTES)
        val body = packet.copyOfRange(MAGIC.size + IV_BYTES, length)
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(code), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(body), Charsets.UTF_8)
        }.getOrNull()
    }
}

internal object FleetStoreLogic {
    const val MAX_COMPLETED_TRIPS = 100

    fun upsertCompletedTrip(data: JSONArray, snapshot: FleetSnapshot): Boolean {
        val id = snapshot.tripId ?: return false
        val encoded = FleetJson.encode(snapshot)
        val existingIdx = (0 until data.length()).firstOrNull {
            data.optJSONObject(it)?.optString("tripId") == id
        }
        if (existingIdx != null) {
            data.put(existingIdx, encoded)
        } else {
            data.put(encoded)
        }
        while (data.length() > MAX_COMPLETED_TRIPS) {
            data.remove(0)
        }
        return true
    }
}

/** Pluggable transport interface so an internet relay can be swapped in later. */
internal interface FleetTransport {
    fun start(fleetCode: String, onSnapshot: (FleetSnapshot) -> Unit, onRequest: (String) -> Unit = {})
    fun publish(snapshot: FleetSnapshot, fleetCode: String)
    fun publishRequest(deviceId: String, fleetCode: String)
    fun stop()
}

/** Minimal pure-Kotlin MQTT 3.1.1 packet codec (zero external dependencies). */
internal object MqttCodec {
    const val TYPE_CONNACK = 0x20
    const val TYPE_PUBLISH = 0x30
    const val TYPE_SUBACK = 0x90
    const val TYPE_PINGRESP = 0xD0

    fun encodeRemainingLength(length: Int): ByteArray {
        val out = ByteArrayOutputStream(4)
        var x = length
        do {
            var digit = x % 128
            x /= 128
            if (x > 0) digit = digit or 0x80
            out.write(digit)
        } while (x > 0)
        return out.toByteArray()
    }

    fun readRemainingLength(input: InputStream): Int {
        var multiplier = 1
        var value = 0
        var count = 0
        while (true) {
            val encoded = input.read()
            if (encoded < 0) throw EOFException("Stream closed reading MQTT length")
            value += (encoded and 127) * multiplier
            if ((encoded and 128) == 0) return value
            multiplier *= 128
            count++
            if (count > 4) error("Malformed MQTT remaining length")
        }
    }

    fun encodeString(value: String): ByteArray {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 65535) { "MQTT string too long" }
        return byteArrayOf(((bytes.size ushr 8) and 0xFF).toByte(), (bytes.size and 0xFF).toByte()) + bytes
    }

    private fun frame(fixedHeader: Int, body: ByteArray): ByteArray {
        val len = encodeRemainingLength(body.size)
        return byteArrayOf(fixedHeader.toByte()) + len + body
    }

    fun buildConnect(clientId: String, keepAliveSec: Int = 60, username: String = "", password: String = ""): ByteArray {
        val variable = ByteArrayOutputStream()
        variable.write(encodeString("MQTT"))
        variable.write(0x04) // MQTT 3.1.1
        var flags = 0x02 // Clean session
        if (username.isNotBlank()) flags = flags or 0x80
        if (password.isNotBlank()) flags = flags or 0x40
        variable.write(flags)
        variable.write((keepAliveSec ushr 8) and 0xFF)
        variable.write(keepAliveSec and 0xFF)

        val payload = ByteArrayOutputStream()
        payload.write(encodeString(clientId))
        if (username.isNotBlank()) payload.write(encodeString(username))
        if (password.isNotBlank()) payload.write(encodeString(password))

        return frame(0x10, variable.toByteArray() + payload.toByteArray())
    }

    fun buildSubscribe(packetId: Int, topicFilter: String): ByteArray {
        val body = ByteArrayOutputStream()
        body.write((packetId ushr 8) and 0xFF)
        body.write(packetId and 0xFF)
        body.write(encodeString(topicFilter))
        body.write(0x00) // QoS 0
        return frame(0x82, body.toByteArray())
    }

    fun buildPublish(topic: String, payload: ByteArray, retain: Boolean = false): ByteArray {
        val header = 0x30 or if (retain) 0x01 else 0x00
        return frame(header, encodeString(topic) + payload)
    }

    fun buildPingReq(): ByteArray = byteArrayOf(0xC0.toByte(), 0x00)
    fun buildDisconnect(): ByteArray = byteArrayOf(0xE0.toByte(), 0x00)

    fun readPublish(firstHeaderByte: Int, body: ByteArray): Pair<String, ByteArray>? {
        if (body.size < 2) return null
        val topicLen = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
        if (2 + topicLen > body.size) return null
        val topic = String(body, 2, topicLen, Charsets.UTF_8)
        val qos = (firstHeaderByte ushr 1) and 0x03
        val payloadStart = 2 + topicLen + if (qos > 0) 2 else 0
        if (payloadStart > body.size) return null
        return topic to body.copyOfRange(payloadStart, body.size)
    }

    fun readFully(input: InputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(out, read, length - read)
            if (n < 0) throw EOFException("Unexpected EOF reading MQTT body")
            read += n
        }
        return out
    }
}

/**
 * Internet-wide (4G/5G/Wi-Fi agnostic) MQTT 3.1.1 over TLS transport.
 * Uses standard platform CA verification, hashed topic names, and end-to-end
 * AES-256-GCM payloads so the broker only ever sees opaque encrypted bytes.
 */
internal class MqttTlsFleetTransport(
    private val brokerSpecProvider: () -> String,
    private val usernameProvider: () -> String = { "" },
    private val passwordProvider: () -> String = { "" },
    private val onStatusChange: (Boolean, String?) -> Unit = { _, _ -> }
) : FleetTransport {
    private val sendExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "gv-fleet-mqtt-tx").apply { isDaemon = true }
    }
    @Volatile private var running = false
    @Volatile private var connected = false
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var output: OutputStream? = null
    private val writeLock = Any()
    private var loopThread: Thread? = null
    private var pingThread: Thread? = null

    val isConnected: Boolean get() = connected

    override fun start(fleetCode: String, onSnapshot: (FleetSnapshot) -> Unit, onRequest: (String) -> Unit) {
        stop()
        val normalized = FleetCrypto.normalizeCode(fleetCode)
        if (normalized.length < 4) return
        val topicPrefix = FleetCrypto.topicPrefix(normalized)
        val clientId = "gv-" + UUID.randomUUID().toString().replace("-", "").take(16)
        running = true

        loopThread = Thread({
            var backoffMs = 2_000L
            while (running) {
                var ssl: SSLSocket? = null
                try {
                    val (host, port) = parseBroker(brokerSpecProvider())
                    onStatusChange(false, "Connecting to $host…")
                    val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                    ssl = (factory.createSocket() as SSLSocket).apply {
                        soTimeout = 75_000
                        connect(InetSocketAddress(host, port), 10_000)
                        startHandshake()
                    }
                    socket = ssl
                    val out = ssl.outputStream
                    output = out
                    val input = BufferedInputStream(ssl.inputStream)

                    synchronized(writeLock) {
                        out.write(
                            MqttCodec.buildConnect(
                                clientId = clientId,
                                keepAliveSec = 60,
                                username = usernameProvider(),
                                password = passwordProvider()
                            )
                        )
                        out.flush()
                    }

                    // Expect CONNACK (0x20, 0x02, flags, rc)
                    val ackHeader = input.read()
                    if (ackHeader < 0) throw EOFException("No CONNACK from broker")
                    val ackLen = MqttCodec.readRemainingLength(input)
                    val ackBody = MqttCodec.readFully(input, ackLen)
                    if ((ackHeader and 0xF0) != MqttCodec.TYPE_CONNACK || ackBody.size < 2 || ackBody[1].toInt() != 0) {
                        val code = ackBody.getOrNull(1)?.toInt() ?: -1
                        throw IllegalStateException("Broker rejected connection (code $code)")
                    }

                    // Subscribe to all fleet messages under hashed topic prefix.
                    synchronized(writeLock) {
                        out.write(MqttCodec.buildSubscribe(1, "$topicPrefix/#"))
                        out.flush()
                    }

                    connected = true
                    backoffMs = 2_000L
                    onStatusChange(true, null)

                    // Start keep-alive pinger for 4G/5G NAT persistence.
                    startPinger(ssl)

                    while (running && ssl.isConnected && !ssl.isClosed) {
                        val header = input.read()
                        if (header < 0) break
                        val remLen = MqttCodec.readRemainingLength(input)
                        val body = if (remLen > 0) MqttCodec.readFully(input, remLen) else ByteArray(0)
                        when (header and 0xF0) {
                            MqttCodec.TYPE_PUBLISH -> {
                                val parsed = MqttCodec.readPublish(header, body) ?: continue
                                val payload = parsed.second
                                val jsonText = FleetCrypto.decrypt(payload, payload.size, normalized) ?: continue
                                val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue
                                if (FleetJson.isRequest(obj)) {
                                    obj.optString("deviceId").takeIf { it.isNotBlank() }?.let(onRequest)
                                } else {
                                    val snapshot = runCatching { FleetJson.decode(obj) }.getOrNull() ?: continue
                                    onSnapshot(snapshot)
                                }
                            }
                            MqttCodec.TYPE_PINGRESP, MqttCodec.TYPE_SUBACK -> Unit
                        }
                    }
                } catch (e: Exception) {
                    if (running) {
                        onStatusChange(false, e.message?.take(60) ?: "Reconnecting…")
                    }
                } finally {
                    connected = false
                    output = null
                    runCatching { ssl?.close() }
                    if (socket === ssl) socket = null
                    pingThread?.interrupt()
                    pingThread = null
                }

                if (running) {
                    try {
                        Thread.sleep(backoffMs)
                    } catch (_: InterruptedException) {
                        break
                    }
                    backoffMs = (backoffMs * 2).coerceAtMost(20_000L)
                }
            }
        }, "gv-fleet-mqtt-rx").apply {
            isDaemon = true
            start()
        }
    }

    private fun startPinger(targetSocket: SSLSocket) {
        pingThread?.interrupt()
        pingThread = Thread({
            while (running && socket === targetSocket && connected) {
                try {
                    Thread.sleep(30_000L)
                    val out = output ?: break
                    synchronized(writeLock) {
                        out.write(MqttCodec.buildPingReq())
                        out.flush()
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                    runCatching { targetSocket.close() }
                    break
                }
            }
        }, "gv-fleet-mqtt-ping").apply {
            isDaemon = true
            start()
        }
    }

    override fun publish(snapshot: FleetSnapshot, fleetCode: String) {
        val normalized = FleetCrypto.normalizeCode(fleetCode)
        if (normalized.length < 4 || !connected) return
        val bytes = runCatching {
            FleetCrypto.encrypt(FleetJson.encode(snapshot).toString(), normalized)
        }.getOrNull() ?: return
        val prefix = FleetCrypto.topicPrefix(normalized)
        val topic = if (snapshot.completed && snapshot.tripId != null) {
            "$prefix/done/${snapshot.tripId}"
        } else {
            "$prefix/live/${snapshot.deviceId}"
        }
        sendExecutor.execute {
            val out = output ?: return@execute
            try {
                val frame = MqttCodec.buildPublish(topic, bytes, retain = true)
                synchronized(writeLock) {
                    out.write(frame)
                    out.flush()
                }
            } catch (_: Exception) {
                runCatching { socket?.close() }
            }
        }
    }

    override fun publishRequest(deviceId: String, fleetCode: String) {
        val normalized = FleetCrypto.normalizeCode(fleetCode)
        if (normalized.length < 4 || !connected) return
        val bytes = runCatching {
            FleetCrypto.encrypt(FleetJson.encodeRequest(deviceId, System.currentTimeMillis()).toString(), normalized)
        }.getOrNull() ?: return
        val topic = "${FleetCrypto.topicPrefix(normalized)}/req/${UUID.randomUUID().toString().take(8)}"
        sendExecutor.execute {
            val out = output ?: return@execute
            try {
                val frame = MqttCodec.buildPublish(topic, bytes, retain = false)
                synchronized(writeLock) {
                    out.write(frame)
                    out.flush()
                }
            } catch (_: Exception) {
                runCatching { socket?.close() }
            }
        }
    }

    override fun stop() {
        running = false
        connected = false
        pingThread?.interrupt()
        pingThread = null
        val out = output
        output = null
        if (out != null) {
            runCatching {
                synchronized(writeLock) {
                    out.write(MqttCodec.buildDisconnect())
                    out.flush()
                }
            }
        }
        runCatching { socket?.close() }
        socket = null
        loopThread?.interrupt()
        loopThread = null
        onStatusChange(false, null)
    }

    companion object {
        const val DEFAULT_BROKER = "broker.emqx.io:8883"

        fun parseBroker(spec: String): Pair<String, Int> {
            val clean = spec.trim()
                .removePrefix("mqtts://")
                .removePrefix("ssl://")
                .removePrefix("mqtt://")
                .ifBlank { DEFAULT_BROKER }
            val parts = clean.split(":")
            val host = parts[0].trim().ifBlank { "broker.emqx.io" }
            val port = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 8883
            return host to port
        }
    }
}
internal class LanFleetTransport(private val port: Int = 45777) : FleetTransport {
    @Volatile private var running = false
    private var socket: DatagramSocket? = null
    private var readerThread: Thread? = null

    override fun start(fleetCode: String, onSnapshot: (FleetSnapshot) -> Unit, onRequest: (String) -> Unit) {
        stop()
        val normalized = FleetCrypto.normalizeCode(fleetCode)
        if (normalized.length < 4) return
        running = true
        readerThread = Thread({
            var sock: DatagramSocket? = null
            try {
                sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(java.net.InetSocketAddress(port))
                }
                socket = sock
                val buf = ByteArray(8192)
                while (running) {
                    val packet = DatagramPacket(buf, buf.size)
                    sock.receive(packet)
                    val jsonText = FleetCrypto.decrypt(packet.data, packet.length, normalized) ?: continue
                    val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue
                    if (FleetJson.isRequest(obj)) {
                        obj.optString("deviceId").takeIf { it.isNotBlank() }?.let(onRequest)
                    } else {
                        val snapshot = runCatching { FleetJson.decode(obj) }.getOrNull() ?: continue
                        onSnapshot(snapshot)
                    }
                }
            } catch (_: SocketException) {
                // Expected when stopping the socket.
            } catch (_: Exception) {
                // Keep UI resilient on transient network errors.
            } finally {
                runCatching { sock?.close() }
                if (socket === sock) socket = null
            }
        }, "gv-fleet-rx").apply {
            isDaemon = true
            start()
        }
    }

    private fun sendRaw(bytes: ByteArray) {
        Disk.execute {
            val targets = broadcastTargets()
            var sendSocket: DatagramSocket? = null
            try {
                sendSocket = socket ?: DatagramSocket().apply { broadcast = true }
                targets.forEach { addr ->
                    runCatching {
                        sendSocket.send(DatagramPacket(bytes, bytes.size, addr, port))
                    }
                }
            } catch (_: Exception) {
                // Offline or no LAN route.
            } finally {
                if (sendSocket !== socket) runCatching { sendSocket?.close() }
            }
        }
    }

    override fun publish(snapshot: FleetSnapshot, fleetCode: String) {
        val normalized = FleetCrypto.normalizeCode(fleetCode)
        if (normalized.length < 4) return
        val bytes = runCatching {
            FleetCrypto.encrypt(FleetJson.encode(snapshot).toString(), normalized)
        }.getOrNull() ?: return
        sendRaw(bytes)
    }

    override fun publishRequest(deviceId: String, fleetCode: String) {
        val normalized = FleetCrypto.normalizeCode(fleetCode)
        if (normalized.length < 4) return
        val bytes = runCatching {
            FleetCrypto.encrypt(FleetJson.encodeRequest(deviceId, System.currentTimeMillis()).toString(), normalized)
        }.getOrNull() ?: return
        sendRaw(bytes)
    }

    private fun broadcastTargets(): Set<InetAddress> {
        val targets = linkedSetOf<InetAddress>()
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.interfaceAddresses) {
                    val broadcast = addr.broadcast
                    if (broadcast is Inet4Address) targets.add(broadcast)
                }
            }
        }
        return targets
    }

    override fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        readerThread = null
    }
}

object FleetSettings {
    private fun prefs(context: Context) = context.getSharedPreferences("gv_settings", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean("fleet_enabled", false)
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("fleet_enabled", enabled).apply()
        FleetManager.syncState(context)
    }

    fun code(context: Context): String = prefs(context).getString("fleet_code", "").orEmpty()
    fun setCode(context: Context, code: String) {
        val normalized = FleetCrypto.normalizeCode(code)
        prefs(context).edit().putString("fleet_code", normalized).apply()
        FleetManager.syncState(context)
    }

    fun deviceId(context: Context): String {
        val existing = prefs(context).getString("fleet_device_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs(context).edit().putString("fleet_device_id", created).apply()
        return created
    }

    fun deviceName(context: Context): String {
        val saved = prefs(context).getString("fleet_device_name", null)
        if (!saved.isNullOrBlank()) return saved
        return Build.MODEL?.takeIf { it.isNotBlank() } ?: "GV Phone"
    }

    fun setDeviceName(context: Context, name: String) {
        val clean = name.trim().take(32).ifBlank { Build.MODEL ?: "GV Phone" }
        prefs(context).edit().putString("fleet_device_name", clean).apply()
    }

    fun broker(context: Context): String =
        prefs(context).getString("fleet_broker", MqttTlsFleetTransport.DEFAULT_BROKER)
            ?.trim()?.ifBlank { MqttTlsFleetTransport.DEFAULT_BROKER } ?: MqttTlsFleetTransport.DEFAULT_BROKER

    fun setBroker(context: Context, spec: String) {
        val clean = spec.trim().ifBlank { MqttTlsFleetTransport.DEFAULT_BROKER }
        prefs(context).edit().putString("fleet_broker", clean).apply()
        FleetManager.syncState(context)
    }
}

object FleetManager {
    const val PEER_STALE_MS = 25_000L
    private const val REPLY_COOLDOWN_MS = 2_000L

    private val lanTransport = LanFleetTransport()
    private var mqttConnected = false
    private var mqttNote: String? = null
    private var lastReplyMs = 0L
    private val mqttTransport = MqttTlsFleetTransport(
        brokerSpecProvider = { appContext?.let { FleetSettings.broker(it) } ?: MqttTlsFleetTransport.DEFAULT_BROKER },
        onStatusChange = { ok, note ->
            mqttConnected = ok
            mqttNote = note
            Disk.main.post { notifyListeners() }
        }
    )
    private val peerMap = ConcurrentHashMap<String, FleetSnapshot>()
    private var appContext: Context? = null
    private var tripFile: AtomicFile? = null
    private var running = false
    private var activeCode = ""
    private var activeBroker = ""

    var completedTrips: List<FleetSnapshot> = emptyList()
        private set
    val listeners = mutableSetOf<() -> Unit>()

    val peers: List<FleetSnapshot>
        get() = peerMap.values.sortedByDescending { it.updatedAtMs }

    val statusText: String
        get() {
            val ctx = appContext ?: return "Fleet off"
            if (!FleetSettings.enabled(ctx)) return "Fleet off"
            if (FleetSettings.code(ctx).length < 4) return "Enter a 4+ character Fleet Code"
            val online = peerMap.values.count { System.currentTimeMillis() - it.updatedAtMs <= PEER_STALE_MS }
            val peerLabel = "$online peer${if (online == 1) "" else "s"} recent"
            return when {
                !running -> "Fleet paused"
                mqttConnected -> "On-demand · Internet + LAN · $peerLabel"
                mqttNote != null -> "On-demand · LAN ($mqttNote) · $peerLabel"
                else -> "On-demand · LAN · $peerLabel"
            }
        }

    fun initialize(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        tripFile = AtomicFile(File(app.filesDir, "fleet-trips.json"))
        loadCompletedTrips()
        syncState(app)
    }

    fun syncState(context: Context) {
        val app = context.applicationContext
        if (appContext == null) initialize(app)
        val enabled = FleetSettings.enabled(app)
        val code = FleetCrypto.normalizeCode(FleetSettings.code(app))
        val broker = FleetSettings.broker(app)
        if (!enabled || code.length < 4) {
            stop()
            return
        }
        if (running && activeCode == code && activeBroker == broker) return
        stop()
        activeCode = code
        activeBroker = broker
        running = true
        val myId = FleetSettings.deviceId(app)
        val onIncoming: (FleetSnapshot) -> Unit = { incoming ->
            if (incoming.deviceId != myId) {
                if (incoming.completed && incoming.tripId != null) {
                    saveCompletedTrip(incoming)
                } else {
                    peerMap[incoming.deviceId] = incoming
                }
                Disk.main.post { notifyListeners() }
            }
        }
        val onRequest: (String) -> Unit = { requesterId ->
            if (requesterId != myId && (VehicleConnection.connected || TripEngine.active)) {
                val now = System.currentTimeMillis()
                if (now - lastReplyMs >= REPLY_COOLDOWN_MS) {
                    lastReplyMs = now
                    Disk.main.post { broadcastCurrent(app) }
                }
            }
        }
        lanTransport.start(code, onIncoming, onRequest)
        mqttTransport.start(code, onIncoming, onRequest)
        notifyListeners()
    }

    fun stop() {
        running = false
        activeCode = ""
        activeBroker = ""
        mqttConnected = false
        mqttNote = null
        lanTransport.stop()
        mqttTransport.stop()
        notifyListeners()
    }

    fun requestUpdate(context: Context) {
        val code = FleetCrypto.normalizeCode(FleetSettings.code(context))
        if (!FleetSettings.enabled(context) || code.length < 4) return
        val myId = FleetSettings.deviceId(context)
        lanTransport.publishRequest(myId, code)
        mqttTransport.publishRequest(myId, code)
    }

    fun broadcastCurrent(context: Context) {
        val code = FleetCrypto.normalizeCode(FleetSettings.code(context))
        if (!FleetSettings.enabled(context) || code.length < 4) return
        val stateLabel = when {
            TripEngine.autoPaused -> "AUTO_PAUSED"
            else -> TripEngine.state.name
        }
        val alerts = listOfNotNull(
            if (TripEngine.isOverSpeedActive) "OSL" else null,
            if (TripEngine.isProlongedDrivingActive) "PD 3h+" else null
        )
        val activeTrip = TripEngine.trip
        val preview = RouteStore.activePreview(activeTrip?.id)
        val snapshot = FleetSnapshot.fromTrip(
            deviceId = FleetSettings.deviceId(context),
            deviceName = FleetSettings.deviceName(context),
            trip = activeTrip,
            driverName = TripEngine.tripDriver?.name ?: DriverRepository.active?.name ?: "Driver",
            stateLabel = stateLabel,
            activeAlerts = alerts,
            completed = false,
            nowWallMs = System.currentTimeMillis(),
            routePreview = preview
        )
        lanTransport.publish(snapshot, code)
        mqttTransport.publish(snapshot, code)
    }

    fun publishCompleted(trip: Trip, routePreview: List<RoutePoint> = emptyList()) {
        val ctx = appContext ?: return
        val code = FleetCrypto.normalizeCode(FleetSettings.code(ctx))
        if (!FleetSettings.enabled(ctx) || code.length < 4) return
        val snapshot = FleetSnapshot.fromTrip(
            deviceId = FleetSettings.deviceId(ctx),
            deviceName = FleetSettings.deviceName(ctx),
            trip = trip,
            driverName = trip.driverName,
            stateLabel = "COMPLETED",
            activeAlerts = emptyList(),
            completed = true,
            nowWallMs = System.currentTimeMillis(),
            routePreview = routePreview
        )
        saveCompletedTrip(snapshot)
        // Publish retained to MQTT TLS + repeat briefly over UDP LAN.
        mqttTransport.publish(snapshot, code)
        lanTransport.publish(snapshot, code)
        Disk.main.postDelayed({ lanTransport.publish(snapshot, code) }, 1000L)
        Disk.main.postDelayed({ lanTransport.publish(snapshot, code) }, 2200L)
    }

    private fun saveCompletedTrip(snapshot: FleetSnapshot) {
        val file = tripFile ?: return
        Disk.execute {
            runCatching {
                val data = Disk.read(file)
                if (FleetStoreLogic.upsertCompletedTrip(data, snapshot)) {
                    Disk.write(file, data)
                    val parsed = List(data.length()) { FleetJson.decode(data.getJSONObject(it)) }
                        .sortedByDescending { it.updatedAtMs }
                    Disk.main.post {
                        completedTrips = parsed
                        notifyListeners()
                    }
                }
            }
        }
    }

    private fun loadCompletedTrips() {
        val file = tripFile ?: return
        Disk.execute {
            val parsed = runCatching {
                val data = Disk.read(file)
                List(data.length()) { FleetJson.decode(data.getJSONObject(it)) }
                    .sortedByDescending { it.updatedAtMs }
            }.getOrDefault(emptyList())
            Disk.main.post {
                completedTrips = parsed
                notifyListeners()
            }
        }
    }

    fun clearCompletedTrips(done: () -> Unit = {}) {
        val file = tripFile ?: return
        Disk.execute {
            runCatching { Disk.write(file, JSONArray()) }
            Disk.main.post {
                completedTrips = emptyList()
                notifyListeners()
                done()
            }
        }
    }

    fun clearPeers() {
        peerMap.clear()
        notifyListeners()
    }

    private fun notifyListeners() {
        listeners.toList().forEach { it() }
    }
}
