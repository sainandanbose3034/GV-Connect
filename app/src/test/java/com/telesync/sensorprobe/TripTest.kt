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
        assertTrue(trip.carImuAvailable)
        // Trip is < 2 km so safety score is N/A (null) while raw counts stay recorded.
        assertNull(trip.smoothnessScore)
        assertEquals(0, smoothness(500, 500, 500, 500))
        assertNull(TripMeter(0, 0, driver).snapshot(1000, 1000).smoothnessScore)
    }

    @Test fun threeAxisImuHandlesTiltedGravityAndDetectsEvents() {
        val meter = TripMeter(0, 100, driver)
        meter.sample(0, 10.0)
        meter.sample(1000, 12.0) // positive speed trend (+2.0 m/s^2)
        // Tilted mounting where gravity rests on Y instead of Z.
        meter.inertial(1000, 0.0, 9.81, 0.0, gyro = false)
        // Large horizontal surge along X corroborates rising speed trend -> HA.
        meter.inertial(1200, 4.5, 9.81, 0.0, gyro = false)
        // Vertical bump spike along Y (gravity axis).
        meter.inertial(1500, 0.0, 15.0, 0.0, gyro = false)
        // 3-axis gyro turn above threshold while moving > 10 km/h -> HT.
        meter.inertial(2000, 0.3, 0.4, 0.5, gyro = true) // mag ~0.707 >= 0.55
        val trip = meter.snapshot(2500, 2600, true)
        assertEquals(1, trip.rapidAccelCount)
        assertEquals(1, trip.bumpCount)
        assertEquals(1, trip.sharpCornerCount)
        assertTrue(trip.carImuAvailable)
    }

    @Test fun compoundEventsDetectAbtAndBatOnlyWithinWindow() {
        // Positive case: HA -> HT (2s later) -> HB (2s later)
        val positive = TripMeter(0, 100, driver)
        positive.sample(0, 5.0)
        positive.sample(1000, 9.0) // HA (+4 m/s^2) at t=1000
        positive.inertial(3000, 0.0, 0.0, 0.8, gyro = true) // HT at t=3000 (2s after HA) -> ABT!
        positive.sample(4000, 9.0)
        positive.sample(5000, 5.0) // HB (-4 m/s^2) at t=5000 (2s after HT) -> BAT!
        val posTrip = positive.snapshot(5500, 5600, true)
        assertEquals(1, posTrip.accelBeforeTurnCount)
        assertEquals(1, posTrip.brakeAfterTurnCount)

        // Negative case: HA 6s before HT, HB 6s after HT (outside 4s window)
        val negative = TripMeter(0, 100, driver)
        negative.sample(0, 5.0)
        negative.sample(1000, 9.0) // HA at t=1000
        negative.sample(5000, 9.0)
        negative.inertial(7000, 0.0, 0.0, 0.8, gyro = true) // HT at t=7000 (6s after HA)
        negative.sample(11000, 9.0)
        negative.sample(13000, 9.0)
        negative.sample(13500, 6.0) // HB at t=13500 (6.5s after HT)
        val negTrip = negative.snapshot(14000, 14100, true)
        assertEquals(0, negTrip.accelBeforeTurnCount)
        assertEquals(0, negTrip.brakeAfterTurnCount)
    }

    @Test fun overspeedUsesHysteresisAndAccumulatesDuration() {
        val meter = TripMeter(0, 100, driver, speedLimitKmh = 80)
        val kmh85 = 85.0 / 3.6
        val kmh78 = 78.0 / 3.6 // still inside 4 km/h hysteresis band (80 - 4 = 76)
        val kmh75 = 75.0 / 3.6 // drops below 76 -> re-arms!
        meter.sample(0, kmh85)      // episode #1 starts
        meter.sample(2000, kmh78)   // +2000 ms, still in episode #1
        meter.sample(4000, kmh85)   // +2000 ms, still episode #1 (no double count)
        meter.sample(6000, kmh75)   // +2000 ms, re-arms
        meter.sample(8000, kmh85)   // episode #2 starts
        val trip = meter.snapshot(10000, 10100, true) // +2000 ms
        assertEquals(2, trip.overSpeedCount)
        assertEquals(8000L, trip.overSpeedMs)
    }

    @Test fun frequentAccelBrakeDetectsRollingClusterWithCooldown() {
        val meter = TripMeter(0, 100, driver)
        meter.sample(0, 5.0)
        meter.sample(1000, 9.0)   // HA #1
        meter.sample(2000, 9.0)
        meter.sample(5000, 9.0)
        meter.sample(6000, 5.0)   // HB #2
        meter.sample(9000, 5.0)
        meter.sample(10000, 9.0)  // HA #3 -> FAB #1!
        meter.sample(13000, 9.0)
        meter.sample(14000, 5.0)  // HB #4 within cooldown -> still FAB #1
        val trip = meter.snapshot(15000, 15100, true)
        assertEquals(1, trip.frequentAccelBrakeCount)
    }

    @Test fun prolongedDrivingTriggersAfterThreeHoursAndResetsAfterRest() {
        val meter = TripMeter(0, 100, driver)
        val hour = 3_600_000L
        meter.sample(0, 10.0)
        meter.sample(2 * hour, 10.0)
        // Short 5-minute pause does NOT reset continuous driving timer.
        meter.pause(2 * hour)
        meter.resume(2 * hour + 5 * 60_000L)
        meter.sample(3 * hour + 6 * 60_000L, 10.0) // > 3h continuous driving -> PD #1
        assertEquals(1, meter.snapshot(3 * hour + 6 * 60_000L, 999).prolongedDrivingCount)
        assertTrue(meter.isProlongedDriving)

        // Long 15-minute rest break resets the PD timer and flag.
        meter.pause(3 * hour + 6 * 60_000L)
        meter.resume(3 * hour + 21 * 60_000L)
        assertFalse(meter.isProlongedDriving)
        meter.sample(6 * hour + 22 * 60_000L, 10.0) // another > 3h -> PD #2
        assertEquals(2, meter.snapshot(6 * hour + 22 * 60_000L, 999).prolongedDrivingCount)
    }

    @Test fun safetyScoreEligibilityPeakWeightingAndBandsWork() {
        assertNull(safetyScore(0.15, 0, 0, 0, 0, 0, 0, 0, 0L, 0, 0, true))
        val leisure = safetyScore(10.0, 2, 0, 1, 0, 0, 0, 0, 0L, 0, 0, true)
        val peak = safetyScore(10.0, 2, 0, 1, 0, 0, 0, 0, 0L, 0, 3, true)
        val unweighted = safetyScore(10.0, 2, 0, 1, 0, 0, 0, 0, 0L, 0, 3, false)
        assertEquals(79, leisure)
        assertEquals(74, peak)
        assertEquals(leisure, unweighted)
        assertEquals("Excellent", safetyBand(85))
        assertEquals("Good", safetyBand(68))
        assertEquals("Fair", safetyBand(50))
        assertEquals("Needs Focus", safetyBand(49))
        assertEquals("N/A", safetyBand(null))

        val utc = java.time.ZoneId.of("UTC")
        val peakMs = java.time.ZonedDateTime.of(2026, 1, 1, 9, 30, 0, 0, utc).toInstant().toEpochMilli()
        val leisureMs = java.time.ZonedDateTime.of(2026, 1, 1, 14, 0, 0, 0, utc).toInstant().toEpochMilli()
        assertTrue(isPeakHour(peakMs, utc))
        assertFalse(isPeakHour(leisureMs, utc))
    }

    @Test fun speedOnlyFallbackAndShortTripFilterAndCsvExport() {
        val meter = TripMeter(0, 100, driver)
        meter.sample(0, 10.0)
        meter.sample(5000, 10.0)
        val speedOnly = meter.snapshot(5000, 5100, true)
        assertFalse(speedOnly.carImuAvailable)
        assertNull(speedOnly.smoothnessScore)

        val shortTrip = speedOnly.copy(id = "short", distanceKm = 0.8)
        val longTrip = speedOnly.copy(
            id = "long", distanceKm = 5.0, smoothnessScore = 90,
            accelBeforeTurnCount = 1, brakeAfterTurnCount = 2,
            overSpeedCount = 3, overSpeedMs = 12_000L,
            frequentAccelBrakeCount = 1, prolongedDrivingCount = 1,
            peakHoursEventCount = 4, carImuAvailable = true
        )
        assertEquals(listOf(shortTrip, longTrip), filterTrips(listOf(shortTrip, longTrip), null, null, false))
        assertEquals(listOf(longTrip), filterTrips(listOf(shortTrip, longTrip), null, null, true))

        val csv = formatCsv(listOf(longTrip))
        val lines = csv.trim().lines()
        assertTrue(lines[0].contains("ABT (Accel before turn)"))
        assertTrue(lines[0].contains("Rating band"))
        assertTrue(lines[1].contains("\"Excellent\""))
        assertTrue(lines[1].contains(",1,2,3,12000,1,1,4,true,\"Excellent\",0"))
    }

    @Test fun speedDerivedAccelerationAndJerkScoreWithoutCarImu() {
        assertFalse(SafetyConfig.USE_CAR_IMU_FOR_SCORING)
        val meter = TripMeter(0, 100, driver)
        // Cruise at 10 m/s for 25s (0.25 km) so trip exceeds 0.2 km score floor.
        var t = 0L
        repeat(5) {
            meter.sample(t, 10.0)
            t += 5000L
        }
        meter.sample(t, 10.0) // t = 25_000 ms
        t += 1000L
        // Realistic Grand Vitara acceleration (+2.4 m/s^2 in 1s -> below old 3.0 threshold!)
        meter.sample(t, 12.4)
        assertEquals(0.45 * 2.4, meter.currentAccelMps2!!, 1e-6)
        t += 1000L
        // Sudden reversal to hard brake (-2.6 m/s^2 -> jerk = -5.0 m/s^3)
        meter.sample(t, 9.8)
        t += 1000L
        // Impossible glitch jump (100 m/s in 1s) must be ignored.
        meter.sample(t, 109.8)
        val trip = meter.snapshot(t, t + 100, true)
        assertFalse(trip.carImuAvailable)
        assertEquals(1, trip.rapidAccelCount)
        assertEquals(1, trip.harshBrakeCount)
        assertEquals(1, trip.jerkCount)
        assertNotNull(trip.smoothnessScore)
        assertTrue(trip.smoothnessScore!! < 100)
        // Smoothness also drops smoothly from jerk alone without extreme HB/HA.
        val jerkScore = safetyScore(10.0, 0, 0, 0, 0, 0, 0, 0, 0L, 0, 0, false, jerkCount = 3)
        assertEquals(94, jerkScore)
    }

    @Test fun routeMathFiltersNoiseThinsPointsAndRoundTripsJson() {
        assertFalse(RouteMath.isUsableFix(0.0, 0.0, 5.0))
        assertFalse(RouteMath.isUsableFix(17.385, 78.486, 50.0)) // accuracy > 35m rejected
        assertFalse(RouteMath.isUsableFix(Double.NaN, 78.486, 5.0))
        assertTrue(RouteMath.isUsableFix(17.385, 78.486, 10.0))

        val points = mutableListOf<RoutePoint>()
        RouteMath.appendWithCap(points, RoutePoint(1000L, 17.38500, 78.48600, 10.0))
        // Stationary jitter (< 2m) dropped even after 5s.
        RouteMath.appendWithCap(points, RoutePoint(6000L, 17.38501, 78.48600, 0.0))
        assertEquals(1, points.size)
        // Event point always kept even at same coordinate.
        RouteMath.appendWithCap(points, RoutePoint(6500L, 17.38501, 78.48600, 12.0, "HB"))
        assertEquals(2, points.size)
        // Moving > 8m kept.
        RouteMath.appendWithCap(points, RoutePoint(7500L, 17.38515, 78.48600, 12.0))
        assertEquals(3, points.size)

        val encoded = RouteJson.encode(points)
        val decoded = RouteJson.decode(encoded)
        assertEquals(points, decoded)
        assertEquals("HB", decoded[1].event)
        assertNull(decoded[0].event)

        // Downsampling for Fleet caps size while keeping start, end, and events.
        val longRoute = List(150) { i ->
            RoutePoint(1000L + i * 1000L, 17.38 + i * 0.0002, 78.48 + i * 0.0002, 12.0, if (i == 42) "OSL" else null)
        }
        val preview = RouteMath.downsampleForPreview(longRoute, maxPoints = 60)
        assertTrue(preview.size <= 60)
        assertEquals(1000L, preview.first().tMs)
        assertEquals(longRoute.last().tMs, preview.last().tMs)
        assertTrue(preview.any { it.event == "OSL" })

        val fleetNoRoute = FleetSnapshot.fromTrip("d1", "Phone", null, "Alex", "IDLE", emptyList(), false, 1L)
        assertFalse(FleetJson.encode(fleetNoRoute).has("routePreview"))
        val fleetWithRoute = fleetNoRoute.copy(routePreview = preview)
        assertEquals(preview, FleetJson.decode(FleetJson.encode(fleetWithRoute)).routePreview)
    }

    @Test fun fleetSnapshotRoundTripsOmitsPrivateFieldsAndEncryptsWithCode() {
        val meter = TripMeter(0, 1000L, driver, speedLimitKmh = 80)
        meter.sample(0, 25.0) // 90 km/h -> OSL
        meter.sample(5000, 25.0)
        meter.inertial(2000, 0.0, 0.0, 16.0, gyro = false)
        val trip = meter.snapshot(5000, 6000L, true).copy(distanceKm = 3.5, smoothnessScore = 82)
        val snap = FleetSnapshot.fromTrip(
            deviceId = "dev-1",
            deviceName = "Brother Phone",
            trip = trip,
            driverName = "Alex",
            stateLabel = "RECORDING",
            activeAlerts = listOf("OSL"),
            completed = false,
            nowWallMs = 6500L
        )
        val json = FleetJson.encode(snap)
        // Explicitly verify skipped fields are NOT present in the fleet wire payload.
        assertFalse(json.has("liveSpeedKmh"))
        assertFalse(json.has("carImuAvailable"))
        assertFalse(json.has("latitude"))
        assertFalse(json.has("longitude"))

        val decoded = FleetJson.decode(json)
        assertEquals(snap, decoded)
        assertEquals("Good", decoded.ratingBand)
        assertEquals(listOf("OSL"), decoded.activeAlerts)

        val code = "GV482K"
        val encrypted = FleetCrypto.encrypt(json.toString(), code)
        val ok = FleetCrypto.decrypt(encrypted, encrypted.size, code)
        assertEquals(json.toString(), ok)
        assertNull(FleetCrypto.decrypt(encrypted, encrypted.size, "WRONG9"))
        // Tampering with ciphertext must fail GCM authentication.
        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        assertNull(FleetCrypto.decrypt(tampered, tampered.size, code))

        // Completed trip upsert deduplicates by tripId.
        val list = org.json.JSONArray()
        assertTrue(FleetStoreLogic.upsertCompletedTrip(list, snap.copy(completed = true)))
        assertTrue(FleetStoreLogic.upsertCompletedTrip(list, snap.copy(completed = true, distanceKm = 4.2)))
        assertEquals(1, list.length())
        assertEquals(4.2, FleetJson.decode(list.getJSONObject(0)).distanceKm, 1e-9)

        // On-demand request packet round-trips and is distinguished from snapshots.
        assertFalse(FleetJson.isRequest(json))
        val reqJson = FleetJson.encodeRequest("brother-phone", 9999L)
        assertTrue(FleetJson.isRequest(reqJson))
        val encReq = FleetCrypto.encrypt(reqJson.toString(), code)
        val decReq = JSONObject(FleetCrypto.decrypt(encReq, encReq.size, code)!!)
        assertTrue(FleetJson.isRequest(decReq))
        assertEquals("brother-phone", decReq.getString("deviceId"))
    }

    @Test fun mqttCodecAndTopicHashingWorkWithoutLeakingFleetCode() {
        val code = "GV482K"
        val prefix = FleetCrypto.topicPrefix(code)
        assertTrue(prefix.startsWith("gvcf/v1/"))
        assertFalse(prefix.contains(code))
        assertEquals(prefix, FleetCrypto.topicPrefix("gv-482k"))

        // Variable-length encoding round-trip (small + multi-byte).
        for (len in listOf(0, 42, 127, 128, 512, 16384)) {
            val encoded = MqttCodec.encodeRemainingLength(len)
            assertEquals(len, MqttCodec.readRemainingLength(java.io.ByteArrayInputStream(encoded)))
        }

        // CONNECT / SUBSCRIBE / PUBLISH framing checks.
        val connect = MqttCodec.buildConnect("gv-test", keepAliveSec = 60)
        assertEquals(0x10, connect[0].toInt() and 0xFF)
        val sub = MqttCodec.buildSubscribe(1, "$prefix/#")
        assertEquals(0x82, sub[0].toInt() and 0xFF)

        val payload = "opaque-ciphertext".toByteArray(Charsets.UTF_8)
        val pub = MqttCodec.buildPublish("$prefix/live/dev1", payload, retain = true)
        assertEquals(0x31, pub[0].toInt() and 0xFF)
        val pubStream = java.io.ByteArrayInputStream(pub)
        val header = pubStream.read()
        val remLen = MqttCodec.readRemainingLength(pubStream)
        val body = MqttCodec.readFully(pubStream, remLen)
        val parsed = MqttCodec.readPublish(header, body)!!
        assertEquals("$prefix/live/dev1", parsed.first)
        assertArrayEquals(payload, parsed.second)

        assertEquals("broker.emqx.io" to 8883, MqttTlsFleetTransport.parseBroker("mqtts://broker.emqx.io:8883"))
        assertEquals("my.broker.local" to 8884, MqttTlsFleetTransport.parseBroker("my.broker.local:8884"))
    }

    @Test fun decodesLegacyTripJsonWithoutNewSafetyFields() {
        val legacyJson = JSONObject("""{"id":"old-1","driverId":"a","driverName":"Alex",
            "startTimeMs":100,"endTimeMs":200,"durationMs":100,"movingTimeMs":80,"idleTimeMs":20,
            "distanceKm":3.2,"avgSpeedKmh":30.0,"movingAvgSpeedKmh":35.0,"maxSpeedKmh":50.0,
            "stopsCount":1,"harshBrakeCount":2,"rapidAccelCount":1,"smoothnessScore":78,
            "sampleCount":10,"sharpCornerCount":1,"bumpCount":0}""")
        val decoded = TripJson.decode(legacyJson, 0)
        assertEquals("old-1", decoded.id)
        assertEquals(0, decoded.accelBeforeTurnCount)
        assertEquals(0, decoded.brakeAfterTurnCount)
        assertEquals(0, decoded.overSpeedCount)
        assertEquals(0L, decoded.overSpeedMs)
        assertEquals(0, decoded.frequentAccelBrakeCount)
        assertEquals(0, decoded.prolongedDrivingCount)
        assertEquals(0, decoded.peakHoursEventCount)
        assertFalse(decoded.carImuAvailable)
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
