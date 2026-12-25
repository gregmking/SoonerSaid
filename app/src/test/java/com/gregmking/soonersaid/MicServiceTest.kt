package com.gregmking.soonersaid

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class MicServiceTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    /** Android ends an app that asks for a foreground service and stops it before it has shown its notification. */
    @Test fun `a take given up at once still shows the notification Android insists on`() {
        var heard = false
        MicService.start(context, finish = {}) { heard = true }
        val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedService
        MicService.stop(context)
        assertTrue("stopped too soon", shadowOf(RuntimeEnvironment.getApplication()).nextStoppedService == null)
        val service = Robolectric.buildService(MicService::class.java, intent).create().get()
        service.onStartCommand(intent, 0, 1)
        assertNotNull(shadowOf(service).lastForegroundNotification)
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertFalse(heard)
    }

    @Test fun `once it runs, it is stopped`() {
        var heard = false
        MicService.start(context, finish = {}) { heard = it == null }
        val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedService
        Robolectric.buildService(MicService::class.java, intent).create().get().onStartCommand(intent, 0, 1)
        assertTrue(heard)
        MicService.stop(context)
        assertNotNull(shadowOf(RuntimeEnvironment.getApplication()).nextStoppedService)
    }
}
