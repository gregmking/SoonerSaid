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
        assertEquals(listOf("en", "es"), Languages.ofPhone(listOf(Locale.US, Locale.UK, Locale.forLanguageTag("es-MX"))))
        assertEquals("English and Spanish", Languages.names(listOf("en", "es")))
        assertEquals("Any language", Languages.names(emptyList()))
        val choices = Languages.choices(listOf(Locale.forLanguageTag("nl-BE"), Locale.US))
        assertEquals(listOf("", "nl", "en"), choices.take(3))
        assertEquals(choices.distinct(), choices)
        assertTrue("${choices.size}", choices.size > 80 && choices.containsAll(listOf("es", "ja", "hi", "ar", "fr")))
    }

    @Test fun `keys are only called wrong when the service says so`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val check = KeyCheck("Test", server.url("/").toString(), "key")
            suspend fun after(code: Int, body: String = "{}"): KeyCheck.Answer? {
                server.enqueue(MockResponse.Builder().code(code).body(body).build())
                return check.ask("abc")
            }
            assertEquals(KeyCheck.Answer.Works, after(200))
            assertEquals(KeyCheck.Answer.Refused, after(401, """{"detail":{"status":"invalid_api_key"}}"""))
            assertEquals(KeyCheck.Answer.Works, after(401, """{"detail":{"status":"missing_permissions"}}"""))
            assertEquals(null, after(503))
            assertEquals(KeyCheck.Answer.Refused, check.ask("ключ"))
        }
    }

    @Test fun `a key that may not transcribe is told apart`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val check = KeyCheck("Test", server.url("/user").toString(), "key", speechUrl = server.url("/speech").toString())
            suspend fun after(code: Int, body: String): KeyCheck.Answer? {
                server.enqueue(MockResponse.Builder().body("{}").build())
                server.enqueue(MockResponse.Builder().code(code).body(body).build())
                return check.ask("abc")
            }
            assertEquals(KeyCheck.Answer.NoSpeech, after(401, """{"detail":{"status":"missing_permissions"}}"""))
            // It complains about the missing recording, so the key is fine.
            assertEquals(KeyCheck.Answer.Works, after(422, "{}"))
            assertEquals(KeyCheck.Answer.Works, after(503, "{}"))
        }
    }

    @Test fun `words that the service doesn't take are left out, and said to be`() {
        val terms = Terms.of("Siobhan\n\n Kubernetes \nSiobhan\none two three four five six\n${"x".repeat(51)}")
        assertEquals(listOf("Siobhan", "Kubernetes"), terms.used)
        assertEquals(2, terms.leftOut.size)
        assertEquals(100, Terms.of((1..120).joinToString("\n")).used.size)
        assertEquals(20, Terms.of((10..40).joinToString("\n") { "$it".padEnd(50, 'a') }).used.size)
    }
}
