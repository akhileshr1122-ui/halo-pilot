package com.halo.tv.core

import java.text.Normalizer
import java.util.Locale

/**
 * Finds what someone asked for by voice ("the matrix", "night shift") among names as IPTV services write them
 * ("EN - The Matrix (1999) [4K]"). Plain Kotlin, so it can be tested without Android.
 */
object Ask {
    /** What was asked: words of the title, and only what was really said of the rest. */
    data class Wish(val title: String, val year: String?, val language: String?, val season: Int?, val episode: Int?, val kind: String)

    data class Hit<T>(val item: T, val name: String, val score: Int)

    private val LANGUAGES = mapOf(
        "english" to setOf("en", "eng", "us", "uk", "english"), "telugu" to setOf("te", "tel", "telugu"), "hindi" to setOf("hi", "hin", "in", "hindi"),
        "tamil" to setOf("ta", "tam", "tamil"), "malayalam" to setOf("ml", "mal", "malayalam"), "kannada" to setOf("kn", "kan", "kannada"),
        "french" to setOf("fr", "french"), "spanish" to setOf("es", "spanish"), "arabic" to setOf("ar", "arabic"),
    )
    private val YEAR = Regex("\\b(19[2-9]\\d|20[0-4]\\d)\\b")
    // "EN - ", "|TE| ", "[HI] ", "4K-EN: "
    private val PREFIX = Regex("^\\s*(?:[\\[|(┃]\\s*([A-Za-z0-9 +-]{2,10}?)\\s*[]|)┃]|([A-Z0-9]{2,5}(?:[ -][A-Z0-9]{2,4})?)\\s*(?:[-:|]\\s|\\|))\\s*[-:|]?\\s*")
    private val EXTRA = Regex("[\\[({][^\\])}]*[\\])}]")
    private val NOISE = Regex("\\b(?:4k|uhd|fhd|hd|sd|hdr|hdr10|hevc|x265|x264|1080p|720p|2160p|multi|dual audio|dubbed|subbed|subs|web ?dl|bluray|extended|remastered)\\b")
    private val NUMBERS = mapOf("one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10",
        "ii" to "2", "iii" to "3", "iv" to "4", "vi" to "6", "vii" to "7", "viii" to "8")

    fun wish(said: String, year: String? = null, season: Int? = null, episode: Int? = null, kind: String = ""): Wish {
        var t = said.trim()
        var language: String? = null
        Regex("(?i)\\s+(?:in|with) (${LANGUAGES.keys.joinToString("|")})(?: audio)?$").find(t)?.let { language = it.groupValues[1].lowercase(Locale.US); t = t.substring(0, it.range.first) }
        var y = year
        // "Dune 2021", but "1917" and "2012" are whole titles.
        if (y == null) Regex("\\s+(?:from |of )?\\(?(19[2-9]\\d|20[0-4]\\d)\\)?$").find(t)?.let { if (it.range.first > 0) { y = it.groupValues[1]; t = t.substring(0, it.range.first) } }
        return Wish(t, y, language, season, episode, kind)
    }

    /** Letters and digits only, small, without the marks a service puts around a title. */
    fun plain(name: String): String {
        var t = name
        PREFIX.find(t)?.let { if (it.range.last + 1 < t.length) t = t.substring(it.range.last + 1) }
        t = EXTRA.replace(t, " ")
        return words(NOISE.replace(t.lowercase(Locale.US), " ")).joinToString(" ")
    }

    private fun words(s: String): List<String> {
        val l = Normalizer.normalize(s.lowercase(Locale.US), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").replace("&", " and ").replace(Regex("['’`]"), "")
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.map { NUMBERS[it] ?: it }.filter { it != "part" && it != "and" && it != "chapter" }
        return if (l.size > 1 && l[0] in setOf("the", "a", "an")) l.drop(1) else l
    }

    fun language(name: String, category: String?): String? {
        val m = PREFIX.find(name)
        val marks = ((m?.value ?: "") + " " + (EXTRA.findAll(name).joinToString(" ") { it.value })).lowercase(Locale.US).split(Regex("[^a-z]+")).toSet()
        for ((k, v) in LANGUAGES) if (marks.any { it in v }) return k
        val c = (category ?: "").lowercase(Locale.US).split(Regex("[^a-z]+")).toSet()
        for ((k, v) in LANGUAGES) if (c.any { it.length > 2 && it in v }) return k
        return null
    }

    private fun edits(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) { val n = IntArray(b.length + 1); n[0] = i; for (j in 1..b.length) n[j] = minOf(row[j] + 1, n[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1); row = n }
        return row[b.length]
    }

    /** 0 to 100 for the title alone. 100 is the same title; under 60 is something else. */
    fun fits(asked: String, name: String): Int {
        val a = words(asked).joinToString(" ")
        val full = plain(name)
        if (a.isEmpty() || full.isEmpty()) return 0
        // A year that is not in brackets does not belong to the title, unless it is all there is.
        val b = Regex(" (?:19[2-9]\\d|20[0-4]\\d)$").replace(full, "")
        if (a == b || a == full) return 100
        if (a.replace(" ", "") == b.replace(" ", "")) return 98
        val x = a.split(" "); val y = b.split(" ")
        // "Dune 1" and "Dune 2" are different films.
        val n = { l: List<String> -> l.filter { it.all(Char::isDigit) }.toSet() }
        val numbers = n(x) == n(y)
        // What was heard can be a letter or two off.
        val e = edits(a, b)
        if (numbers && e <= maxOf(1, a.length / 7) && a.length > 3) return 92 - e * 3
        // "It" and "Up" are titles, but not a reason to play every title with that word in it.
        if (a.replace(" ", "").length < 4) return 0
        val heard = x.count { w -> y.any { it == w || w.length > 4 && edits(w, it) <= 1 } }
        // "Mission Impossible Fallout" for "Mission: Impossible - Fallout" is the same; "Avatar" for "Avatar: The Way of Water" is a guess.
        if (heard == x.size) return (if (b.startsWith("$a ")) 80 else 72) - minOf(20, (y.size - x.size) * 3)
        return if (x.size > 2 && heard >= x.size - 1 && numbers) 62 else 0
    }

    /** The best first. Among the same titles: the asked language or year, then a preferred language, then the newer one. */
    fun <T> find(w: Wish, all: List<T>, name: (T) -> String, year: (T) -> String?, category: (T) -> String?, liked: List<String> = listOf("english", "telugu")): List<Hit<T>> {
        val hits = ArrayList<Pair<Hit<T>, Int>>()
        for (i in all) {
            val n = name(i)
            var s = fits(w.title, n)
            if (s < 60) continue
            val y = year(i)?.let { YEAR.find(it)?.value } ?: YEAR.findAll(n).lastOrNull()?.value
            if (w.year != null) s += if (y == w.year) 12 else if (y == null) 0 else -25
            val l = language(n, category(i))
            if (w.language != null) s += if (l == w.language) 12 else if (l == null) -2 else -20
            else if (l != null) s += when (liked.indexOf(l)) { 0 -> 3; 1 -> 2; -1 -> -3; else -> 1 }
            if (s >= 60) hits += Hit(i, n, s) to (y?.toInt() ?: 0)
        }
        return hits.sortedWith(compareByDescending<Pair<Hit<T>, Int>> { it.first.score }.thenByDescending { it.second }).map { it.first }
    }
}
