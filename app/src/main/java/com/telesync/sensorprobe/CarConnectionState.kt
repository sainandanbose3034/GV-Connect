package com.telesync.sensorprobe

import android.content.Context
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

enum class CarConnectionState {
    CONNECTED, WAITING_FOR_APP, DISCONNECTED;

    companion object {
        internal fun resolve(projected: Boolean, activeSession: Boolean) = when {
            activeSession -> CONNECTED
            projected -> WAITING_FOR_APP
            else -> DISCONNECTED
        }
    }
}

internal fun shouldPromptDriver(connected: Boolean, tripActive: Boolean,
                                pickedForConnection: Boolean, enabled: Boolean = true): Boolean =
    enabled && connected && !tripActive && !pickedForConnection

object DriverPrompt {
    private var enabled = true
    private var pickedForConnection = false

    fun setEnabled(value: Boolean) {
        enabled = value
    }

    fun onDisconnected() {
        pickedForConnection = false
    }

    fun markPicked() {
        pickedForConnection = true
    }

    fun shouldPrompt(connected: Boolean, tripActive: Boolean): Boolean =
        shouldPromptDriver(connected, tripActive, pickedForConnection, enabled)
}

/** Only a live projection with our bound Car App session can supply vehicle telemetry. */
object VehicleConnection {
    private val current = MutableLiveData(CarConnectionState.DISCONNECTED)
    val state: LiveData<CarConnectionState> = current
    val connected get() = current.value == CarConnectionState.CONNECTED
    private var projected = false
    private var session: Any? = null
    private var connection: CarConnection? = null
    private var appContext: Context? = null

    fun initialize(context: Context) {
        if (connection != null) return
        appContext = context.applicationContext
        connection = CarConnection(context.applicationContext).also {
            it.type.observeForever { type ->
                val wasProjected = projected
                projected = type == CarConnection.CONNECTION_TYPE_PROJECTION
                if (wasProjected && !projected) {
                    DriverPrompt.onDisconnected()
                    TripEngine.onDisconnected()
                }
                publish()
            }
        }
    }

    fun sessionStarted(owner: Any) {
        session = owner
        publish()
    }

    fun sessionEnded(owner: Any): Boolean {
        if (session !== owner) return false
        session = null
        publish()
        return true
    }

    private fun publish() {
        val next = CarConnectionState.resolve(projected, session != null)
        val previous = current.value
        if (next == previous) return
        if (next == CarConnectionState.DISCONNECTED) {
            DriverPrompt.onDisconnected()
            TripEngine.onDisconnected()
        }
        current.value = next
        appContext?.let { GvTripWidgetProvider.refresh(it) }
    }
}
