package com.carcam.app

import android.content.Context
import android.location.Geocoder
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

/** Home, work, favourites and recent destinations, kept on the phone. */
class Places(context: Context) {
    private val store = context.getSharedPreferences("places", Context.MODE_PRIVATE)

    var home: Place?
        get() = read("home")
        set(value) = write("home", value)

    var work: Place?
        get() = read("work")
        set(value) = write("work", value)

    val recent: List<Place> get() = readList("recent")

    /** In the order they were added. */
    val favourites: List<Place> get() = readList("favourites")

    fun toggleFavourite(place: Place) = putList("favourites", toggled(favourites, place))

    private fun readList(key: String) = runCatching {
        val array = JSONArray(store.getString(key, "[]"))
        (0 until array.length()).map { from(array.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun drove(to: Place) {
        val list = (listOf(to) + recent.filter { it.name != to.name || it.detail != to.detail }).take(6)
        putList("recent", list)
    }

    private fun putList(key: String, list: List<Place>) =
        store.edit().putString(key, JSONArray(list.map(::json)).toString()).apply()

    fun forgetRecent(place: Place) = putList("recent", recent - place)

    fun forget() = store.edit().clear().apply()

    private fun read(key: String) = runCatching { from(JSONObject(store.getString(key, null)!!)) }.getOrNull()

    private fun write(key: String, place: Place?) =
        store.edit().putString(key, place?.let { json(it).toString() }).apply()

    private fun json(p: Place) = JSONObject().put("name", p.name).put("detail", p.detail).put("lat", p.lat).put("lon", p.lon)

    private fun from(o: JSONObject) = Place(o.getString("name"), o.getString("detail"), o.getDouble("lat"), o.getDouble("lon"))

    companion object {
        /**
         * Guesses for a half-typed [query], from the free public Photon server (OpenStreetMap
         * data), which is made for this; the phone's own lookup is not. [near] is sent rounded
         * to about a kilometre, so that close places come first. Blocks.
         */
        fun suggest(query: String, near: Fix?): List<Place> {
            var found = ask(query, near)
            // A name typed apart, as in "star bucks", is also tried run together.
            val joined = squash(query)
            val words = query.trim().split(' ').size
            val name = words in 2..3 && query.none { it.isDigit() || it == ',' }
            if (name && found.none { joined in squash(it.name) }) {
                Thread.sleep(1_100)
                found = ask(joined, near).filter { joined in squash(it.name) } + found
            }
            return rank(query, found, near)
        }

        /** Copied text as one line to search for: line breaks become commas, web links go. */
        fun tidy(copied: String): String = copied.lines()
            .map { line -> line.split(' ', '\t', ' ').filterNot { it.startsWith("http") || it.isEmpty() }.joinToString(" ").trim(',', ' ') }
            .filter { it.isNotEmpty() }
            .joinToString(", ")

        /** An address without the name of the home country at its end, which every line would repeat. */
        fun withoutCountry(address: String, country: String): String {
            if (country.length != 2) return address
            val home = Locale("", country)
            val names = listOfNotNull(
                home.getDisplayCountry(Locale.ENGLISH), home.displayCountry,
                runCatching { home.isO3Country }.getOrNull(),
            ).filter { it.isNotEmpty() }
            val last = address.substringAfterLast(',').trim()
            return if (names.none { it.equals(last, ignoreCase = true) }) address
            else address.substringBeforeLast(',', "").trim()
        }

        /** The same spot, even if one lookup words it differently from another. */
        fun same(a: Place, b: Place) = metersBetween(a.lat, a.lon, b.lat, b.lon) < 15 && squash(a.name) == squash(b.name)

        fun toggled(list: List<Place>, place: Place): List<Place> =
            if (list.any { same(it, place) }) list.filterNot { same(it, place) } else list + place

        private fun squash(text: String) = text.lowercase().filter(Char::isLetterOrDigit)

        /** Places whose name holds what was typed come first, nearest of them at the top. */
        fun rank(query: String, found: List<Place>, near: Fix?): List<Place> {
            val key = squash(query)
            val (named, others) = found.distinctBy { it.name to it.detail }.partition { key in squash(it.name) }
            val closest = if (near == null) named else named.sortedBy { metersBetween(near.lat, near.lon, it.lat, it.lon) }
            return closest + others
        }

        private fun ask(query: String, near: Fix?): List<Place> {
            val around = near?.let { "&lat=%.2f&lon=%.2f".format(Locale.US, it.lat, it.lon) }.orEmpty()
            val address = "https://photon.komoot.io/api/?limit=8&q=" + URLEncoder.encode(query, "UTF-8") + around
            val connection = URL(address).openConnection() as HttpURLConnection
            connection.connectTimeout = 6_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("User-Agent", "CarCam/${BuildInfo.VERSION} (Android dashcam app)")
            return try {
                check(connection.responseCode == 200) { "server answered ${connection.responseCode}" }
                parseSuggestions(connection.inputStream.bufferedReader().use { it.readText() })
            } finally {
                connection.disconnect()
            }
        }

        fun parseSuggestions(json: String): List<Place> {
            val features = JSONObject(json).getJSONArray("features")
            return (0 until features.length()).mapNotNull { i ->
                val feature = features.getJSONObject(i)
                val about = feature.getJSONObject("properties")
                val at = feature.getJSONObject("geometry").getJSONArray("coordinates")
                fun text(key: String) = about.optString(key).takeIf { it.isNotEmpty() }
                val street = listOfNotNull(text("housenumber"), text("street")).joinToString(" ").takeIf { it.isNotEmpty() }
                val name = text("name") ?: street ?: return@mapNotNull null
                val detail = listOfNotNull(street?.takeIf { it != name }, text("city"), text("state"), text("country"))
                    .filter { it != name }.distinct().joinToString(", ")
                Place(name, detail, at.getDouble(1), at.getDouble(0))
            }.distinctBy { it.name to it.detail }
        }

        /**
         * Addresses matching [query], those around [near] first. Uses the phone's own lookup,
         * which needs internet. Blocks; call off the main thread.
         */
        @Suppress("DEPRECATION")
        fun search(context: Context, query: String, near: Fix?): List<Place> {
            val geocoder = Geocoder(context, Locale.getDefault())
            val around = near?.let {
                geocoder.getFromLocationName(query, 6, it.lat - 1.0, it.lon - 1.2, it.lat + 1.0, it.lon + 1.2)
            }.orEmpty()
            val found = around.ifEmpty { geocoder.getFromLocationName(query, 6).orEmpty() }
            return found.mapNotNull { address ->
                if (!address.hasLatitude() || !address.hasLongitude()) return@mapNotNull null
                val line = address.getAddressLine(0) ?: return@mapNotNull null
                val first = line.substringBefore(",").trim()
                // A named place has its name apart from the street line.
                val named = address.featureName?.takeIf { it.any(Char::isLetter) && it.length > 3 && !line.startsWith(it) }
                Place(
                    name = named ?: first,
                    detail = if (named != null) line else line.substringAfter(",", "").trim(),
                    lat = address.latitude, lon = address.longitude,
                )
            }.distinct()
        }
    }
}
