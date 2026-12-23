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
    val bumpCount: Int = 0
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

    fun encode(t: Trip) = JSONObject()
        .put("id", t.id).put("driverId", t.driverId).put("driverName", t.driverName)
        .put("startTimeMs", t.startTimeMs).put("endTimeMs", t.endTimeMs).put("durationMs", t.durationMs)
        .put("movingTimeMs", t.movingTimeMs).put("idleTimeMs", t.idleTimeMs).put("distanceKm", t.distanceKm)
        .put("avgSpeedKmh", t.avgSpeedKmh).put("movingAvgSpeedKmh", t.movingAvgSpeedKmh)
        .put("maxSpeedKmh", t.maxSpeedKmh).put("stopsCount", t.stopsCount)
        .put("harshBrakeCount", t.harshBrakeCount).put("rapidAccelCount", t.rapidAccelCount)
        .put("smoothnessScore", t.smoothnessScore ?: JSONObject.NULL).put("sampleCount", t.sampleCount)
        .put("sharpCornerCount", t.sharpCornerCount).put("bumpCount", t.bumpCount)

    fun decode(o: JSONObject, index: Int): Trip = with(o) {
        val start = optLong("startTimeMs", optLong("startTimestamp"))
        val end = optLong("endTimeMs", optLong("endTimestamp"))
        Trip(optString("id", "legacy-$start-$end-$index"), optString("driverId", "default"),
            optString("driverName", "Default Driver"), start, end, optLong("durationMs"),
            optLong("movingTimeMs"), optLong("idleTimeMs"), optDouble("distanceKm", 0.0),
            optDouble("avgSpeedKmh", 0.0), optDouble("movingAvgSpeedKmh", 0.0),
            optDouble("maxSpeedKmh", 0.0), optInt("stopsCount"), optInt("harshBrakeCount"),
            optInt("rapidAccelCount"), if (isNull("smoothnessScore")) null else getInt("smoothnessScore"),
            optInt("sampleCount"), optInt("sharpCornerCount"), optInt("bumpCount"))
    }
}

object TripStore {
    private lateinit var file: AtomicFile
    val listeners = mutableSetOf<() -> Unit>()
    fun initialize(context: Context) {
        if (::file.isInitialized) return
        file = AtomicFile(File(context.filesDir, "trips.json"))
        Disk.execute {
            runCatching {
                val data = Disk.read(file)
                if (TripJson.removeLegacyCoordinates(data)) Disk.write(file, data)
            }.onFailure { android.util.Log.w("GV-Connect", "Could not remove legacy coordinate keys", it) }
        }
    }
    fun append(trip: Trip, done: (Boolean) -> Unit) = update(done) {
        Disk.write(file, Disk.read(file).put(TripJson.encode(trip)))
    }
    fun clear(done: (Boolean) -> Unit) = update(done) { Disk.write(file, JSONArray()) }
    private fun update(done: (Boolean) -> Unit, action: () -> Unit) {
        Disk.execute {
            val ok = runCatching(action).isSuccess
            Disk.main.post { done(ok); if (ok) listeners.toList().forEach { it() } }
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
