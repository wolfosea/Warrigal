package network.columba.app.rooms

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** A hub the user has added, with the rooms they are in and those rooms' passwords. */
data class Hub(
    val address: String,
    val name: String,
    val rooms: Map<String, String> = emptyMap(),
)

/**
 * Saved hubs. Room passwords are in here, so this file is app-private and is
 * left out of Android backups (see backup_rules.xml).
 */
class RoomsStore(context: Context) {
    private val prefs = context.getSharedPreferences("rooms", Context.MODE_PRIVATE)

    var nickname: String
        get() = prefs.getString("nickname", "").orEmpty()
        set(value) = prefs.edit().putString("nickname", value).apply()

    fun heard(): List<HeardHub> =
        runCatching {
            val array = JSONArray(prefs.getString("heard", "[]"))
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                HeardHub(item.getString("address"), item.getString("name"), item.getLong("at"))
            }
        }.getOrDefault(emptyList())

    fun saveHeard(hubs: List<HeardHub>) {
        val array = JSONArray()
        hubs.forEach { array.put(JSONObject().put("address", it.address).put("name", it.name).put("at", it.lastHeard)) }
        prefs.edit().putString("heard", array.toString()).apply()
    }

    fun hubs(): List<Hub> =
        runCatching {
            val array = JSONArray(prefs.getString("hubs", "[]"))
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                val rooms = item.optJSONObject("rooms") ?: JSONObject()
                Hub(
                    item.getString("address"),
                    item.getString("name"),
                    rooms.keys().asSequence().associateWith { rooms.getString(it) },
                )
            }
        }.getOrDefault(emptyList())

    /** Add [hub], or change its name. The rooms already saved for it are kept. */
    fun put(address: String, name: String) {
        val all = hubs()
        val old = all.firstOrNull { it.address == address }
        val hub = Hub(address, name.ifBlank { old?.name ?: "Hub ${address.take(8)}" }, old?.rooms.orEmpty())
        save(if (old == null) all + hub else all.map { if (it.address == address) hub else it })
    }

    fun remove(address: String) = save(hubs().filter { it.address != address })

    fun putRoom(address: String, room: String, key: String) = change(address) { it + (room to key) }

    fun removeRoom(address: String, room: String) = change(address) { it - room }

    private fun change(address: String, rooms: (Map<String, String>) -> Map<String, String>) =
        save(hubs().map { if (it.address == address) it.copy(rooms = rooms(it.rooms)) else it })

    private fun save(hubs: List<Hub>) {
        val array = JSONArray()
        hubs.forEach { hub ->
            array.put(
                JSONObject()
                    .put("address", hub.address)
                    .put("name", hub.name)
                    .put("rooms", JSONObject(hub.rooms)),
            )
        }
        prefs.edit().putString("hubs", array.toString()).apply()
    }

    companion object {
        /** A hub address as typed or pasted, or null when it is not one. */
        fun address(typed: String): String? =
            typed
                .filterNot { it.isWhitespace() || it == '<' || it == '>' || it == ':' }
                .lowercase()
                .takeIf { it.length == 32 && it.all { c -> c in "0123456789abcdef" } }
    }
}
