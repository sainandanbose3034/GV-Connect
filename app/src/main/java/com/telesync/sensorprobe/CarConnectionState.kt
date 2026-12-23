package com.telesync.sensorprobe

import android.content.Context
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

enum class CarConnectionState {
    CONNECTED, DISCONNECTED;

    companion object {
        internal fun resolve(projected: Boolean, activeSession: Boolean) =
            if (projected && activeSession) CONNECTED else DISCONNECTED
    }
}

/** Only a live projection with our bound Car App session can supply vehicle telemetry. */
object VehicleConnection {
    private val current = MutableLiveData(CarConnectionState.DISCONNECTED)
    val state: LiveData<CarConnectionState> = current
    val connected get() = current.value == CarConnectionState.CONNECTED
    var projected = false
        private set
    private var session: Any? = null
    private var connection: CarConnection? = null

    fun initialize(context: Context) {
        if (connection != null) return
        connection = CarConnection(context.applicationContext).also {
            it.type.observeForever { type ->
                projected = type == CarConnection.CONNECTION_TYPE_PROJECTION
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
        if (next == current.value) return
        if (next == CarConnectionState.DISCONNECTED) TripEngine.onDisconnected()
        current.value = next
    }
}
