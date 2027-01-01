package com.healthconnect.export.data

import com.healthconnect.export.repository.WebhookPayload
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerCommandTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun record(date: String = "2026-12-13") =
        DailyHealthRecord(
            date = date,
            metadata = ExportMetadata(appVersion = "1.20", exportTimestamp = "2026-12-13T00:00:00", timezone = "UTC"),
        )

    @Test
    fun `server commands decode from the response shape`() {
        val response =
            json.decodeFromString<ServerCommandsResponse>(
                """{"commands":[{"id":"c_abc","start":"2026-12-13","end":"2026-12-15","include_sms":true,"otp_mode":"MASK","reason":"gap"}]}""",
            )
        val cmd = response.commands.single()
        assertEquals("c_abc", cmd.id)
        assertEquals("2026-12-13", cmd.start)
        assertEquals("2026-12-15", cmd.end)
        assertEquals(true, cmd.includeSms)
        assertEquals("MASK", cmd.otpMode)
        assertEquals("gap", cmd.reason)
    }

    @Test
    fun `server command optional fields default to null`() {
        val response = json.decodeFromString<ServerCommandsResponse>("""{"commands":[{"id":"c_1","start":"2026-12-13","end":"2026-12-13"}]}""")
        val cmd = response.commands.single()
        assertNull(cmd.includeSms)
        assertNull(cmd.otpMode)
        assertTrue(json.decodeFromString<ServerCommandsResponse>("{}").commands.isEmpty())
    }

    @Test
    fun `webhook payload carries command_id only when set`() {
        val withCommand = Json.encodeToString(WebhookPayload(messages = listOf(record()), commandId = "c_abc"))
        assertTrue(withCommand, withCommand.contains("\"command_id\":\"c_abc\""))
        assertTrue(withCommand, withCommand.contains("\"messages\""))
        val plain = Json.encodeToString(WebhookPayload(messages = listOf(record())))
        assertFalse(plain, plain.contains("command_id"))
    }
}
