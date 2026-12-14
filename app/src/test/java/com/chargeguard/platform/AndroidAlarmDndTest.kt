package com.chargeguard.platform

import android.app.Application
import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidAlarmDndTest {
    private val context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(NotificationManager::class.java)!!

    @Test
    fun `total silence blocks alarms and alarms only mode allows them`() {
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
        assertEquals(AlarmDndStatus.BLOCKED, readAlarmDndStatus(context))

        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
        assertEquals(AlarmDndStatus.ALLOWED, readAlarmDndStatus(context))

        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        assertEquals(AlarmDndStatus.ALLOWED, readAlarmDndStatus(context))
    }

    @Test
    fun `priority mode follows the effective alarm allowance`() {
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        shadowOf(manager).setConsolidatedNotificationPolicy(NotificationManager.Policy(0, 0, 0))
        assertEquals(AlarmDndStatus.BLOCKED, readAlarmDndStatus(context))

        shadowOf(manager).setConsolidatedNotificationPolicy(
            NotificationManager.Policy(NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS, 0, 0)
        )
        assertEquals(AlarmDndStatus.ALLOWED, readAlarmDndStatus(context))
    }
}
