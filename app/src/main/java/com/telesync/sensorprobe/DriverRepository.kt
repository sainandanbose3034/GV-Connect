package com.telesync.sensorprobe

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal object Disk {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    val main = Handler(Looper.getMainLooper())
    fun execute(action: () -> Unit) {
        worker.launch { action() }
    }
    fun read(file: AtomicFile): JSONArray = try {
        JSONArray(file.readFully().toString(Charsets.UTF_8))
    } catch (e: java.io.FileNotFoundException) {
        if (file.baseFile.exists()) throw e
        JSONArray()
    }

    fun write(file: AtomicFile, data: JSONArray) {
        val stream = file.startWrite()
        try {
            stream.write(data.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}

data class Driver(val id: String, val name: String, val avatarColor: String,
                  val createdAt: Long, val isActive: Boolean) {
    val initials get() = name.split(Regex("\\s+")).take(2).joinToString("") { it.take(1).uppercase() }
}

object DriverRepository {
    val colors = listOf("Sage", "Forest", "Moss", "Slate")
    var profiles: List<Driver> = emptyList()
        private set
    val active get() = profiles.firstOrNull { it.isActive }
    val listeners = mutableSetOf<() -> Unit>()
    var error = false
        private set
    private lateinit var file: AtomicFile
    private var diskProfiles = emptyList<Driver>()
    private var loaded = false

    fun initialize(context: Context) {
        if (::file.isInitialized) return
        file = AtomicFile(File(context.filesDir, "drivers.json"))
        commit(initial = true) {
            val data = Disk.read(file)
            if (data.length() == 0) {
                listOf(Driver("default", "Default Driver", colors.first(), System.currentTimeMillis(), true))
            } else List(data.length()) {
                val item = data.getJSONObject(it)
                Driver(item.getString("id"), item.getString("name"), item.getString("avatarColor"),
                    item.getLong("createdAt"), item.getBoolean("isActive"))
            }
        }
    }

    fun add(name: String, color: String) = commit { current ->
        current + Driver(UUID.randomUUID().toString(), name, color, System.currentTimeMillis(), current.isEmpty())
    }
    fun rename(id: String, name: String) = commit { current ->
        current.map { if (it.id == id) it.copy(name = name) else it }
    }
    fun select(id: String) = commit { current ->
        if (current.none { it.id == id }) current else current.map { it.copy(isActive = it.id == id) }
    }
    fun delete(id: String) = commit { current ->
        if (current.size < 2) current else current.filterNot { it.id == id }.let { remaining ->
            if (remaining.any { it.isActive }) remaining
            else listOf(remaining.first().copy(isActive = true)) + remaining.drop(1)
        }
    }

    private fun commit(initial: Boolean = false, change: (List<Driver>) -> List<Driver>) {
        Disk.execute {
            val result = runCatching {
                check(initial || loaded)
                val next = change(diskProfiles)
                val json = JSONArray()
                next.forEach { json.put(JSONObject().put("id", it.id).put("name", it.name)
                    .put("avatarColor", it.avatarColor).put("initials", it.initials)
                    .put("createdAt", it.createdAt).put("isActive", it.isActive)) }
                Disk.write(file, json)
                diskProfiles = next
                loaded = true
                next
            }
            Disk.main.post {
                error = result.isFailure
                result.getOrNull()?.let { profiles = it }
                listeners.toList().forEach { it() }
            }
        }
    }
}
