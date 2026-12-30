package network.columba.app.data.groups

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The admin's control centre: what may be changed on a member's phone, how it is
 * sent, and the checks the member's phone makes before changing anything.
 *
 * Never settable from outside: identity, keys, contacts, messages, starting a
 * location share, Android permissions and Bluetooth pairing. Passphrases can be
 * set but are never reported back.
 */
object TeamControl {
    enum class Kind { TEXT, HOST, NUMBER, CHOICE, SWITCH, SECRET }

    data class Field(
        val key: String,
        val label: String,
        val kind: Kind,
        val choices: List<String> = emptyList(),
        val range: LongRange = 0L..0L,
        /** Filled in when an interface is added without it. */
        val default: String? = null,
        val required: Boolean = false,
    )

    data class InterfaceType(val type: String, val label: String, val fields: List<Field>)

    /** An interface as stored on the phone. [json] is its configuration. */
    data class Iface(val id: Long, val type: String, val name: String, val enabled: Boolean, val json: String)

    sealed class Op {
        data class Add(val type: String, val name: String, val enabled: Boolean, val values: Map<String, String>) : Op()

        /** A null name or enabled leaves it as it is, and so does a field left out of [values]. */
        data class Edit(val id: Long, val name: String?, val enabled: Boolean?, val values: Map<String, String>) : Op()

        data class Remove(val id: Long) : Op()
    }

    /** What to write to the phone. Added interfaces have id 0. */
    data class Plan(val added: List<Iface>, val changed: List<Iface>, val removed: List<Iface>) {
        val isEmpty: Boolean get() = added.isEmpty() && changed.isEmpty() && removed.isEmpty()
    }

    data class Control(val sequence: Long, val ops: List<Op>, val settings: Map<String, String>)

    /** What a member's phone says it is set to. */
    data class Report(
        val appliedSequence: Long,
        val time: Long,
        val interfaces: List<ReportedInterface>,
        val settings: Map<String, String>,
        val error: String?,
    )

    data class ReportedInterface(
        val id: Long,
        val type: String,
        val name: String,
        val enabled: Boolean,
        val values: Map<String, String>,
        val secretsSet: List<String>,
    )

    const val MAX_INTERFACES = 20
    private const val MAX_NAME = 40
    private const val MAX_TEXT = 128
    private const val MAX_BODY = 30_000

    private val HOST_PATTERN = Regex("[A-Za-z0-9.:%_-]{1,253}")
    private val PORT = 1L..65_535L

    private val MODE = Field("mode", "Mode", Kind.CHOICE, listOf("full", "gateway", "access_point", "roaming", "boundary"), default = "full")
    private val NETWORK = Field("network_restriction", "Use on", Kind.CHOICE, listOf("any", "wifi_only", "cellular_only"))
    private val NETWORK_NAME = Field("network_name", "Private network name", Kind.TEXT)
    private val PASSPHRASE = Field("passphrase", "Private network passphrase", Kind.SECRET)

    val INTERFACE_TYPES: List<InterfaceType> =
        listOf(
            InterfaceType(
                "TCPClient",
                "Server connection",
                listOf(
                    Field("target_host", "Server address", Kind.HOST, required = true),
                    Field("target_port", "Server port", Kind.NUMBER, range = PORT, default = "4242", required = true),
                    NETWORK_NAME,
                    PASSPHRASE,
                    MODE,
                    NETWORK.copy(default = "any"),
                ),
            ),
            InterfaceType(
                "RNode",
                "Radio (RNode)",
                listOf(
                    Field("connection_mode", "Connected by", Kind.CHOICE, listOf("ble", "classic", "tcp"), default = "ble"),
                    Field("target_device_name", "Bluetooth name of the radio", Kind.TEXT),
                    Field("tcp_host", "Radio's Wi-Fi address", Kind.HOST),
                    Field("tcp_port", "Radio's Wi-Fi port", Kind.NUMBER, range = PORT, default = "7633"),
                    Field("frequency", "Frequency (Hz)", Kind.NUMBER, range = 137_000_000L..3_000_000_000L, required = true),
                    Field(
                        "bandwidth",
                        "Bandwidth (Hz)",
                        Kind.CHOICE,
                        listOf("7800", "10400", "15600", "20800", "31250", "41700", "62500", "125000", "250000", "500000"),
                        default = "125000",
                    ),
                    Field("spreading_factor", "Spreading factor", Kind.NUMBER, range = 5L..12L, default = "8"),
                    Field("coding_rate", "Coding rate", Kind.NUMBER, range = 5L..8L, default = "5"),
                    Field("tx_power", "TX power (dBm)", Kind.NUMBER, range = 0L..22L, default = "7"),
                    NETWORK_NAME,
                    PASSPHRASE,
                    MODE.copy(default = "access_point"),
                ),
            ),
            InterfaceType(
                "AutoInterface",
                "Local Wi-Fi discovery",
                listOf(
                    Field("group_id", "Group name (empty for default)", Kind.TEXT),
                    Field("discovery_scope", "Reach", Kind.CHOICE, listOf("link", "admin", "site", "organisation", "global"), default = "link"),
                    MODE,
                    NETWORK.copy(default = "wifi_only"),
                ),
            ),
            InterfaceType(
                "AndroidBLE",
                "Bluetooth to nearby phones",
                listOf(
                    Field("device_name", "Name shown over Bluetooth", Kind.TEXT),
                    Field("max_connections", "Most connections", Kind.NUMBER, range = 1L..7L, default = "7"),
                    MODE.copy(default = "roaming"),
                ),
            ),
            InterfaceType(
                "TCPServer",
                "Accept connections (TCP server)",
                listOf(
                    Field("listen_ip", "Listen address", Kind.HOST, default = "0.0.0.0", required = true),
                    Field("listen_port", "Listen port", Kind.NUMBER, range = PORT, default = "4242", required = true),
                    NETWORK_NAME,
                    PASSPHRASE,
                    MODE,
                    NETWORK.copy(default = "any"),
                ),
            ),
            InterfaceType(
                "UDP",
                "UDP",
                listOf(
                    Field("listen_ip", "Listen address", Kind.HOST, default = "0.0.0.0", required = true),
                    Field("listen_port", "Listen port", Kind.NUMBER, range = PORT, default = "4242", required = true),
                    Field("forward_ip", "Send to address", Kind.HOST, default = "255.255.255.255", required = true),
                    Field("forward_port", "Send to port", Kind.NUMBER, range = PORT, default = "4242", required = true),
                    MODE,
                    NETWORK.copy(default = "any"),
                ),
            ),
        )

    /** App settings that are more than how it looks. */
    val SETTINGS: List<Field> =
        listOf(
            Field("delivery", "Send messages by", Kind.CHOICE, listOf("direct", "propagated")),
            Field("try_propagation", "Use the relay if direct sending fails", Kind.SWITCH),
            Field("relay_auto", "Pick a relay automatically", Kind.SWITCH),
            Field("relay", "Message relay address", Kind.TEXT),
            Field("auto_retrieve", "Check the relay for messages", Kind.SWITCH),
            Field("retrieve_seconds", "Check every (seconds)", Kind.NUMBER, range = 30L..86_400L),
            Field("auto_announce", "Announce this phone", Kind.SWITCH),
            Field("announce_hours", "Announce every (hours)", Kind.NUMBER, range = 1L..12L),
            Field("block_unknown", "Block messages from strangers", Kind.SWITCH),
            Field("size_limit_kb", "Largest incoming message (KB)", Kind.NUMBER, range = 512L..131_072L),
            Field("location_sharing", "Allow location sharing", Kind.SWITCH),
            Field("location_precision", "Blur location by (metres, 0 is exact)", Kind.NUMBER, range = 0L..100_000L),
            Field("notifications", "Notifications", Kind.SWITCH),
            Field("battery", "Battery use", Kind.CHOICE, listOf("MAXIMUM_BATTERY", "BALANCED", "PERFORMANCE")),
            Field("transport", "Pass on other people's traffic", Kind.SWITCH),
            Field("discover", "Find and use public interfaces", Kind.SWITCH),
            Field("discover_count", "How many public interfaces to use", Kind.NUMBER, range = 0L..10L),
            Field("rooms_hub", "Rooms hub address to add", Kind.TEXT),
            Field("rooms_room", "Room to put under that hub", Kind.TEXT),
        )

    fun type(type: String): InterfaceType? = INTERFACE_TYPES.firstOrNull { it.type == type }

    /** Null when [value] is acceptable, otherwise what is wrong. An empty value clears an optional field. */
    fun problem(field: Field, value: String): String? {
        val ok =
            when {
                value.isEmpty() -> !field.required && field.kind !in setOf(Kind.SWITCH, Kind.CHOICE, Kind.NUMBER)
                value.length > MAX_TEXT || value.any { it.isISOControl() } -> false
                field.kind == Kind.HOST -> HOST_PATTERN.matches(value)
                field.kind == Kind.NUMBER -> value.toLongOrNull()?.let { it in field.range } == true
                field.kind == Kind.CHOICE -> value in field.choices
                field.kind == Kind.SWITCH -> value == "true" || value == "false"
                field.key == "relay" || field.key == "rooms_hub" -> GroupWire.isHex(value, 32)
                else -> true
            }
        return if (ok) null else "${field.label}: not a usable value"
    }

    fun settingsProblem(settings: Map<String, String>): String? =
        settings.entries.firstNotNullOfOrNull { (key, value) ->
            val field = SETTINGS.firstOrNull { it.key == key }
            if (field == null) "Unknown setting $key" else problem(field, value)
        }

    /**
     * Works out what [ops] would do to [current]. Throws [IllegalArgumentException]
     * if any one of them is wrong, so that nothing is half applied.
     */
    fun plan(current: List<Iface>, ops: List<Op>): Plan {
        val kept = current.associateBy { it.id }.toMutableMap()
        val added = mutableListOf<Iface>()
        val changed = mutableSetOf<Long>()
        val removed = mutableListOf<Iface>()
        ops.forEach { op ->
            when (op) {
                is Op.Add -> {
                    val type = requireNotNull(type(op.type)) { "Unknown interface type ${op.type}" }
                    val defaults = type.fields.filter { it.default != null }.associate { it.key to it.default!! }
                    val values = defaults + op.values.filterValues { it.isNotEmpty() }
                    type.fields.filter { it.required }.forEach {
                        require(values[it.key] != null) { "${it.label} is needed" }
                    }
                    added += Iface(0, op.type, name(op.name), op.enabled, merge(type, JSONObject(), values))
                }
                is Op.Edit -> {
                    val old = requireNotNull(kept[op.id]) { "That interface is no longer there" }
                    val type = type(old.type)
                    require(type != null || op.values.isEmpty()) { "${old.name} cannot be edited from here" }
                    val json = if (type == null) old.json else merge(type, JSONObject(old.json), op.values)
                    kept[op.id] =
                        old.copy(
                            name = op.name?.let(::name) ?: old.name,
                            enabled = op.enabled ?: old.enabled,
                            json = json,
                        )
                    changed += op.id
                }
                is Op.Remove -> {
                    removed += requireNotNull(kept.remove(op.id)) { "That interface is no longer there" }
                    changed -= op.id
                }
            }
        }
        val after = kept.values + added
        require(after.size <= MAX_INTERFACES) { "Too many interfaces" }
        require(after.map { it.name.lowercase() }.toSet().size == after.size) { "Two interfaces would have the same name" }
        // A phone with nothing switched on could never be reached again.
        require(ops.isEmpty() || after.any { it.enabled }) { "At least one interface must stay switched on" }
        after.filter { it.type == "RNode" && (it.id == 0L || it.id in changed) }.forEach(::checkRadio)
        return Plan(added, changed.map { kept.getValue(it) }, removed)
    }

    private fun checkRadio(radio: Iface) {
        val json = JSONObject(radio.json)
        when (json.optString("connection_mode", "classic")) {
            "tcp" -> require(json.optString("tcp_host").isNotEmpty()) { "${radio.name}: the radio's Wi-Fi address is needed" }
            "ble", "classic" ->
                require(json.optString("target_device_name").isNotEmpty()) { "${radio.name}: the radio's Bluetooth name is needed" }
        }
    }

    private fun name(raw: String): String =
        GroupWire.cleanName(raw).take(MAX_NAME).also { require(it.isNotEmpty()) { "An interface needs a name" } }

    private fun merge(type: InterfaceType, json: JSONObject, values: Map<String, String>): String {
        val oldDevice = json.optString("target_device_name")
        values.forEach { (key, value) ->
            val field = requireNotNull(type.fields.firstOrNull { it.key == key }) { "Unknown field $key" }
            problem(field, value)?.let { throw IllegalArgumentException(it) }
            when {
                value.isEmpty() -> json.remove(key)
                field.kind == Kind.NUMBER || key == "bandwidth" -> json.put(key, value.toLong())
                else -> json.put(key, value)
            }
        }
        // The stored Bluetooth address belongs to the old radio.
        if (json.optString("target_device_name") != oldDevice) json.remove("target_device_address")
        return json.toString()
    }

    /** Only the listed fields, and never a passphrase. */
    fun describe(iface: Iface): ReportedInterface {
        val json = runCatching { JSONObject(iface.json) }.getOrDefault(JSONObject())
        val fields = type(iface.type)?.fields.orEmpty()
        val values =
            fields.filter { it.kind != Kind.SECRET && json.has(it.key) }.associate { it.key to json.get(it.key).toString() }
        val secrets = fields.filter { it.kind == Kind.SECRET && json.optString(it.key).isNotEmpty() }.map { it.key }
        return ReportedInterface(iface.id, iface.type, iface.name, iface.enabled, values, secrets)
    }

    fun encode(control: Control): String {
        val ops = JSONArray()
        control.ops.forEach { op ->
            ops.put(
                when (op) {
                    is Op.Add ->
                        JSONObject().put("op", "add").put("type", op.type).put("name", op.name)
                            .put("on", op.enabled).put("v", JSONObject(op.values))
                    is Op.Edit ->
                        JSONObject().put("op", "edit").put("id", op.id).put("v", JSONObject(op.values)).apply {
                            op.name?.let { put("name", it) }
                            op.enabled?.let { put("on", it) }
                        }
                    is Op.Remove -> JSONObject().put("op", "remove").put("id", op.id)
                },
            )
        }
        return JSONObject().put("k", "control").put("seq", control.sequence)
            .put("ifs", ops).put("set", JSONObject(control.settings)).toString()
    }

    fun parseControl(data: String): Control? =
        parse(data) { json ->
            val ops = json.getJSONArray("ifs")
            require(ops.length() <= 2 * MAX_INTERFACES)
            Control(
                sequence = json.getLong("seq"),
                ops =
                    (0 until ops.length()).map { index ->
                        val op = ops.getJSONObject(index)
                        when (op.getString("op")) {
                            "add" -> Op.Add(op.getString("type"), op.getString("name"), op.getBoolean("on"), strings(op.getJSONObject("v")))
                            "edit" ->
                                Op.Edit(
                                    op.getLong("id"),
                                    if (op.has("name")) op.getString("name") else null,
                                    if (op.has("on")) op.getBoolean("on") else null,
                                    strings(op.getJSONObject("v")),
                                )
                            "remove" -> Op.Remove(op.getLong("id"))
                            else -> throw IllegalArgumentException("Unknown operation")
                        }
                    },
                settings = strings(json.getJSONObject("set")),
            )
        }

    fun encode(report: Report): String {
        val interfaces = JSONArray()
        report.interfaces.forEach {
            interfaces.put(
                JSONObject().put("id", it.id).put("type", it.type).put("name", it.name).put("on", it.enabled)
                    .put("v", JSONObject(it.values)).put("secrets", JSONArray(it.secretsSet)),
            )
        }
        val json =
            JSONObject().put("k", "state").put("seq", report.appliedSequence).put("at", report.time)
                .put("ifs", interfaces).put("set", JSONObject(report.settings))
        report.error?.let { json.put("err", it) }
        return json.toString()
    }

    fun parseReport(data: String): Report? =
        parse(data) { json ->
            val interfaces = json.getJSONArray("ifs")
            require(interfaces.length() <= MAX_INTERFACES)
            Report(
                appliedSequence = json.getLong("seq"),
                time = json.getLong("at"),
                interfaces =
                    (0 until interfaces.length()).map { index ->
                        val item = interfaces.getJSONObject(index)
                        val secrets = item.getJSONArray("secrets")
                        ReportedInterface(
                            item.getLong("id"),
                            item.getString("type"),
                            GroupWire.cleanName(item.getString("name")).take(MAX_NAME),
                            item.getBoolean("on"),
                            strings(item.getJSONObject("v")),
                            (0 until secrets.length()).map { secrets.getString(it) },
                        )
                    },
                settings = strings(json.getJSONObject("set")),
                error = json.optString("err").ifEmpty { null }?.take(MAX_TEXT),
            )
        }

    private fun <T> parse(data: String, read: (JSONObject) -> T): T? {
        if (data.length > MAX_BODY) return null
        return try {
            read(JSONObject(data))
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun strings(json: JSONObject): Map<String, String> =
        json.keys().asSequence().associateWith { json.get(it).toString() }
}
