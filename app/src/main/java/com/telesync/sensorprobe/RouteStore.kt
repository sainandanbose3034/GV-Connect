package com.telesync.sensorprobe

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import java.io.File
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class RoutePoint(
    val tMs: Long,
    val lat: Double,
    val lng: Double,
    val speedMps: Double,
    val event: String? = null
)

internal object RouteMath {
    const val MIN_DISTANCE_M = 8.0
    const val MIN_INTERVAL_MS = 3_000L
    const val DRIFT_DISTANCE_M = 2.0
    const val MAX_ACCURACY_M = 35.0
    const val MAX_POINTS = 10_000

    fun isUsableFix(lat: Double, lng: Double, accuracyM: Double?): Boolean {
        if (!lat.isFinite() || !lng.isFinite()) return false
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return false
        if (lat == 0.0 && lng == 0.0) return false
        if (accuracyM != null && (!accuracyM.isFinite() || accuracyM < 0.0 || accuracyM > MAX_ACCURACY_M)) {
            return false
        }
        return true
    }

    fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2.0 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun shouldKeep(last: RoutePoint?, next: RoutePoint): Boolean {
        if (last == null) return true
        if (next.event != null) return true
        val moved = haversineMeters(last.lat, last.lng, next.lat, next.lng)
        if (moved >= MIN_DISTANCE_M) return true
        val elapsed = (next.tMs - last.tMs).coerceAtLeast(0L)
        return elapsed >= MIN_INTERVAL_MS && moved >= DRIFT_DISTANCE_M
    }

    fun appendWithCap(points: MutableList<RoutePoint>, next: RoutePoint) {
        if (!shouldKeep(points.lastOrNull(), next)) return
        if (points.size >= MAX_POINTS) {
            // Keep events and thin every other regular point when exceeding cap.
            val thinned = ArrayList<RoutePoint>(points.size / 2 + 1)
            points.forEachIndexed { i, p ->
                if (i == 0 || i == points.lastIndex || p.event != null || i % 2 == 0) {
                    thinned.add(p)
                }
            }
            points.clear()
            points.addAll(thinned)
        }
        points.add(next)
    }

    /** Downsamples a route for compact encrypted Fleet sharing while keeping start, end, and events. */
    fun downsampleForPreview(points: List<RoutePoint>, maxPoints: Int = 60): List<RoutePoint> {
        if (points.isEmpty()) return emptyList()
        fun compact(p: RoutePoint) = RoutePoint(
            tMs = p.tMs,
            lat = kotlin.math.round(p.lat * 100_000.0) / 100_000.0,
            lng = kotlin.math.round(p.lng * 100_000.0) / 100_000.0,
            speedMps = kotlin.math.round(p.speedMps * 10.0) / 10.0,
            event = p.event
        )
        if (points.size <= maxPoints) return points.map(::compact)
        val keep = java.util.TreeSet<Int>()
        keep.add(0)
        keep.add(points.lastIndex)
        points.forEachIndexed { idx, p -> if (p.event != null && keep.size < maxPoints) keep.add(idx) }
        val remaining = (maxPoints - keep.size).coerceAtLeast(0)
        if (remaining > 0) {
            val step = (points.size - 1).toDouble() / (remaining + 1)
            for (k in 1..remaining) {
                keep.add((k * step).toInt().coerceIn(0, points.lastIndex))
            }
        }
        return keep.map { compact(points[it]) }
    }
}

internal object RouteJson {
    fun encode(points: List<RoutePoint>): JSONArray = JSONArray().apply {
        points.forEach { p ->
            val row = JSONArray()
                .put(p.tMs)
                .put(p.lat)
                .put(p.lng)
                .put(p.speedMps)
            if (p.event != null) row.put(p.event)
            put(row)
        }
    }

    fun decode(array: JSONArray): List<RoutePoint> = buildList(array.length()) {
        for (i in 0 until array.length()) {
            val row = array.optJSONArray(i) ?: continue
            if (row.length() < 4) continue
            val tMs = row.optLong(0)
            val lat = row.optDouble(1, Double.NaN)
            val lng = row.optDouble(2, Double.NaN)
            val speed = row.optDouble(3, 0.0)
            val event = if (row.length() >= 5 && !row.isNull(4)) row.optString(4).takeIf { it.isNotEmpty() } else null
            if (lat.isFinite() && lng.isFinite()) {
                add(RoutePoint(tMs, lat, lng, if (speed.isFinite()) speed else 0.0, event))
            }
        }
    }
}

object RouteStore {
    private var routeDir: File? = null
    private val lock = Any()
    private var activeTripId: String? = null
    private val activePoints = mutableListOf<RoutePoint>()
    private var pendingEvent: String? = null
    private var dirty = false
    private val cache = android.util.LruCache<String, List<RoutePoint>>(64)
    private val transientRoutes = java.util.concurrent.ConcurrentHashMap<String, List<RoutePoint>>()

    fun putTransient(key: String, points: List<RoutePoint>) {
        transientRoutes[key] = points
    }

    fun takeTransient(key: String): List<RoutePoint>? = transientRoutes.remove(key)

    fun activePreview(tripId: String?, maxPoints: Int = 60): List<RoutePoint> {
        if (tripId == null) return emptyList()
        val copy = synchronized(lock) {
            if (activeTripId == tripId) activePoints.toList() else emptyList()
        }
        return RouteMath.downsampleForPreview(copy, maxPoints)
    }

    fun initialize(context: Context) {
        if (routeDir != null) return
        routeDir = File(context.filesDir, "routes").apply { mkdirs() }
    }

    private fun fileFor(tripId: String): File? {
        val dir = routeDir ?: return null
        val safe = tripId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(dir, "$safe.json")
    }

    fun exists(tripId: String): Boolean {
        val file = fileFor(tripId) ?: return false
        return file.isFile && file.length() > 4L
    }

    fun begin(tripId: String, loadExisting: Boolean = false) {
        val existing = if (loadExisting) {
            fileFor(tripId)?.takeIf { it.isFile }?.let { f ->
                runCatching { RouteJson.decode(JSONArray(f.readText())) }.getOrNull()
            }.orEmpty()
        } else emptyList()
        synchronized(lock) {
            activeTripId = tripId
            activePoints.clear()
            activePoints.addAll(existing)
            pendingEvent = null
            dirty = false
        }
    }

    fun tagEvent(event: String) {
        synchronized(lock) {
            if (activeTripId == null) return
            val last = activePoints.lastOrNull()
            if (last != null && last.event == null && System.currentTimeMillis() - last.tMs <= 2_500L) {
                activePoints[activePoints.lastIndex] = last.copy(event = event)
                dirty = true
            } else {
                pendingEvent = event
            }
        }
    }

    fun recordFix(tMs: Long, lat: Double, lng: Double, speedMps: Double, accuracyM: Double?) {
        if (!RouteMath.isUsableFix(lat, lng, accuracyM)) return
        synchronized(lock) {
            if (activeTripId == null) return
            val ev = pendingEvent
            val before = activePoints.size
            RouteMath.appendWithCap(activePoints, RoutePoint(tMs, lat, lng, speedMps.coerceAtLeast(0.0), ev))
            if (activePoints.size > before) {
                pendingEvent = null
                dirty = true
            }
        }
    }

    fun checkpoint(tripId: String, force: Boolean = false) {
        val snapshot: List<RoutePoint>
        synchronized(lock) {
            if (activeTripId != tripId || activePoints.isEmpty()) return
            if (!force && !dirty) return
            snapshot = activePoints.toList()
            dirty = false
        }
        val target = fileFor(tripId) ?: return
        Disk.execute {
            runCatching {
                target.parentFile?.mkdirs()
                Disk.write(AtomicFile(target), RouteJson.encode(snapshot))
            }.onFailure { android.util.Log.w("GV-Connect", "Could not save route checkpoint", it) }
        }
    }

    fun finish(tripId: String): List<RoutePoint> {
        val preview = activePreview(tripId)
        cache.remove(tripId)
        checkpoint(tripId, force = true)
        synchronized(lock) {
            if (activeTripId == tripId) {
                activeTripId = null
                activePoints.clear()
                pendingEvent = null
                dirty = false
            }
        }
        return preview
    }

    fun load(tripId: String, done: (List<RoutePoint>) -> Unit) {
        cache.get(tripId)?.let { cached ->
            Disk.main.post { done(cached) }
            return
        }
        val target = fileFor(tripId)
        Disk.execute {
            val points = target?.takeIf { it.isFile }?.let { f ->
                runCatching { RouteJson.decode(JSONArray(f.readText())) }.getOrNull()
            }.orEmpty()
            if (points.isNotEmpty()) cache.put(tripId, points)
            Disk.main.post { done(points) }
        }
    }

    fun clearAll() {
        cache.evictAll()
        synchronized(lock) {
            activeTripId = null
            activePoints.clear()
            pendingEvent = null
            dirty = false
        }
        val dir = routeDir ?: return
        Disk.execute {
            runCatching { dir.listFiles()?.forEach { it.delete() } }
        }
    }
}
