package network.columba.app.profile

import android.content.Context
import network.columba.app.data.groups.TeamConfig

/**
 * The radio settings this member's admin sent, kept so that a radio connected
 * later gets them too. May hold a network passphrase, so it is left out of backups.
 */
class TeamRadioStore(context: Context) {
    private val prefs = context.getSharedPreferences("team_radio", Context.MODE_PRIVATE)

    var radio: TeamConfig.Radio?
        get() = prefs.getString("radio", null)?.let { TeamConfig.parse(it)?.radio }
        set(value) {
            val editor = prefs.edit()
            if (value == null) {
                editor.remove("radio")
            } else {
                editor.putString("radio", TeamConfig(sequence = 1, radio = value).encode())
            }
            editor.apply()
        }

    /** Radios that already have the settings. The admin may change one afterwards, so it is not redone. */
    var matched: Set<Long>
        get() = prefs.getStringSet("matched", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
        set(value) = prefs.edit().putStringSet("matched", value.map { it.toString() }.toSet()).apply()

    fun clear() = prefs.edit().clear().apply()
}
