package com.haloapps.pilot

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.halo.tv.core.Account
import com.halo.tv.core.Ask
import com.halo.tv.core.Channel
import com.halo.tv.core.Movie
import com.halo.tv.core.Series
import com.halo.tv.core.StreamFormat
import com.halo.tv.core.XtreamClient
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The user's own IPTV service on the phone, with the same sign-in and the same code as in Halo TV (package com.halo.tv.core, copied
 * from its repository). The sign-in is kept locked with a key that never leaves this phone, and never goes to Claude.
 */
object Films {
    /** Something to play. `urls`: the ways to it, best first. `key`: to go on later where it stopped; empty for live TV. */
    class Film(@JvmField val name: String, @JvmField val urls: List<String>, @JvmField val key: String)
    /** Either a film or the reason why not. */
    class Found(@JvmField val film: Film?, @JvmField val why: String)

    private fun prefs(c: Context) = c.getSharedPreferences("films", Context.MODE_PRIVATE)
    private fun lock(): SecretKey {
        val k = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (k.getKey("films", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("films", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun account(c: Context): Account? = try {
        prefs(c).getString("login", null)?.let {
            val b = Base64.decode(it, Base64.NO_WRAP)
            val x = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, lock(), GCMParameterSpec(128, b, 0, 12)) }
            val (s, u, p) = String(x.doFinal(b, 12, b.size - 12)).split("\n")
            Account(s, u, p)
        }
    } catch (e: Exception) { Brain.log("films: the sign-in cannot be read: $e"); null }

    @JvmStatic fun signedIn(c: Context) = prefs(c).contains("login")
    /** For the settings page: the service, not the password. */
    @JvmStatic fun service(c: Context): String = account(c)?.base?.substringAfter("://") ?: ""
    @JvmStatic fun signOut(c: Context) { prefs(c).edit().remove("login").apply(); drop() }

    /** Null when it worked. Not on the main thread. */
    @JvmStatic fun signIn(c: Context, server: String, user: String, password: String): String? {
        val a = Account(server, user.trim(), password)
        if (a.base.isEmpty() || a.username.isEmpty() || password.isEmpty() || (server + user + password).contains('\n')) return "Fill in all three, as in Halo TV."
        try { XtreamClient(a).login() } catch (e: Exception) { return say(e, a.base) }
        val x = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, lock()) }
        prefs(c).edit().putString("login", Base64.encodeToString(x.iv + x.doFinal("${a.server}\n${a.username}\n${a.password}".toByteArray()), Base64.NO_WRAP)).apply()
        drop()
        return null
    }

    private fun say(e: Throwable, base: String): String = when (e) {
        is com.halo.tv.core.LoginException -> e.message ?: "The service refused the sign-in."
        is java.net.UnknownHostException -> "There is no server at $base. Check the address."
        is java.net.SocketTimeoutException, is java.net.ConnectException -> "Your TV service at $base does not answer. It may be down."
        is OutOfMemoryError -> "Your service's list is too large for this phone."
        else -> "Your TV service could not be reached: ${e.message ?: "no answer"}"
    }

    private var client: XtreamClient? = null
    private var movies: List<Movie>? = null
    private var series: List<Series>? = null
    private var channels: List<Channel>? = null
    private var at = 0L
    @Synchronized private fun drop() { client = null; movies = null; series = null; channels = null; at = 0 }

    /** Finds the title in films, series and channels, as Halo TV does. Not on the main thread. */
    @JvmStatic
    @Synchronized
    fun find(c: Context, title: String, season: Int, episode: Int): Found {
        val a = account(c) ?: return Found(null, "You are not signed in to Halo TV on this phone yet. Open ${App.NAME}, then Settings, and tap Halo TV.")
        try {
            // The library changes; twice a day is enough.
            if (System.currentTimeMillis() - at > 12 * 3600_000L) drop()
            val x = client ?: XtreamClient(a).also { it.login(); client = it; at = System.currentTimeMillis() }
            val w = Ask.wish(title, season = season.takeIf { it > 0 }, episode = episode.takeIf { it > 0 })
            val part = w.season != null || w.episode != null
            val m = if (part) emptyList() else Ask.find(w, movies ?: x.movies(null).also { movies = it }, { it.name }, { it.year }, { null })
            val s = Ask.find(w, series ?: x.series(null).also { series = it }, { it.name }, { it.year }, { null })
            val l = if (part) emptyList() else Ask.find(w, channels ?: x.channels().also { channels = it }, { it.name }, { null }, { null }).filter { it.score >= 80 }
            val best = (m.take(1) + s.take(1) + l.take(1)).maxByOrNull { it.score }
            Brain.log("films: \"$title\" -> ${best?.name} (${best?.score})")
            when (val i = best?.item) {
                is Movie -> return Found(Film(i.name, listOf(x.movieUrl(i)), "movie:${i.id}"), "")
                is Channel -> return Found(Film(i.name, listOf(x.streamUrl(i, StreamFormat.HLS), x.streamUrl(i, StreamFormat.TS)), ""), "")
                is Series -> {
                    val all = x.seriesDetail(i.id).seasons.values.flatten()
                    val last = prefs(c).getString("last:${i.id}", "")
                    val e = if (part) all.firstOrNull { it.season == (w.season ?: all.first().season) && it.number == (w.episode ?: 1) } else all.firstOrNull { it.id == last } ?: all.firstOrNull()
                    if (e == null) return Found(null, if (all.isEmpty()) "${i.name} has no episodes in your service." else "Your service has ${i.name}, but not that episode.")
                    prefs(c).edit().putString("last:${i.id}", e.id).apply()
                    return Found(Film("${i.name}, season ${e.season} episode ${e.number}", listOf(x.episodeUrl(e)), "episode:${e.id}"), "")
                }
            }
            val word = w.title.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).maxByOrNull { it.length }?.takeIf { it.length > 3 }
            val near = if (word == null) emptyList() else (movies.orEmpty().asSequence().map { it.name } + series.orEmpty().asSequence().map { it.name }).filter { it.lowercase().contains(word) }.distinct().take(3).toList()
            return Found(null, "Your TV service does not have $title." + if (near.isEmpty()) "" else " The closest are ${near.joinToString(", ")}.")
        } catch (e: Exception) { drop(); return Found(null, say(e, a.base))
        } catch (e: OutOfMemoryError) { drop(); return Found(null, say(e, a.base)) }
    }

    @JvmStatic fun stoppedAt(c: Context, key: String): Long = if (key.isEmpty()) 0 else prefs(c).getLong("at:$key", 0)
    /** 0 when it was seen to the end. */
    @JvmStatic fun stopped(c: Context, key: String, ms: Long) { if (key.isNotEmpty()) prefs(c).edit().putLong("at:$key", ms).apply() }
}
