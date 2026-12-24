package com.gregmking.soonersaid

import java.util.Locale
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    @Test fun `languages come as the service knows them`() {
        assertEquals("en", Languages.code("en-US"))
        assertEquals("de", Languages.code("DE"))
        assertEquals("zh", Languages.code("zh-Hans-CN"))
        assertEquals("", Languages.code(""))
        assertEquals("", Languages.code("english"))
        assertEquals("Any language", Languages.name(""))
        val choices = Languages.choices(listOf(Locale.forLanguageTag("nl-BE"), Locale.US))
        assertEquals(listOf("", "nl", "en"), choices.take(3))
        assertEquals(choices.distinct(), choices)
        assertTrue("${choices.size}", choices.size > 80 && choices.containsAll(listOf("es", "ja", "hi", "ar", "fr")))
    }

    @Test fun `keys are only called wrong when the service says so`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val check = KeyCheck("Test", server.url("/").toString(), "key")
            suspend fun after(code: Int, body: String = "{}"): Boolean? {
                server.enqueue(MockResponse.Builder().code(code).body(body).build())
                return check.works("abc")
            }
            assertEquals(true, after(200))
            assertEquals(false, after(401, """{"detail":{"status":"invalid_api_key"}}"""))
            assertEquals(true, after(401, """{"detail":{"status":"missing_permissions"}}"""))
            assertEquals(null, after(503))
            assertEquals(false, check.works("ключ"))
        }
    }
}
