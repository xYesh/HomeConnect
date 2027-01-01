package com.healthconnect.export.repository

import android.content.Context
import android.util.Log
import com.healthconnect.export.data.ServerCommand
import com.healthconnect.export.data.ServerCommandsResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/**
 * Polls the user's server for export commands and remembers the ids already
 * executed, so a command the server keeps listing (e.g. its response to our
 * upload was lost) is not run twice.
 */
class ServerCommandRepository(
    private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetch(
        url: String,
        token: String,
    ): List<ServerCommand> =
        withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/json")
            if (token.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer $token")
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            try {
                if (connection.responseCode !in 200..299) {
                    Log.w(TAG, "commands fetch HTTP ${connection.responseCode}")
                    return@withContext emptyList()
                }
                val body = connection.inputStream.bufferedReader().use { readBounded(it) }
                json.decodeFromString<ServerCommandsResponse>(body).commands.take(MAX_COMMANDS)
            } finally {
                connection.disconnect()
            }
        }

    fun isHandled(id: String): Boolean = prefs().getStringSet(KEY_HANDLED, emptySet()).orEmpty().contains(id)

    fun markHandled(id: String) {
        val ids = LinkedHashSet(prefs().getStringSet(KEY_HANDLED, emptySet()).orEmpty())
        ids.add(id)
        while (ids.size > MAX_HANDLED_IDS) ids.remove(ids.first())
        prefs().edit().putStringSet(KEY_HANDLED, ids).apply()
    }

    private fun prefs() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readBounded(reader: java.io.Reader): String {
        val buffer = CharArray(4096)
        val out = StringBuilder()
        var total = 0
        while (total < MAX_RESPONSE_BYTES) {
            val read = reader.read(buffer)
            if (read == -1) break
            val room = MAX_RESPONSE_BYTES - total
            out.append(buffer, 0, minOf(read, room))
            total += minOf(read, room)
        }
        return out.toString()
    }

    companion object {
        private const val TAG = "ServerCmdRepo"
        const val PREFS_NAME = "healthconnect_export_prefs"
        const val KEY_HANDLED = "server_commands_handled"
        private const val MAX_COMMANDS = 20
        private const val MAX_HANDLED_IDS = 100
        private const val MAX_RESPONSE_BYTES = 65_536
    }
}
