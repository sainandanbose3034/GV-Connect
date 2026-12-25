package com.telesync.sensorprobe

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Trip(
    val id: String, val driverId: String, val driverName: String, val startTimeMs: Long,
    val endTimeMs: Long, val durationMs: Long, val movingTimeMs: Long, val idleTimeMs: Long,
    val distanceKm: Double, val avgSpeedKmh: Double, val movingAvgSpeedKmh: Double,
    val maxSpeedKmh: Double, val stopsCount: Int, val harshBrakeCount: Int, val rapidAccelCount: Int,
    val smoothnessScore: Int?, val sampleCount: Int, val sharpCornerCount: Int = 0,
    val bumpCount: Int = 0,
    val accelBeforeTurnCount: Int = 0,
    val brakeAfterTurnCount: Int = 0,
    val overSpeedCount: Int = 0,
    val overSpeedMs: Long = 0L,
    val frequentAccelBrakeCount: Int = 0,
    val prolongedDrivingCount: Int = 0,
    val peakHoursEventCount: Int = 0,
    val carImuAvailable: Boolean = false,
    val jerkCount: Int = 0
)

internal object TripJson {
    fun removeLegacyCoordinates(data: JSONArray): Boolean {
        var changed = false
        for (index in 0 until data.length()) {
            val trip = data.optJSONObject(index) ?: continue
            for (key in listOf("lastParkedLat", "lastParkedLng", "breadcrumbs")) {
                if (trip.has(key)) {
                    trip.remove(key)
                    changed = true
                }
            }
        }
        return changed
    }

    fun upsert(data: JSONArray, trip: Trip) {
        val index = (0 until data.length()).firstOrNull {
            data.optJSONObject(it)?.optString("id") == trip.id
        } ?: data.length()
        data.put(index, encode(trip))
    }

    fun recover(data: JSONArray, checkpoint: JSONArray): Boolean {
        val interrupted = checkpoint.optJSONObject(0) ?: return false
        val trip = decode(interrupted, 0)
        if (trip.sampleCount == 0) return false
        val savedEnd = (0 until data.length()).firstNotNullOfOrNull { index ->
            val row = data.optJSONObject(index)?.takeIf { it.optString("id") == trip.id }
            row?.let { decode(it, index).endTimeMs }
        }
        if (savedEnd != null && savedEnd >= trip.endTimeMs) return false
        upsert(data, trip)
        return true
    }

    fun encode(t: Trip) = JSONObject()
        .put("id", t.id).put("driverId", t.driverId).put("driverName", t.driverName)
        .put("startTimeMs", t.startTimeMs).put("endTimeMs", t.endTimeMs).put("durationMs", t.durationMs)
        .put("movingTimeMs", t.movingTimeMs).put("idleTimeMs", t.idleTimeMs).put("distanceKm", t.distanceKm)
        .put("avgSpeedKmh", t.avgSpeedKmh).put("movingAvgSpeedKmh", t.movingAvgSpeedKmh)
        .put("maxSpeedKmh", t.maxSpeedKmh).put("stopsCount", t.stopsCount)
        .put("harshBrakeCount", t.harshBrakeCount).put("rapidAccelCount", t.rapidAccelCount)
        .put("smoothnessScore", t.smoothnessScore ?: JSONObject.NULL).put("sampleCount", t.sampleCount)
        .put("sharpCornerCount", t.sharpCornerCount).put("bumpCount", t.bumpCount)
        .put("accelBeforeTurnCount", t.accelBeforeTurnCount)
        .put("brakeAfterTurnCount", t.brakeAfterTurnCount)
        .put("overSpeedCount", t.overSpeedCount)
        .put("overSpeedMs", t.overSpeedMs)
        .put("frequentAccelBrakeCount", t.frequentAccelBrakeCount)
        .put("prolongedDrivingCount", t.prolongedDrivingCount)
        .put("peakHoursEventCount", t.peakHoursEventCount)
        .put("carImuAvailable", t.carImuAvailable)
        .put("jerkCount", t.jerkCount)

    fun decode(o: JSONObject, index: Int): Trip = with(o) {
        val start = optLong("startTimeMs", optLong("startTimestamp"))
        val end = optLong("endTimeMs", optLong("endTimestamp"))
        Trip(optString("id", "legacy-$start-$end-$index"), optString("driverId", "default"),
            optString("driverName", "Default Driver"), start, end, optLong("durationMs"),
            optLong("movingTimeMs"), optLong("idleTimeMs"), optDouble("distanceKm", 0.0),
            optDouble("avgSpeedKmh", 0.0), optDouble("movingAvgSpeedKmh", 0.0),
            optDouble("maxSpeedKmh", 0.0), optInt("stopsCount"), optInt("harshBrakeCount"),
            optInt("rapidAccelCount"), if (isNull("smoothnessScore")) null else getInt("smoothnessScore"),
            optInt("sampleCount"), optInt("sharpCornerCount"), optInt("bumpCount"),
            optInt("accelBeforeTurnCount", 0), optInt("brakeAfterTurnCount", 0),
            optInt("overSpeedCount", 0), optLong("overSpeedMs", 0L),
            optInt("frequentAccelBrakeCount", 0), optInt("prolongedDrivingCount", 0),
            optInt("peakHoursEventCount", 0), optBoolean("carImuAvailable", false),
            optInt("jerkCount", 0))
    }
}

object TripStore {
    private lateinit var file: AtomicFile
    private lateinit var recovery: AtomicFile
    var saved: List<Trip> = emptyList()
        private set
    val listeners = mutableSetOf<() -> Unit>()
    fun initialize(context: Context) {
        if (::file.isInitialized) return
        file = AtomicFile(File(context.filesDir, "trips.json"))
        recovery = AtomicFile(File(context.filesDir, "active-trip.json"))
        Disk.execute {
            runCatching {
                val data = Disk.read(file)
                val migrated = TripJson.removeLegacyCoordinates(data)
                val checkpoint = runCatching { Disk.read(recovery) }
                    .onFailure { android.util.Log.w("GV-Connect", "Could not read trip checkpoint", it) }
                    .getOrNull()
                val restored = checkpoint?.let { TripJson.recover(data, it) } == true
                if (restored || migrated) Disk.write(file, data)
                if (checkpoint != null && checkpoint.length() > 0) recovery.delete()
                publish(data)
            }.onFailure { android.util.Log.w("GV-Connect", "Could not initialize trip history", it) }
        }
    }
    fun checkpoint(trip: Trip) {
        Disk.execute {
            runCatching { Disk.write(recovery, JSONArray().put(TripJson.encode(trip))) }
                .onFailure { android.util.Log.w("GV-Connect", "Could not checkpoint trip", it) }
        }
    }

    private fun publish(data: JSONArray) {
        val trips = List(data.length()) { TripJson.decode(data.getJSONObject(it), it) }
            .sortedByDescending { it.endTimeMs }
        Disk.main.post {
            saved = trips
            listeners.toList().forEach { it() }
        }
    }

    fun append(trip: Trip, done: (Boolean) -> Unit) = update(done) {
        Disk.read(file).also {
            TripJson.upsert(it, trip)
            Disk.write(file, it)
            recovery.delete()
        }
    }

    fun clear(done: (Boolean) -> Unit) = update(done) {
        RouteStore.clearAll()
        JSONArray().also { Disk.write(file, it) }
    }

    private fun update(done: (Boolean) -> Unit, action: () -> JSONArray) {
        Disk.execute {
            val ok = runCatching { publish(action()) }.isSuccess
            Disk.main.post { done(ok) }
        }
    }
    fun load(done: (List<Trip>?) -> Unit) {
        Disk.execute {
            val result = runCatching {
                val json = Disk.read(file)
                List(json.length()) { TripJson.decode(json.getJSONObject(it), it) }
                    .sortedByDescending { it.startTimeMs }
            }.getOrNull()
            Disk.main.post { done(result) }
        }
    }
}
