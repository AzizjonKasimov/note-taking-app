package com.azizjon.notes.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/**
 * The reminders arrive quietly: on a channel whose level has no sound, vibration, or pop-up, also
 * on a phone that still has the louder channel of 2.14 and before.
 */
@RunWith(AndroidJUnit4::class)
class ReminderNotificationsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val today = LocalDate.of(2026, 1, 5)
    private val list = """
        # Upcoming

        ## Events

        ### 2026-01-06 18:00 · Made-up meetup
        - [ ] 2026-01-06 Pack the bag

        ## Follow-ups

        - [ ] 2026-01-05 Buy milk

        ## Questions
    """.trimIndent()

    @Before
    fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        ReminderNotifications.cancelAll(context)
    }

    @Test
    fun bothRemindersAreQuietAfterAnUpdateFromTheLouderChannel() {
        manager.createNotificationChannel(NotificationChannel("reminders", "Reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val up = ReminderPlan.parseUpcoming(list)

        assertTrue(ReminderNotifications.morning(context, up, today, emptyList()))
        assertTrue(ReminderNotifications.evening(context, up, today))

        assertNull(manager.getNotificationChannel("reminders"))
        for (id in listOf(ReminderNotifications.MORNING_ID, ReminderNotifications.EVENING_ID)) {
            val shown = waitFor(id)
            assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(shown.notification.channelId).importance)
        }
    }

    /** Android shows a posted notification a moment later. */
    private fun waitFor(id: Int) = (1..50).firstNotNullOf {
        manager.activeNotifications.firstOrNull { shown -> shown.id == id } ?: null.also { Thread.sleep(100) }
    }
}
