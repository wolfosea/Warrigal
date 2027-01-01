// SPDX-License-Identifier: MPL-2.0
package network.columba.app.map

import org.json.JSONArray
import org.json.JSONObject

/** A team member to draw on the Wardrive map. */
data class TeamPin(
    val address: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val stale: Boolean,
    val colour: String,
)

/**
 * What the app adds to the Wardrive Reticulum map page. Team locations are drawn here on the
 * phone, into the page already loaded; nothing about them is sent to the map server.
 */
object WardriveMap {
    const val HOST = "wardrive-reticulum.wolfoseacnasaig.workers.dev"
    const val URL = "https://$HOST/"

    /** Tapping a person goes to this address, which the app catches to show their details. */
    const val CONTACT_SCHEME = "columba-contact"

    val COLOURS =
        listOf(
            "#E53935", "#1E88E5", "#43A047", "#FB8C00", "#8E24AA",
            "#FDD835", "#212121", "#9E9E9E", "#6D4C41", "#EC407A",
            "#00ACC1", "#3949AB",
        )
    private val ADDRESS = Regex("[0-9a-f]+")

    /**
     * Who wears which colour: people keep their place in [known], and newcomers join the end, so
     * no colour repeats until all have been used.
     */
    fun wardrobe(known: List<String>, present: List<String>): List<String> = known + (present.distinct() - known.toSet()).sorted()

    fun colour(address: String, wardrobe: List<String>): String =
        COLOURS[wardrobe.indexOf(address).coerceAtLeast(0) % COLOURS.size]

    /**
     * In the app the map opens with the wardrive squares and heat map off. Clicking their own
     * boxes runs the page's handlers, so they can be switched back on as usual.
     */
    const val START_PLAIN = "['pings','heat'].forEach(function(id){var b=document.getElementById(id);if(b&&b.checked)b.click();});"

    fun isAddress(text: String): Boolean = ADDRESS.matches(text)

    /** JavaScript that replaces the people on the map with [pins]. */
    fun script(pins: List<TeamPin>): String {
        val people = JSONArray()
        pins.filter { isAddress(it.address) }.forEach {
            people.put(
                JSONObject()
                    .put("id", it.address)
                    .put("name", it.name)
                    .put("lat", it.latitude)
                    .put("lon", it.longitude)
                    .put("colour", it.colour)
                    .put("stale", it.stale),
            )
        }
        return "($DRAW)($people);"
    }

    // textContent only: names come from other people's phones.
    private val DRAW =
        """
        function (people) {
          if (typeof map === "undefined" || typeof L === "undefined") return;
          if (!window.teamLayer) window.teamLayer = L.layerGroup().addTo(map);
          window.teamLayer.clearLayers();
          people.forEach(function (p) {
            // A small white person in a coloured cap and T-shirt. The colour is one of ours, never theirs.
            var edge = p.colour === "#212121" ? "#ddd" : "#222";
            var svg = '<svg viewBox="0 0 32 40" width="32" height="40" stroke="' + edge + '" stroke-width="1.2" stroke-linejoin="round">' +
              '<path d="M11 29h10l-1 10h-3l-1-6-1 6h-3z" fill="#fff"/>' +
              '<circle cx="16" cy="10" r="6.5" fill="#fff"/>' +
              '<path d="M9.5 9c0-4.5 2.9-7 6.5-7s6.5 2.5 6.5 7h3v1.8h-16z" fill="' + p.colour + '"/>' +
              '<path d="M10 17h12l6 5-3 4-3-2v7H10v-7l-3 2-3-4z" fill="' + p.colour + '"/></svg>';
            var icon = L.divIcon({className: "", html: svg, iconSize: [32, 40], iconAnchor: [16, 39]});
            var name = document.createElement("span");
            name.textContent = p.name;
            var marker = L.marker([p.lat, p.lon], {icon: icon, opacity: p.stale ? 0.55 : 1, zIndexOffset: 2000});
            marker.bindTooltip(name, {permanent: true, direction: "bottom", offset: [0, 2]});
            marker.on("click", function () { window.location.href = "columba-contact://" + p.id; });
            marker.addTo(window.teamLayer);
          });
        }
        """.trimIndent()
}
