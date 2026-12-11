package com.azizjon.notes.people

import android.app.NotificationManager
import android.content.Context
import androidx.work.WorkManager
import java.io.File

/**
 * Every file People keeps on the phone. Android's own backup must leave each one out, as Network App
 * did by turning that backup off (Notes keeps it on for its settings and folder markers), and
 * `PeopleStorageTest` checks that both backup rule files name every one. People's copy in the notes
 * repo is its backup instead (`people/`, [com.azizjon.notes.people.life.PeopleFiles]).
 *
 * Each name starts with `people`, so none can clash with Notes' own: Notes deletes the preferences
 * `github_backup` and `github_backup_secrets` at every start (its own backup until 2.2), and those were
 * Network App's names for its backup settings.
 */
object PeopleStorage {
    /**
     * The database People kept its records in until Notes 2.7. From 2.8 the records live only in
     * their files in the notes repo; this one is read once and removed, and its name stays in the
     * backup rules for a phone that has not started 2.8 yet.
     */
    const val DATABASE = "people.db"
    const val SAVE_PREFS = "people_save"
    const val CAPTURE_DRAFT_PREFS = "people_capture_draft"
    const val ASSISTANT_PREFS = "people_assistant"

    /** The database's files: Room kept a write-ahead log beside it. */
    val databaseFiles = listOf(DATABASE, "$DATABASE-wal", "$DATABASE-shm", "$DATABASE-journal")

    /** The shared preference files, by the names the backup rules give them (with `.xml`). */
    val preferenceFiles = listOf(
        SAVE_PREFS,
        CAPTURE_DRAFT_PREFS,
        ASSISTANT_PREFS,
    ).map { "$it.xml" }

    /**
     * Takes away what People's check-in kept until 2.14, when it went: which of its sources were on
     * and when its evening reminder came (preferences), the names of contacts and chat senders it had
     * seen with the user's answers (a file in no-backup storage), the evening reminder itself, and
     * that reminder's notification channel. Safe to run at every start.
     */
    fun removeCheckin(context: Context) {
        context.deleteSharedPreferences(OLD_CHECKIN_PREFS)
        File(context.noBackupFilesDir, OLD_CHECKINS_FILE).delete()
        WorkManager.getInstance(context).cancelUniqueWork(OLD_EVENING_WORK)
        context.getSystemService(NotificationManager::class.java)?.deleteNotificationChannel(OLD_EVENING_CHANNEL)
    }

    private const val OLD_CHECKIN_PREFS = "people_checkin_settings"
    private const val OLD_CHECKINS_FILE = "people-checkins.json"
    private const val OLD_EVENING_WORK = "evening_checkin"
    private const val OLD_EVENING_CHANNEL = "checkin"
}
