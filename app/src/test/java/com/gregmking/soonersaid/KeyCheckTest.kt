package com.gregmking.soonersaid

import android.os.Looper
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class KeyCheckTest {
    @Test fun `a good key is still saved after its screen is gone, and a bad one isn't`() = MockWebServer().use { server ->
        server.start()
        val check = KeyCheck("Test", server.url("/").toString(), "key")
        val saved = mutableListOf<String>()
        server.enqueue(MockResponse.Builder().code(401).body("""{"detail":{"status":"invalid_api_key"}}""").build())
        check.finish("bad") { saved += it }
        server.takeRequest()
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        check.finish("good") { saved += it }
        val end = System.nanoTime() + 5_000_000_000
        while (saved.isEmpty() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals(listOf("good"), saved)
    }
}
