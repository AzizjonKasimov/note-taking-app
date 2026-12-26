package com.azizjon.notes.reminders

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.azizjon.notes.MainActivity
import com.azizjon.notes.R
import java.time.LocalDate

/**
 * The morning and evening reminders: one notification each, listing what the bot's message would
 * have (the same text, from [ReminderPlan]), which opens the Today screen when tapped. They arrive
 * quietly (2.15): they wait in the notification list, with no sound, vibration, or pop-up. The way the
 * channel and permission are handled comes from OneShot Reminder.
 */
object ReminderNotifications {
    private const val CHANNEL_ID = "reminders_quiet"

    /** Until 2.14, with a sound and a pop-up. Android keeps a channel's level, so the quiet one is new. */
    private const val OLD_CHANNEL_ID = "reminders"
    private const val TAG = "reminders"
    const val MORNING_ID = 1
    const val EVENING_ID = 2
    const val ACTION_OPEN_TODAY = "com.azizjon.notes.action.OPEN_TODAY"
    private val NUMBER = Regex("""^\d+\. """)

    fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL_ID, "Reminders", NotificationManager.IMPORTANCE_LOW).apply {
            description = "What is due each morning at 8:00, and what to prepare the evening before an event."
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel(OLD_CHANNEL_ID)
        manager.createNotificationChannel(channel)
    }

    /** Whether Butler may show notifications (Android 13 and later ask the user once). */
    fun canPost(context: Context): Boolean {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /**
     * Who to keep in touch with today (2.14), from People: a line for each of the first few, and how
     * many are due in all.
     */
    class KeepInTouchDue(val lines: List<String>, val count: Int)

    /**
     * What is due [today], and who to keep in touch with; nothing when no event, task, late task,
     * question, or person is. Tasks that can wait are only counted, and alone they post nothing.
     * The list's part is the bot's message ([ReminderPlan], which must stay in step with the bot);
     * the people come after it.
     */
    fun morning(
        context: Context,
        up: Upcoming,
        today: LocalDate,
        warnings: List<String>,
        keepInTouch: KeepInTouchDue? = null,
    ): Boolean {
        val d = ReminderPlan.digest(up, today)
        val listDue = d.eventsToday.isNotEmpty() || d.first.isNotEmpty() || d.today.isNotEmpty() || d.overdue.isNotEmpty() || d.questions.isNotEmpty()
        val people = keepInTouch?.takeIf { it.count > 0 }
        if (!listDue && people == null) {
            cancel(context, MORNING_ID)
            return false
        }
        val body = buildList {
            if (listDue) addAll(ReminderPlan.morningMessage(up, today, warnings, hint = null).lines().drop(1).dropWhile { it.isEmpty() })
            if (people != null) {
                if (isNotEmpty()) add("")
                add("Keep in touch")
                people.lines.forEach { add("• $it") }
                (people.count - people.lines.size).takeIf { it > 0 }?.let { add("+$it more on the People tab") }
            }
        }
        val late = d.overdue.size + d.hidden
        val summary = listOfNotNull(
            d.first.size.takeIf { it > 0 }?.let { "$it to do first" },
            d.eventsToday.size.takeIf { it > 0 }?.let { if (it == 1) "1 event" else "$it events" },
            d.today.size.takeIf { it > 0 }?.let { if (d.first.isEmpty()) "$it to do" else "$it more to do" },
            late.takeIf { it > 0 }?.let { "$it still open" },
            d.questions.size.takeIf { it > 0 }?.let { if (it == 1) "1 question" else "$it questions" },
            people?.count?.let { "$it to keep in touch with" },
        ).joinToString(" · ")
        return post(context, MORNING_ID, "Today, ${ReminderPlan.fmtDay(today)}", summary, bullets(body))
    }

    /** What to prepare for tomorrow's events; nothing when none is on tomorrow. */
    fun evening(context: Context, up: Upcoming, today: LocalDate): Boolean {
        val text = ReminderPlan.eveningMessage(up, today, hint = null)
        if (text == null) {
            cancel(context, EVENING_ID)
            return false
        }
        val lines = text.lines()
        val body = lines.drop(1)
        val summary = body.firstOrNull { it.startsWith("Where: ") } ?: "What to prepare"
        return post(context, EVENING_ID, lines.first(), summary, bullets(body))
    }

    /** The bot numbered items for replies; here they are bullets. */
    private fun bullets(lines: List<String>): String = lines.joinToString("\n") { it.replace(NUMBER, "• ") }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, title: String, summary: String, body: String): Boolean {
        createChannel(context)
        if (!canPost(context)) return false
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openToday(context))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setSilent(true)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(TAG, id, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun isShowing(context: Context, id: Int): Boolean =
        context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.tag == TAG && it.id == id }

    fun cancel(context: Context, id: Int) = NotificationManagerCompat.from(context).cancel(TAG, id)

    fun cancelAll(context: Context) {
        cancel(context, MORNING_ID)
        cancel(context, EVENING_ID)
    }

    private fun openToday(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_TODAY
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
