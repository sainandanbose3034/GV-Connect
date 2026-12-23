package com.telesync.sensorprobe

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TripTest {
    private val driver = Driver("a", "Alex", "Sage", 1, true)

    @Test fun integratesSpeedAndStopsUsingElapsedIntervals() {
        val meter = TripMeter(0, 100, driver)
        meter.sample(0, 10.0)
        meter.sample(2500, 0.0)
        meter.sample(3500, 0.0)
        val trip = meter.snapshot(4000, 4100, true)
        assertEquals(0.025, trip.distanceKm, 1e-9)
        assertEquals(2500L, trip.movingTimeMs)
        assertEquals(1500L, trip.idleTimeMs)
        assertEquals(1, trip.stopsCount)
        assertEquals(36.0, trip.movingAvgSpeedKmh, 1e-9)
        assertEquals(36.0, trip.maxSpeedKmh, 1e-9)
    }

    @Test fun capsSparseVehicleSamplesAndBreaksOnMissingSamples() {
        val meter = TripMeter(0, 100, driver)
        meter.sample(0, 10.0)
        meter.sample(5000, 10.0)
        meter.sample(10001, 20.0)
        meter.sample(10500, null)
        meter.sample(11000, 20.0)
        val trip = meter.snapshot(17000, 17100, true)
        assertEquals(0.20998, trip.distanceKm, 1e-9)
        assertEquals(15499L, trip.movingTimeMs)
        assertEquals(4, trip.sampleCount)
    }

    @Test fun pausedTimeAndOfflineTimeDoNotCarryIntoResumedTrip() {
        val meter = TripMeter(0, 100, driver)
        meter.sample(0, 10.0)
        meter.pause(1000)
        assertEquals(1000L, meter.snapshot(9000, 9100, true).durationMs)
        meter.resume(9000)
        meter.sample(9000, 20.0)
        val first = meter.snapshot(10000, 10100, true)
        val resumed = TripMeter(50000, first.startTimeMs, driver, first)
        resumed.sample(50000, 5.0)
        val next = resumed.snapshot(51000, 51100, true)
        assertEquals(first.id, next.id)
        assertEquals(first.startTimeMs, next.startTimeMs)
        assertEquals(3000L, next.durationMs)
        assertEquals(0.035, next.distanceKm, 1e-9)
    }

    @Test fun recoveryUpdatesOnlyTheMatchingTripAndIsIdempotent() {
        val meter = TripMeter(0, 100, driver)
        meter.sample(0, 10.0)
        val saved = meter.snapshot(1000, 1100, true)
        val interrupted = meter.snapshot(2000, 2100, true)
        val legacy = JSONObject("""{"startTimestamp":1,"endTimestamp":99,"distanceKm":3.0}""")
        val history = org.json.JSONArray().put(legacy).put(TripJson.encode(saved))
        val checkpoint = org.json.JSONArray().put(TripJson.encode(interrupted))
        assertTrue(TripJson.recover(history, checkpoint))
        assertFalse(TripJson.recover(history, checkpoint))
        assertEquals(2, history.length())
        assertEquals(legacy.toString(), history.getJSONObject(0).toString())
        assertEquals(interrupted, TripJson.decode(history.getJSONObject(1), 1))
    }

    @Test fun countsHarshEventsWithCooldownAndBoundsScore() {
        val meter = TripMeter(0, 100, driver)
        meter.sample(0, 10.0)
        meter.sample(1000, 5.0)
        meter.sample(2000, 0.0)
        meter.sample(3000, 5.0)
        meter.inertial(3000, 1.0, true)
        meter.inertial(3500, 1.0, true)
        meter.inertial(3500, 16.0, false)
        val trip = meter.snapshot(4000, 4100)
        assertEquals(1, trip.harshBrakeCount)
        assertEquals(1, trip.rapidAccelCount)
        assertEquals(1, trip.sharpCornerCount)
        assertEquals(1, trip.bumpCount)
        assertEquals(79, trip.smoothnessScore)
        assertEquals(0, smoothness(500, 500, 500, 500))
        assertNull(TripMeter(0, 0, driver).snapshot(1000, 1000).smoothnessScore)
    }

    @Test fun vehicleTripRoundTripsThroughJsonFile() {
        val meter = TripMeter(0, 100, driver)
        meter.sample(0, 10.0)
        meter.sample(1000, 0.0)
        val trip = meter.snapshot(1200, 1300, true)
        val file = java.nio.file.Files.createTempFile("gv-trip-", ".json").toFile()
        try {
            file.writeText(TripJson.encode(trip).toString())
            assertEquals(trip, TripJson.decode(JSONObject(file.readText()), 0))
        } finally {
            file.delete()
        }
    }

    @Test fun legacyTripsAndDriverFiltersRetainHistory() {
        val old = TripJson.decode(JSONObject("""{"startTimestamp":100,"endTimestamp":4100,
            "durationMs":4000,"distanceKm":0.1,"avgSpeedKmh":90,"maxSpeedKmh":100,"sampleCount":5}"""), 0)
        val a = TripMeter(0, 200, driver).snapshot(1000, 1200)
        val b = a.copy(id = "b-trip", driverId = "b", driverName = "Blair", startTimeMs = 300)
        val trips = listOf(b, a, old)
        assertEquals("default", old.driverId)
        assertEquals(100L, old.startTimeMs)
        assertEquals(0.1, old.distanceKm, 1e-9)
        assertEquals(listOf(a), filterTrips(trips, "a", null))
        assertEquals(listOf(b), filterTrips(trips, "b", 250))
        assertEquals(listOf(old), filterTrips(trips, "default", null))
        assertEquals(listOf(b, a), filterTrips(trips, null, 200))
    }
    @Test fun boundSessionTakesPrecedenceOverProjectionProvider() {
        assertEquals(CarConnectionState.DISCONNECTED,
            CarConnectionState.resolve(projected = false, activeSession = false))
        assertEquals(CarConnectionState.WAITING_FOR_APP,
            CarConnectionState.resolve(projected = true, activeSession = false))
        assertEquals(CarConnectionState.CONNECTED,
            CarConnectionState.resolve(projected = false, activeSession = true))
        assertEquals(CarConnectionState.CONNECTED,
            CarConnectionState.resolve(projected = true, activeSession = true))
    }

    @Test fun themePresetSelectionFallsBackToSage() {
        assertEquals("Ocean", GvTheme.select("Ocean").name)
        assertEquals("amber", GvTheme.select("amber").name.lowercase())
        assertEquals("Sage", GvTheme.select("unknown-theme").name)
        assertEquals("Sage", GvTheme.current.name)
    }

    @Test fun driverPromptShowsOncePerConnectionWhenNoTripIsActive() {
        assertFalse(shouldPromptDriver(connected = false, tripActive = false, pickedForConnection = false))
        assertFalse(shouldPromptDriver(connected = true, tripActive = false, pickedForConnection = false, enabled = false))
        assertTrue(shouldPromptDriver(connected = true, tripActive = false, pickedForConnection = false))
        assertFalse(shouldPromptDriver(connected = true, tripActive = true, pickedForConnection = false))
        assertFalse(shouldPromptDriver(connected = true, tripActive = false, pickedForConnection = true))
    }

    @Test fun autoStartTriggersOnCrossingAboveFifteenKmh() {
        assertFalse(shouldAutoStart(enabled = false, active = false, canStart = true,
            previousSpeedMps = 0.0, currentSpeedMps = 20.0 / 3.6))
        assertFalse(shouldAutoStart(enabled = true, active = true, canStart = false,
            previousSpeedMps = 0.0, currentSpeedMps = 20.0 / 3.6))
        assertFalse(shouldAutoStart(enabled = true, active = false, canStart = false,
            previousSpeedMps = 0.0, currentSpeedMps = 20.0 / 3.6))
        assertFalse(shouldAutoStart(enabled = true, active = false, canStart = true,
            previousSpeedMps = 14.0 / 3.6, currentSpeedMps = 15.0 / 3.6))
        assertTrue(shouldAutoStart(enabled = true, active = false, canStart = true,
            previousSpeedMps = 14.0 / 3.6, currentSpeedMps = 15.5 / 3.6))
        assertTrue(shouldAutoStart(enabled = true, active = false, canStart = true,
            previousSpeedMps = null, currentSpeedMps = 20.0 / 3.6))
        assertFalse(shouldAutoStart(enabled = true, active = false, canStart = true,
            previousSpeedMps = 20.0 / 3.6, currentSpeedMps = 25.0 / 3.6))
    }

    @Test fun autoPauseRespectsConfiguredDelayAndOffSetting() {
        assertFalse(shouldAutoPause(null, 200_000L, 15_000L))
        assertFalse(shouldAutoPause(0L, 200_000L, 0L))
        assertFalse(shouldAutoPause(10_000L, 24_999L, 15_000L))
        assertTrue(shouldAutoPause(10_000L, 25_000L, 15_000L))
        assertFalse(shouldAutoPause(0L, 119_999L, 120_000L))
        assertTrue(shouldAutoPause(0L, 120_000L, 120_000L))
    }

    @Test fun migrationDropsOldCoordinatesAndPreservesTripMetrics() {
        val old = JSONObject("""{"distanceKm":6.2,"breadcrumbs":[[12,77]],"lastParkedLat":12,"lastParkedLng":77}""")
        val rows = org.json.JSONArray().put(old)
        assertTrue(TripJson.removeLegacyCoordinates(rows))
        assertEquals(setOf("distanceKm"), old.keys().asSequence().toSet())
        assertEquals(6.2, TripJson.decode(old, 0).distanceKm, 1e-9)
        assertFalse(TripJson.removeLegacyCoordinates(rows))
    }

}
