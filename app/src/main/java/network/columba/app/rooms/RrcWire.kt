// SPDX-License-Identifier: MPL-2.0
// Envelope and constants ported from Eridanus (torlando-tech), MPL-2.0.
package network.columba.app.rooms

import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/** The RRC (Reticulum Relay Chat) message format: a CBOR map with small integer keys. */
object RrcWire {
    const val VERSION = 1

    const val K_V = 0
    const val K_T = 1
    const val K_ID = 2
    const val K_TS = 3
    const val K_SRC = 4
    const val K_ROOM = 5
    const val K_BODY = 6
    const val K_NICK = 7

    const val T_HELLO = 1
    const val T_WELCOME = 2
    const val T_JOIN = 10
    const val T_JOINED = 11
    const val T_PART = 12
    const val T_PARTED = 13
    const val T_MSG = 20
    const val T_NOTICE = 21
    const val T_ACTION = 22
    const val T_PING = 30
    const val T_PONG = 31
    const val T_ERROR = 40

    private val random = SecureRandom()

    class Envelope(
        val type: Int,
        val id: ByteArray,
        val source: ByteArray,
        val room: String?,
        val body: Any?,
        val nick: String?,
    )

    fun newId(): ByteArray = ByteArray(8).also { random.nextBytes(it) }

    fun encode(
        type: Int,
        source: ByteArray,
        room: String? = null,
        body: Any? = null,
        nick: String? = null,
        id: ByteArray = newId(),
        time: Long = System.currentTimeMillis(),
    ): ByteArray {
        val map = LinkedHashMap<Any, Any?>()
        map[K_V] = VERSION
        map[K_T] = type
        map[K_ID] = id
        map[K_TS] = time
        map[K_SRC] = source
        if (room != null) map[K_ROOM] = room
        if (body != null) map[K_BODY] = body
        if (nick != null) map[K_NICK] = nick
        return Cbor.encode(map)
    }

    /** Null when [bytes] is not a usable envelope. */
    fun decode(bytes: ByteArray): Envelope? {
        val map = runCatching { Cbor.decode(bytes) }.getOrNull() as? Map<*, *> ?: return null

        fun field(key: Int): Any? = map[key.toLong()]
        if (field(K_V) != VERSION.toLong()) return null
        val type = field(K_T) as? Long ?: return null
        val id = field(K_ID) as? ByteArray ?: return null
        val source = field(K_SRC) as? ByteArray ?: return null
        return Envelope(type.toInt(), id, source, field(K_ROOM) as? String, field(K_BODY), field(K_NICK) as? String)
    }
}

/**
 * The part of CBOR (RFC 8949) that RRC uses. Integers decode as [Long].
 * Input comes from a hub, so lengths are checked and nesting is limited.
 */
object Cbor {
    private const val MAX_DEPTH = 8

    fun encode(value: Any?): ByteArray = ByteArrayOutputStream().also { write(it, value) }.toByteArray()

    private fun head(out: ByteArrayOutputStream, major: Int, value: Long) {
        val (info, bytes) =
            when {
                value < 24 -> value.toInt() to 0
                value <= 0xFF -> 24 to 1
                value <= 0xFFFF -> 25 to 2
                value <= 0xFFFFFFFFL -> 26 to 4
                else -> 27 to 8
            }
        out.write((major shl 5) or info)
        for (shift in bytes - 1 downTo 0) out.write((value ushr (shift * 8)).toInt() and 0xFF)
    }

    private fun write(out: ByteArrayOutputStream, value: Any?) {
        when (value) {
            null -> out.write(0xF6)
            is Boolean -> out.write(if (value) 0xF5 else 0xF4)
            is Int -> write(out, value.toLong())
            is Long -> if (value >= 0) head(out, 0, value) else head(out, 1, -1 - value)
            is Double -> {
                out.write(0xFB)
                val bits = value.toRawBits()
                for (shift in 7 downTo 0) out.write((bits ushr (shift * 8)).toInt() and 0xFF)
            }
            is ByteArray -> {
                head(out, 2, value.size.toLong())
                out.write(value)
            }
            is String -> {
                val bytes = value.toByteArray(Charsets.UTF_8)
                head(out, 3, bytes.size.toLong())
                out.write(bytes)
            }
            is List<*> -> {
                head(out, 4, value.size.toLong())
                value.forEach { write(out, it) }
            }
            is Map<*, *> -> {
                head(out, 5, value.size.toLong())
                value.forEach { (key, item) ->
                    write(out, key)
                    write(out, item)
                }
            }
            else -> throw IllegalArgumentException("Cannot encode ${value.javaClass}")
        }
    }

    fun decode(bytes: ByteArray): Any? = Reader(bytes).item(0)

    private class Reader(private val bytes: ByteArray) {
        private var at = 0

        private fun next(): Int {
            require(at < bytes.size) { "Cut off" }
            return bytes[at++].toInt() and 0xFF
        }

        private fun number(info: Int): Long {
            if (info < 24) return info.toLong()
            require(info <= 27) { "Unsupported length" }
            var value = 0L
            repeat(1 shl (info - 24)) { value = (value shl 8) or next().toLong() }
            require(value >= 0) { "Number too large" }
            return value
        }

        private fun take(length: Long): ByteArray {
            require(length <= bytes.size - at) { "Cut off" }
            val out = bytes.copyOfRange(at, at + length.toInt())
            at += length.toInt()
            return out
        }

        private fun count(info: Int): Int {
            val count = number(info)
            require(count <= bytes.size - at) { "Cut off" }
            return count.toInt()
        }

        fun item(depth: Int): Any? {
            require(depth <= MAX_DEPTH) { "Nested too deeply" }
            val first = next()
            val info = first and 0x1F
            return when (first shr 5) {
                0 -> number(info)
                1 -> -1 - number(info)
                2 -> take(number(info))
                3 -> String(take(number(info)), Charsets.UTF_8)
                4 -> List(count(info)) { item(depth + 1) }
                5 -> {
                    val size = count(info)
                    val map = LinkedHashMap<Any?, Any?>()
                    repeat(size) { map[item(depth + 1)] = item(depth + 1) }
                    map
                }
                6 -> {
                    number(info)
                    item(depth + 1)
                }
                else -> simple(info)
            }
        }

        private fun simple(info: Int): Any? =
            when (info) {
                20 -> false
                21 -> true
                22, 23 -> null
                26 -> Float.fromBits(number(info).toInt()).toDouble()
                27 -> {
                    var bits = 0L
                    repeat(8) { bits = (bits shl 8) or next().toLong() }
                    Double.fromBits(bits)
                }
                else -> throw IllegalArgumentException("Unsupported value")
            }
    }
}
