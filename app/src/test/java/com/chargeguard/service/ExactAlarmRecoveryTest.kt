package com.chargeguard.service

import android.content.ComponentName
import android.content.Intent
import com.chargeguard.app.ChargeGuardApp
import com.chargeguard.domain.model.DegradeReason
import com.chargeguard.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ChargeGuardApp::class)
class ExactAlarmRecoveryTest {
    private val app = RuntimeEnvironment.getApplication() as ChargeGuardApp
    private val guardComponent = ComponentName(app, GuardService::class.java)
    private val grantIntent = Intent(SystemChangeReceiver.ACTION_EXACT_ALARM_PERMISSION_STATE_CHANGED)

    @Test
    fun `returning to the foreground with permission missing starts degraded monitoring`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()
        try {
            val serviceIntent = shadowOf(app).nextStartedService
            assertNotNull(serviceIntent)
            assertEquals(guardComponent, serviceIntent.component)
            val service = Robolectric.buildService(GuardService::class.java, serviceIntent)
                .create().startCommand(0, 1)
            try {
                assertTrue(app.graph.runtime.isActive)
                assertTrue(DegradeReason.EXACT_ALARM_UNAVAILABLE in app.graph.runtime.state.value.degradeReasons)
            } finally {
                service.destroy()
            }
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun `grant broadcast starts the inactive service after checking permission`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        SystemChangeReceiver().onReceive(app, grantIntent)

        assertEquals(guardComponent, shadowOf(app).nextStartedService?.component)
    }

    @Test
    fun `grant broadcast does not start the service if permission is already unavailable`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        SystemChangeReceiver().onReceive(app, grantIntent)

        assertNull(shadowOf(app).nextStartedService)
    }

    @Test
    fun `grant broadcast clears a running guards degraded status without restarting it`() {
        app.graph.runtime.start(StartReason.SERVICE_START, canExact = false)
        try {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            SystemChangeReceiver().onReceive(app, grantIntent)

            assertFalse(DegradeReason.EXACT_ALARM_UNAVAILABLE in app.graph.runtime.state.value.degradeReasons)
            assertNull(shadowOf(app).nextStartedService)
        } finally {
            app.graph.runtime.stop()
        }
    }
}
