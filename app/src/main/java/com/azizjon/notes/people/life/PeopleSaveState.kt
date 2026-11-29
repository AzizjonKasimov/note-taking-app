package com.azizjon.notes.people.life

import android.content.Context
import com.azizjon.notes.people.PeopleStorage
import org.json.JSONObject

/**
 * What People keeps on the phone besides its files (Notes 2.8): which ids it has given out, what
 * GitHub last said about the repo, when it last saved, whether a test build writes the folder, and
 * the move from Network App. In People's own preferences, which Android's backup leaves out.
 */
class PeopleSaveState(context: Context) : PeopleLocal {
    private val prefs = context.getSharedPreferences(PeopleStorage.SAVE_PREFS, Context.MODE_PRIVATE)

    /** A test build writes the people folder only once switched on, so it never overwrites the real one. */
    var testBuildOwnsFolder: Boolean
        get() = prefs.getBoolean(KEY_TEST_BUILD_OWNS, false)
        set(value) = prefs.edit().putBoolean(KEY_TEST_BUILD_OWNS, value).apply()

    /** How many people came over from Network App on the phone; null until they did. */
    val movedFromNetworkApp: Int?
        get() = if (prefs.contains(KEY_MOVED)) prefs.getInt(KEY_MOVED, 0) else null

    fun markMovedFromNetworkApp(people: Int) {
        prefs.edit().putInt(KEY_MOVED, people).commit()
    }

    override var idMarks: Map<String, Long>
        get() = runCatching {
            val json = JSONObject(prefs.getString(KEY_ID_MARKS, null) ?: return emptyMap())
            json.keys().asSequence().associateWith { json.getLong(it) }
        }.getOrDefault(emptyMap())
        set(value) {
            prefs.edit().putString(KEY_ID_MARKS, JSONObject(value as Map<*, *>).toString()).commit()
        }

    override var privateAnswer: PrivateAnswer?
        get() = if (prefs.contains(KEY_PRIVATE)) PrivateAnswer(prefs.getBoolean(KEY_PRIVATE, true), prefs.getLong(KEY_PRIVATE_AT, 0L)) else null
        set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_PRIVATE).remove(KEY_PRIVATE_AT) else putBoolean(KEY_PRIVATE, value.isPrivate).putLong(KEY_PRIVATE_AT, value.at)
            }.apply()
        }

    override var lastSavedAt: Long
        get() = prefs.getLong(KEY_LAST_SAVED_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SAVED_AT, value).apply()

    override var movedOffDatabase: Boolean
        get() = prefs.getBoolean(KEY_OFF_DATABASE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OFF_DATABASE, value).commit()
        }

    private companion object {
        const val KEY_LAST_SAVED_AT = "last_saved_at"
        const val KEY_TEST_BUILD_OWNS = "test_build_owns_folder"
        const val KEY_MOVED = "moved_from_network_app"
        const val KEY_ID_MARKS = "id_marks"
        const val KEY_PRIVATE = "repo_private"
        const val KEY_PRIVATE_AT = "repo_private_at"
        const val KEY_OFF_DATABASE = "moved_off_database"
    }
}
