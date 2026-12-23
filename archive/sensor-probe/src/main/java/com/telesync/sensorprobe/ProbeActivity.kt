package com.telesync.sensorprobe

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button

class ProbeActivity : Activity() {
    private lateinit var permissionButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        permissionButton = Button(this).apply {
            setOnClickListener { requestPermissions(arrayOf(CAR_SPEED), 1) }
        }
        setContentView(permissionButton)
    }

    override fun onResume() {
        super.onResume()
        val granted = checkSelfPermission(CAR_SPEED) == PackageManager.PERMISSION_GRANTED
        permissionButton.text = if (granted) "Car speed granted. Open SensorProbe in Android Auto." else "Grant car speed permission"
        permissionButton.isEnabled = !granted
    }

    companion object {
        private const val CAR_SPEED = "com.google.android.gms.permission.CAR_SPEED"
    }
}
