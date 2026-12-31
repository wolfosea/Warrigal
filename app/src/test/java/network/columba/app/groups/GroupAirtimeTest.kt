package network.columba.app.groups

import network.columba.app.data.groups.GroupWire
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.IconAppearance
import org.junit.Assert.assertEquals
import org.junit.Test

class GroupAirtimeTest {
    private val envelope =
        GroupWire.Envelope(
            GroupWire.Kind.MESSAGE,
            "00112233445566778899aabbccddeeff",
            messageId = "ffeeddccbbaa99887766554433221100",
            revision = 2,
        ).encode()

    private fun size(text: String, icon: IconAppearance? = null) =
        GroupAirtime.contentSize(text, envelope, GroupWire.TYPE_GROUP, icon)

    private fun method(
        text: String,
        attachment: Boolean = false,
        isText: Boolean = true,
        retried: Boolean = true,
        linked: Boolean = true,
    ) = GroupAirtime.methodFor(isText, attachment, size(text), retried, linked)

    /** The numbers LXMF itself reports for these messages; see the upstream pack(). */
    @Test
    fun sizesMatchLxmf() {
        assertEquals(41, envelope.size)
        assertEquals(64, size("hi"))
        assertEquals(262, size("a".repeat(200)))
        assertEquals(91, size("hi", IconAppearance("account-circle", "ff0000", "00ff00")))
    }

    @Test
    fun shortTextsGoAsOnePacket() {
        assertEquals(DeliveryMethod.OPPORTUNISTIC, method("On my way"))
    }

    @Test
    fun theFirstTextAfterStartingGoesOverALink() {
        assertEquals(DeliveryMethod.DIRECT, method("On my way", linked = false))
    }

    @Test
    fun theLimitIsExact() {
        val longest = (1..300).last { size("a".repeat(it)) <= GroupAirtime.SINGLE_PACKET_MAX }
        assertEquals(DeliveryMethod.OPPORTUNISTIC, method("a".repeat(longest)))
        assertEquals(DeliveryMethod.DIRECT, method("a".repeat(longest + 1)))
    }

    @Test
    fun lengthIsCountedInBytesNotCharacters() {
        assertEquals(DeliveryMethod.DIRECT, method("é".repeat(100)))
    }

    @Test
    fun attachmentsOtherKindsAndStacksWithoutRetriesUseALink() {
        assertEquals(DeliveryMethod.DIRECT, method("hi", attachment = true))
        assertEquals(DeliveryMethod.DIRECT, method("hi", isText = false))
        assertEquals(DeliveryMethod.DIRECT, method("hi", retried = false))
    }

    @Test
    fun hopsAreNeverGuessed() {
        assertEquals("hops unknown", GroupAirtime.hopText(null))
        assertEquals("hops unknown", GroupAirtime.hopText(128))
        assertEquals("1 hop", GroupAirtime.hopText(1))
        assertEquals("3 hops", GroupAirtime.hopText(3))
    }

    @Test
    fun loraIsSureOnlyWhenTheFirstHopIsARadio() {
        val radios = listOf("Heltec")
        assertEquals(GroupAirtime.LoRa.YES, GroupAirtime.loraFor("RNodeInterface[Heltec]", 1, radios))
        assertEquals(GroupAirtime.LoRa.YES, GroupAirtime.loraFor("Heltec", 2, radios))
        assertEquals(GroupAirtime.LoRa.NO, GroupAirtime.loraFor("Home server", 1, radios))
        assertEquals(GroupAirtime.LoRa.POSSIBLE, GroupAirtime.loraFor("Home server", 3, radios))
        assertEquals(GroupAirtime.LoRa.POSSIBLE, GroupAirtime.loraFor(null, null, radios))
        assertEquals(GroupAirtime.LoRa.NO, GroupAirtime.loraFor("Home server", 3, emptyList()))
    }
}
