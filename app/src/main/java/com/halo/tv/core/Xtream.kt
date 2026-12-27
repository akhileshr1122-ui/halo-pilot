package com.halo.tv.core

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/** Login details for an Xtream Codes compatible IPTV service (server address, username, password). */
data class Account(val server: String, val username: String, val password: String) {
    /** Server address normalised to "http(s)://host[:port]" with no trailing slash. */
    val base: String = normalise(server)

    companion object {
        fun normalise(raw: String): String {
            var s = raw.trim()
            if (s.isEmpty()) return s
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            // People often paste a full player_api or get.php link; keep only scheme://host:port
            val schemeEnd = s.indexOf("://") + 3
            val pathStart = s.indexOf('/', schemeEnd)
            if (pathStart > 0) s = s.substring(0, pathStart)
            return s.trimEnd('/')
        }
    }
}

data class AccountInfo(
    val status: String,
    val expiresAt: Long?,          // unix seconds, null = no expiry
    val maxConnections: Int?,
    val activeConnections: Int?,
    val serverTimezone: String?,
)

data class Category(val id: String, val name: String)

data class Channel(
    val id: String,
    val number: Int,
    val name: String,
    val categoryId: String?,
    val logo: String?,
    val epgId: String?,
)

data class Programme(val title: String, val start: Long, val end: Long, val description: String?)

/** A film from the service's video library ("VOD"). [ext] is the file type the server stores it as (mp4, mkv…). */
data class Movie(
    val id: String,
    val name: String,
    val categoryId: String?,
    val poster: String?,
    val ext: String,
    val rating: String?,
    val year: String?,
    val added: Long = 0,           // unix seconds the service added it; used for "Recently added"
)

/** Extra details for one film, from get_vod_info. Everything is optional: services fill in very different amounts. */
data class MovieInfo(
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val director: String?,
    val duration: String?,         // e.g. "1h 52m"
    val backdrop: String?,
    val poster: String?,
    val year: String?,
    val rating: String?,
)

data class Series(
    val id: String,
    val name: String,
    val categoryId: String?,
    val cover: String?,
    val plot: String?,
    val rating: String?,
    val year: String?,
    val backdrop: String? = null,
    val genre: String? = null,
    val added: Long = 0,
)

data class Episode(
    val id: String,
    val season: Int,
    val number: Int,
    val title: String,
    val ext: String,
    val plot: String?,
    val duration: String?,
    val image: String?,
)

data class SeriesDetail(
    val name: String?,
    val plot: String?,
    val cover: String?,
    val seasons: Map<Int, List<Episode>>,
    val backdrop: String? = null,
    val genre: String? = null,
    val cast: String? = null,
    val year: String? = null,
    val rating: String? = null,
)

/** Stream formats Xtream servers usually offer for the same live channel. */
enum class StreamFormat(val ext: String) { TS("ts"), HLS("m3u8") }

class LoginException(message: String) : IOException(message)

/**
 * Talks to the service's player_api.php. All calls are blocking; run them off the main thread.
 * [userAgent] is sent with every request (some services expect a player-like agent).
 */
class XtreamClient(val account: Account, private val userAgent: String = "HaloTV/1.0") {

    private fun api(action: String? = null, extra: Map<String, String> = emptyMap()): String {
        val q = StringBuilder("username=").append(enc(account.username)).append("&password=").append(enc(account.password))
        if (action != null) q.append("&action=").append(action)
        extra.forEach { (k, v) -> q.append('&').append(k).append('=').append(enc(v)) }
        return get("${account.base}/player_api.php?$q")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun get(url: String, timeoutMs: Int = 12000): String {
        val c = openFollowing(url, timeoutMs)
        try {
            val code = c.responseCode
            if (code == 401 || code == 403) throw LoginException("The service refused the login (error $code). Check the username and password.")
            if (code == 404) throw LoginException("That server address doesn't look like an IPTV service. Check the URL.")
            if (code !in 200..299) throw IOException("The service returned error $code.")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }

    /**
     * Opens [url], following redirects including http→https ones, which Android's
     * HttpURLConnection refuses to follow on its own (it reports them as error 301/302).
     */
    fun openFollowing(url: String, timeoutMs: Int): HttpURLConnection {
        var current = url
        repeat(5) {
            val c = open(current, timeoutMs)
            c.instanceFollowRedirects = false
            val code = c.responseCode
            if (code in 300..399 && code != 304) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrBlank()) throw IOException("The server sent a redirect without an address.")
                current = URL(URL(current), loc).toString()
            } else {
                return c
            }
        }
        throw IOException("The server redirected too many times.")
    }

    fun open(url: String, timeoutMs: Int): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", userAgent)
        c.setRequestProperty("Accept", "*/*")
        return c
    }

    /** Logs in and returns account status. Throws [LoginException] with a readable message on failure. */
    fun login(): AccountInfo {
        val body = api()
        val json = try { Json.obj(body) } catch (e: Exception) {
            throw LoginException("The server answered, but not like an IPTV service. Check the URL.")
        }
        val user = json.obj("user_info") ?: throw LoginException("Login failed. Check the URL, username and password.")
        val auth = user["auth"]
        if (auth == 0.0 || auth == "0" || auth == false) throw LoginException("Wrong username or password.")
        val status = user.str("status") ?: "Unknown"
        val server = json.obj("server_info")
        return AccountInfo(
            status = status,
            expiresAt = num(user["exp_date"])?.toLong()?.takeIf { it > 0 },
            maxConnections = num(user["max_connections"])?.toInt(),
            activeConnections = num(user["active_cons"])?.toInt(),
            serverTimezone = server?.str("timezone"),
        )
    }

    fun categories(): List<Category> = list(api("get_live_categories")).mapNotNull { m ->
        val id = text(m["category_id"]) ?: return@mapNotNull null
        Category(id, text(m["category_name"])?.trim() ?: "Channels")
    }

    fun channels(): List<Channel> = list(api("get_live_streams")).mapIndexedNotNull { i, m ->
        val id = text(m["stream_id"]) ?: return@mapIndexedNotNull null
        Channel(
            id = id,
            number = num(m["num"])?.toInt() ?: (i + 1),
            name = text(m["name"])?.trim()?.ifEmpty { null } ?: "Channel $id",
            categoryId = text(m["category_id"]),
            logo = text(m["stream_icon"])?.takeIf { it.startsWith("http") },
            epgId = text(m["epg_channel_id"]),
        )
    }.sortedBy { it.number }

    /** Now and next for one channel, using the short EPG call. Titles are base64 on most servers. */
    fun nowNext(channel: Channel, limit: Int = 2): List<Programme> {
        // Runs on background threads; any failure here must mean "no guide", never a crash.
        val body = try { api("get_short_epg", mapOf("stream_id" to channel.id, "limit" to limit.toString())) } catch (e: Exception) { return emptyList() }
        val json = try { Json.obj(body) } catch (e: Exception) { return emptyList() }
        val listings = json["epg_listings"] as? List<*> ?: return emptyList()
        return listings.mapNotNull { it as? Map<*, *> }.mapNotNull { m ->
            @Suppress("UNCHECKED_CAST") val mm = m as Map<String, Any?>
            val start = num(mm["start_timestamp"])?.toLong() ?: return@mapNotNull null
            val end = num(mm["stop_timestamp"])?.toLong() ?: return@mapNotNull null
            Programme(b64(text(mm["title"])) ?: "", start, end, b64(text(mm["description"])))
        }
    }

    fun streamUrl(channel: Channel, format: StreamFormat): String =
        "${account.base}/live/${enc(account.username)}/${enc(account.password)}/${channel.id}.${format.ext}"

    // ---------------- movies & series ----------------

    fun movieCategories(): List<Category> = categoryList("get_vod_categories", "Movies")
    fun seriesCategories(): List<Category> = categoryList("get_series_categories", "Series")

    private fun categoryList(action: String, fallback: String): List<Category> = list(api(action)).mapNotNull { m ->
        val id = text(m["category_id"]) ?: return@mapNotNull null
        Category(id, text(m["category_name"])?.trim()?.ifEmpty { null } ?: fallback)
    }

    /** Films in one category, or all films when [categoryId] is null (can be very large). */
    fun movies(categoryId: String?): List<Movie> =
        list(api("get_vod_streams", categoryId?.let { mapOf("category_id" to it) } ?: emptyMap())).mapNotNull { m ->
            val id = text(m["stream_id"]) ?: return@mapNotNull null
            Movie(
                id = id,
                name = text(m["name"])?.trim()?.ifEmpty { null } ?: "Movie $id",
                categoryId = text(m["category_id"]),
                poster = text(m["stream_icon"])?.takeIf { it.startsWith("http") },
                ext = ext(m["container_extension"]),
                rating = rating(m["rating"]),
                year = text(m["year"]) ?: year(text(m["releaseDate"]) ?: text(m["release_date"])),
                added = num(m["added"])?.toLong() ?: 0L,
            )
        }

    fun series(categoryId: String?): List<Series> =
        list(api("get_series", categoryId?.let { mapOf("category_id" to it) } ?: emptyMap())).mapNotNull { m ->
            val id = text(m["series_id"]) ?: return@mapNotNull null
            Series(
                id = id,
                name = text(m["name"])?.trim()?.ifEmpty { null } ?: "Series $id",
                categoryId = text(m["category_id"]),
                cover = text(m["cover"])?.takeIf { it.startsWith("http") },
                plot = text(m["plot"])?.trim(),
                rating = rating(m["rating"]),
                year = year(text(m["releaseDate"]) ?: text(m["release_date"]) ?: text(m["year"])),
                backdrop = firstUrl(m["backdrop_path"]),
                genre = text(m["genre"])?.trim(),
                added = num(m["last_modified"])?.toLong() ?: 0L,
            )
        }

    /** Seasons and episodes of one series. Servers send episodes either keyed by season or as nested lists. */
    @Suppress("UNCHECKED_CAST")
    fun seriesDetail(seriesId: String): SeriesDetail {
        val json = try { Json.obj(api("get_series_info", mapOf("series_id" to seriesId))) } catch (e: IOException) { throw e } catch (e: Exception) {
            throw IOException("The service sent series details the app couldn't read.")
        }
        val info = json.obj("info")
        val raw: List<Any?> = when (val eps = json["episodes"]) {
            is Map<*, *> -> eps.values.toList()
            is List<*> -> eps
            else -> emptyList()
        }
        val episodes = raw.flatMap { (it as? List<*>) ?: listOf(it) }.mapNotNull { e ->
            val m = e as? Map<String, Any?> ?: return@mapNotNull null
            val id = text(m["id"]) ?: return@mapNotNull null
            val epInfo = m["info"] as? Map<String, Any?>
            val num = num(m["episode_num"])?.toInt() ?: 0
            Episode(
                id = id,
                season = num(m["season"])?.toInt() ?: 1,
                number = num,
                title = text(m["title"])?.trim()?.ifEmpty { null } ?: "Episode $num",
                ext = ext(m["container_extension"]),
                plot = text(epInfo?.get("plot"))?.trim(),
                duration = text(epInfo?.get("duration")),
                image = text(epInfo?.get("movie_image"))?.takeIf { it.startsWith("http") },
            )
        }
        val seasons = episodes.groupBy { it.season }.toSortedMap().mapValues { (_, l) -> l.sortedBy { it.number } }
        return SeriesDetail(
            name = text(info?.get("name")),
            plot = text(info?.get("plot"))?.trim(),
            cover = text(info?.get("cover"))?.takeIf { it.startsWith("http") },
            seasons = seasons,
            backdrop = firstUrl(info?.get("backdrop_path")),
            genre = text(info?.get("genre"))?.trim(),
            cast = text(info?.get("cast"))?.trim(),
            year = year(text(info?.get("releaseDate")) ?: text(info?.get("release_date"))),
            rating = rating(info?.get("rating")),
        )
    }

    /** Backdrop, plot, cast and so on for one film. */
    fun movieInfo(movieId: String): MovieInfo {
        val json = try { Json.obj(api("get_vod_info", mapOf("vod_id" to movieId))) } catch (e: IOException) { throw e } catch (e: Exception) {
            throw IOException("The service sent film details the app couldn't read.")
        }
        val info = json.obj("info") ?: emptyMap()
        val secs = num(info["duration_secs"])?.toLong()
        val duration = when {
            secs != null && secs > 0 -> runtime(secs)
            else -> text(info["duration"])?.let { d ->
                // "01:52:10" -> 1h 52m
                val p = d.split(":").mapNotNull { it.trim().toLongOrNull() }
                if (p.size == 3) runtime(p[0] * 3600 + p[1] * 60 + p[2]) else d
            }
        }
        return MovieInfo(
            plot = (text(info["plot"]) ?: text(info["description"]))?.trim(),
            genre = text(info["genre"])?.trim(),
            cast = (text(info["cast"]) ?: text(info["actors"]))?.trim(),
            director = text(info["director"])?.trim(),
            duration = duration?.takeIf { it.isNotBlank() && it != "0h 0m" },
            backdrop = firstUrl(info["backdrop_path"]),
            poster = (text(info["movie_image"]) ?: text(info["cover_big"]))?.takeIf { it.startsWith("http") },
            year = year(text(info["releasedate"]) ?: text(info["release_date"])),
            rating = rating(info["rating"]),
        )
    }

    fun movieUrl(m: Movie): String = "${account.base}/movie/${enc(account.username)}/${enc(account.password)}/${m.id}.${m.ext}"
    fun episodeUrl(e: Episode): String = "${account.base}/series/${enc(account.username)}/${enc(account.password)}/${e.id}.${e.ext}"

    // ---------------- helpers ----------------

    private fun ext(v: Any?): String = text(v)?.trim()?.trimStart('.')?.lowercase()?.takeIf { it.isNotEmpty() && it.all(Char::isLetterOrDigit) } ?: "mp4"

    private fun rating(v: Any?): String? {
        val d = num(v) ?: return null
        if (d <= 0) return null
        return if (d == Math.floor(d)) d.toLong().toString() else "%.1f".format(java.util.Locale.US, d)
    }

    private fun year(date: String?): String? = date?.let { Regex("(19|20)\\d\\d").find(it)?.value }

    private fun runtime(secs: Long): String? {
        if (secs <= 0) return null
        val h = secs / 3600; val m = (secs % 3600) / 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    /** backdrop_path is a list of URLs on most servers, a single string on some. */
    private fun firstUrl(v: Any?): String? = when (v) {
        is List<*> -> v.firstNotNullOfOrNull { (it as? String)?.takeIf { s -> s.startsWith("http") } }
        is String -> v.takeIf { it.startsWith("http") }
        else -> null
    }

    @Suppress("UNCHECKED_CAST")
    private fun list(body: String): List<Map<String, Any?>> {
        val parsed = try { Json.parse(body) } catch (e: Exception) { throw IOException("The service sent a list the app couldn't read.") }
        return when (parsed) {
            is List<*> -> parsed.filterIsInstance<Map<String, Any?>>()
            // Some servers return an object keyed by id instead of an array.
            is Map<*, *> -> parsed.values.filterIsInstance<Map<String, Any?>>()
            else -> emptyList()
        }
    }

    companion object {
        fun text(v: Any?): String? = when (v) {
            null -> null
            is String -> v.ifEmpty { null }
            is Double -> if (v == Math.floor(v)) v.toLong().toString() else v.toString()
            else -> v.toString()
        }

        fun num(v: Any?): Double? = when (v) {
            is Double -> v
            is String -> v.trim().toDoubleOrNull()
            else -> null
        }

        private val B64 = Regex("^[A-Za-z0-9+/]+={0,2}$")

        /** Decodes base64 titles; leaves plain text alone. */
        fun b64(s: String?): String? {
            if (s.isNullOrEmpty()) return s
            val t = s.trim()
            if (t.length % 4 != 0 || !B64.matches(t)) return s
            return try {
                val bytes = Base64.getDecoder().decode(t)
                val decoded = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                if (decoded.isBlank() || decoded.any { c -> c < ' ' && c != '\n' && c != '\t' && c != '\r' }) s else decoded
            } catch (e: Exception) {
                s // plain text that happened to look like base64
            }
        }
    }
}

/** Result of downloading a few seconds of a channel to judge whether the connection can keep up. */
data class StreamProbe(
    val ok: Boolean,
    val httpCode: Int?,
    val firstByteMs: Long?,
    val bytes: Long,
    val seconds: Double,
    val error: String?,
) {
    val mbps: Double get() = if (seconds > 0) bytes * 8 / seconds / 1_000_000 else 0.0

    companion object {
        /** Reads up to [maxSeconds] / [maxBytes] of the stream and measures speed. */
        fun run(client: XtreamClient, url: String, maxSeconds: Double = 6.0, maxBytes: Long = 6_000_000): StreamProbe {
            val t0 = System.nanoTime()
            return try {
                val c = client.openFollowing(url, 8000)
                try {
                    val code = c.responseCode
                    if (code !in 200..299) return StreamProbe(false, code, null, 0, 0.0, describeHttp(code))
                    val input: InputStream = c.inputStream
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    var first: Long? = null
                    val start = System.nanoTime()
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (first == null) first = (System.nanoTime() - t0) / 1_000_000
                        total += n
                        val el = (System.nanoTime() - start) / 1e9
                        if (el >= maxSeconds || total >= maxBytes) break
                    }
                    val secs = (System.nanoTime() - start) / 1e9
                    StreamProbe(total > 0, code, first, total, secs, if (total == 0L) "The channel sent no video." else null)
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                StreamProbe(false, null, null, 0, 0.0, e.message ?: e.javaClass.simpleName)
            }
        }

        fun describeHttp(code: Int): String = when (code) {
            401, 403 -> "The service refused this channel (error $code). Often this means your connection limit is reached: another device may be watching."
            404 -> "The channel isn't available right now (error 404)."
            406, 456, 458 -> "The service refused the stream (error $code), usually because too many devices are using the account."
            in 500..599 -> "The service's server had a problem (error $code)."
            else -> "The service returned error $code."
        }
    }
}
