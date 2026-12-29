package app.okur.engine.places

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.URLEncoder

/** One place a source knows under a name. [fame] is the number of Wikipedia languages that write about it. */
@Serializable
data class Option(
    val id: String, val name: String, val names: List<String>, val lat: Double, val lon: Double, val about: String, val fame: Int, val kind: PlaceKind,
) {
    /** Long rivers and streets are sometimes known without a point; see [NOWHERE]. */
    val placed get() = lat != NOWHERE
    companion object { const val NOWHERE = 999.0 }
}

/** Answers "where is a place of this name?". Only the name itself is ever sent, never the text around it. */
interface PlaceSource {
    /** @throws IOException when there is no answer at all, as opposed to an empty one. */
    fun search(name: String, language: String, near: Pair<Double, Double>? = null): List<Option>
}

/** GET of an address, as text. The app and the tests bring their own. */
fun interface Fetch { fun get(url: String): String }

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
private val json = Json { ignoreUnknownKeys = true }
private fun parse(s: String) = try { json.parseToJsonElement(s).jsonObject } catch (e: Exception) { throw IOException("unexpected answer", e) }

/** Wikidata: towns, districts, stations, parks, universities, mountains, with their names in Turkish and most other languages. CC0, no key. */
class Wikidata(private val fetch: Fetch) : PlaceSource {
    override fun search(name: String, language: String, near: Pair<Double, Double>?): List<Option> {
        val o = parse(fetch.get("https://www.wikidata.org/w/api.php?action=query&format=json&formatversion=2&generator=wbsearch&gwbssearch=${enc(name)}" +
            "&gwbslanguage=$language&gwbslimit=20&prop=coordinates%7Cpageprops%7Centityterms&ppprop=wb-sitelinks&wbetterms=label%7Calias%7Cdescription&wbetlanguage=en&colimit=max"))
        if (o["error"] != null) throw IOException(o["error"].toString().take(200))
        val pages = (o["query"] as? JsonObject)?.get("pages") as? JsonArray ?: return emptyList()
        return pages.mapNotNull { e ->
            val p = e.jsonObject
            val at = (p["coordinates"] as? JsonArray)?.map { it.jsonObject }?.firstOrNull { (it["globe"]?.jsonPrimitive?.contentOrNull ?: "earth") == "earth" }
            val terms = p["entityterms"] as? JsonObject
            fun term(k: String) = (terms?.get(k) as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
            val shown = p["displaytext"]?.jsonPrimitive?.contentOrNull
            // its own name rather than a by-name, when that is what was asked for
            val main = (listOfNotNull(shown) + term("label")).firstOrNull { PlaceNames.key(it) == PlaceNames.key(name) }
            val about = term("description").firstOrNull().orEmpty()
            val kind = PlaceNames.kindOf(about)
            if (at == null && kind !in setOf(PlaceKind.WATER, PlaceKind.STREET, PlaceKind.MOUNTAIN, PlaceKind.PARK)) return@mapNotNull null
            Option("wd:" + p["title"]!!.jsonPrimitive.content, main ?: shown ?: term("label").firstOrNull() ?: name, (listOfNotNull(shown) + term("label") + term("alias")).distinct(),
                at?.get("lat")?.jsonPrimitive?.double ?: Option.NOWHERE, at?.get("lon")?.jsonPrimitive?.double ?: Option.NOWHERE, about,
                (p["pageprops"] as? JsonObject)?.get("wb-sitelinks")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0, kind)
        }
    }
}

/** Photon, a free search over OpenStreetMap: streets, cafés and shops that no encyclopedia has. */
class Photon(private val fetch: Fetch) : PlaceSource {
    override fun search(name: String, language: String, near: Pair<Double, Double>?): List<Option> {
        val bias = near?.let { "&lat=${it.first}&lon=${it.second}&zoom=12" }.orEmpty()
        val o = parse(fetch.get("https://photon.komoot.io/api/?q=${enc(name)}&limit=10&lang=en$bias"))
        return (o["features"] as? JsonArray).orEmpty().mapNotNull { f ->
            val p = f.jsonObject["properties"]?.jsonObject ?: return@mapNotNull null
            val c = f.jsonObject["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return@mapNotNull null
            fun s(k: String) = p[k]?.jsonPrimitive?.contentOrNull
            val label = s("name") ?: return@mapNotNull null
            val tag = "${s("osm_key").orEmpty()} ${s("osm_value").orEmpty()}"
            Option("osm:${s("osm_type")}${s("osm_id")}", label, listOf(label), c[1].jsonPrimitive.double, c[0].jsonPrimitive.double,
                listOfNotNull(s("street"), s("district"), s("city"), s("country")).distinct().joinToString(", "), 0, PlaceNames.kindOf(osm(tag)))
        }
    }
}

/** Nominatim, OpenStreetMap's own search. Its rules allow one request a second and no heavy use, so it only steps in when Photon is away. */
class Nominatim(private val fetch: Fetch) : PlaceSource {
    override fun search(name: String, language: String, near: Pair<Double, Double>?): List<Option> {
        val box = near?.let { (lat, lon) -> "&viewbox=${lon - 0.6},${lat + 0.5},${lon + 0.6},${lat - 0.5}" }.orEmpty()
        val a = try { json.parseToJsonElement(fetch.get("https://nominatim.openstreetmap.org/search?format=jsonv2&namedetails=1&limit=10&accept-language=en&q=${enc(name)}$box")).jsonArray } catch (e: IllegalArgumentException) { throw IOException("unexpected answer", e) }
        return a.mapNotNull { e ->
            val p = e.jsonObject
            fun s(k: String) = p[k]?.jsonPrimitive?.contentOrNull
            val names = (p["namedetails"] as? JsonObject)?.filterKeys { it.startsWith("name") || it.startsWith("alt_name") || it == "short_name" }?.values?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val label = s("name")?.ifEmpty { null } ?: names.firstOrNull() ?: return@mapNotNull null
            Option("osm:${s("osm_type")?.take(1)?.uppercase()}${s("osm_id")}", label, (listOf(label) + names).distinct(), s("lat")!!.toDouble(), s("lon")!!.toDouble(),
                s("display_name").orEmpty().split(", ").drop(1).takeLast(4).joinToString(", "), 0, PlaceNames.kindOf(osm("${s("category").orEmpty()} ${s("type").orEmpty()}")))
        }
    }
}

/** Tries [first]; when it cannot be reached, [second] answers. */
class Fallback(private val first: PlaceSource, private val second: PlaceSource) : PlaceSource {
    private var failures = 0
    override fun search(name: String, language: String, near: Pair<Double, Double>?): List<Option> {
        if (failures < 3) try { return first.search(name, language, near).also { failures = 0 } } catch (e: IOException) { failures++ }
        return second.search(name, language, near)
    }
}

private fun osm(tag: String) = when {
    tag.startsWith("highway bus_stop") -> "bus stop"
    tag.startsWith("highway") -> "street"
    tag.startsWith("railway") || tag.startsWith("public_transport") -> "station"
    tag.startsWith("shop") -> "shop"
    tag.startsWith("natural water") || tag.startsWith("waterway") -> "river"
    else -> tag
}
