package com.haloapps.pilot

import android.content.Context
import com.haloapps.downloader.data.Category
import com.haloapps.downloader.data.FileTypes
import com.haloapps.downloader.data.LinkItem
import com.haloapps.downloader.data.PageScanner
import com.haloapps.downloader.data.buildClient
import com.haloapps.downloader.data.formatBytes
import com.haloapps.downloader.data.hostOf
import com.haloapps.downloader.data.saveToDownloads
import com.haloapps.downloader.security.FileSource
import com.haloapps.downloader.security.SecurityStore
import com.haloapps.downloader.security.ThreatScanner
import com.haloapps.downloader.security.Verdict
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Finds and downloads files with the code of the user's Halo Downloader (package com.haloapps.downloader, copied from its repository).
 * What is new here: a download that fails is looked into and tried again in another way, and it says what it did.
 */
object Fetch {
    private const val PHONE = "Mozilla/5.0 (Linux; Android 14; SM-S928W) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val DESK = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val client: OkHttpClient by lazy { buildClient(PHONE).newBuilder().readTimeout(45, TimeUnit.SECONDS).build() }

    /** What came of it. `log`: what was tried, for Claude and for the page with problems. */
    class Got(@JvmField val saved: List<String>, @JvmField val failed: List<String>, @JvmField val say: String, @JvmField val log: String)

    /** Everything on a page that can be downloaded. `html`: the page as the browser has it, or null to load it here. Not on the main thread. */
    @JvmStatic
    @Throws(IOException::class)
    fun find(url: String, html: String?, title: String?, seen: List<String>, follow: Boolean): List<LinkItem> = runBlocking {
        val s = PageScanner(client)
        val r = if (html == null) s.scan(url, follow, false) { } else s.scanHtml(html, url, title, seen, follow, false, { })
        r.items.filter { it.category != Category.PAGE }
    }

    /** One line a file, numbered, for Claude. */
    @JvmStatic
    fun list(l: List<LinkItem>): String = l.withIndex().joinToString("\n") { (i, x) -> "[${i + 1}] ${x.category.label}: ${x.fileName}" + (if (x.sizeBytes > 0) ", ${formatBytes(x.sizeBytes)}" else "") + (if (x.label.isBlank() || x.label == x.fileName) "" else " — ${x.label.take(70)}") }

    private class Tries(val log: StringBuilder) { fun say(t: String) { log.append("  ").append(t).append('\n'); Brain.log("fetch: $t") } }

    /** Downloads into Download/Downloader/<site>. Not on the main thread. */
    @JvmStatic
    fun get(ctx: Context, items: List<LinkItem>, note: java.util.function.Consumer<String>): Got {
        val saved = ArrayList<String>()
        val failed = ArrayList<String>()
        val log = StringBuilder()
        val bad = ArrayList<String>()
        for ((i, item) in items.withIndex()) {
            if (Thread.currentThread().isInterrupted) break
            note.accept(if (items.size == 1) "Downloading ${item.fileName}" else "Downloading ${i + 1} of ${items.size}")
            log.append(item.fileName).append(" from ").append(hostOf(item.url)).append('\n')
            val t = Tries(log)
            val f = File.createTempFile("get", ".part", (ctx.externalCacheDir ?: ctx.cacheDir))
            try {
                val got = one(item, f, t)
                if (got == null) { failed += item.fileName; continue }
                val name = FileTypes.sanitize(got.fileName)
                val report = runBlocking { ThreatScanner(ctx, SecurityStore(ctx)).scan(FileSource(f, name), false) }
                if (report.verdict == Verdict.DANGEROUS) { t.say("not kept: " + report.findings.joinToString("; ") { it.text }.take(300)); bad += name; failed += name; continue }
                val folder = "Downloader/" + FileTypes.sanitize(hostOf(item.referer.ifBlank { item.url }).ifBlank { "files" })
                if (!saveToDownloads(ctx, f, folder, name, got.mimeType ?: "")) { t.say("could not be written to Downloads: is there room?"); failed += name; continue }
                t.say("saved, ${formatBytes(f.length())}" + if (report.verdict == Verdict.CLEAN) "" else ", but be careful: " + report.findings.joinToString("; ") { it.text }.take(200))
                saved += name
            } catch (e: InterruptedException) { Thread.currentThread().interrupt(); failed += item.fileName
            } catch (e: Exception) { t.say("$e"); failed += item.fileName } finally { f.delete() }
        }
        val say = buildString {
            if (saved.isNotEmpty()) append(if (saved.size == 1) "${saved[0]} is downloaded." else "${saved.size} files are downloaded.").append(" They are in Downloads, in the folder Downloader.")
            if (saved.size == 1) replace(0, length, "${saved[0]} is downloaded. It is in Downloads, in the folder Downloader.")
            if (bad.isNotEmpty()) append(" I did not keep ${bad.joinToString(", ")}, because the virus check found something in it.")
            val rest = failed.size - bad.size
            if (rest > 0) append(if (saved.isEmpty() && items.size == 1) "I tried it in every way I know, but the download did not work." else " $rest did not work.")
        }.trim()
        return Got(saved, failed, say, log.toString())
    }

    private sealed class Came {
        class Whole(val item: LinkItem) : Came()
        class Page(val html: String, val url: String) : Came()
        class Refused(val code: Int) : Came()
        class Broken(val why: String) : Came()
    }

    /** Tries until it is there, each time after looking at what went wrong. */
    private fun one(first: LinkItem, f: File, t: Tries): LinkItem? {
        var item = first
        var referer = item.referer
        var agent = PHONE
        val done = HashSet<String>()
        var waits = 0
        fun fresh(what: String) = done.add(what)
        for (n in 1..12) {
            when (val c = ask(item, referer, agent, f)) {
                is Came.Whole -> { if (n > 1) t.say("that worked"); return c.item }
                is Came.Refused -> {
                    f.delete()
                    val root = Regex("^https?://[^/]+").find(item.url)?.value + "/"
                    when {
                        c.code in setOf(401, 403, 406) && referer.isBlank() && fresh("referer") -> { referer = first.referer.ifBlank { root }; t.say("refused (${c.code}): asking again as coming from the site itself") }
                        c.code in setOf(401, 403, 406) && referer != root && fresh("root") -> { referer = root; t.say("refused (${c.code}): asking again as coming from ${hostOf(root)}") }
                        c.code in setOf(401, 403, 406, 400) && fresh("desk") -> { agent = DESK; t.say("refused (${c.code}): asking again as a computer") }
                        c.code in setOf(403, 404, 410) && first.referer.isNotBlank() && fresh("again") -> {
                            val now = again(first, t)
                            if (now == null) { t.say("the server says ${c.code}, and the page has no newer link for it"); return null }
                            item = now; agent = PHONE; referer = now.referer; t.say("the link was out of date: the page has a new one")
                        }
                        c.code == 416 && fresh("range") -> t.say("starting over")
                        (c.code == 429 || c.code >= 500) && waits < 3 -> { waits++; val s = longArrayOf(3, 8, 20)[waits - 1]; t.say("the server is busy (${c.code}): trying again in $s seconds"); Thread.sleep(s * 1000) }
                        else -> { t.say("the server says ${c.code}" + if (c.code == 401 || c.code == 403) ": it probably needs a sign-in in Halo's browser" else ""); return null }
                    }
                }
                is Came.Broken -> {
                    if (++waits > 5) { t.say("gave up: ${c.why}"); return null }
                    t.say("${c.why}: " + if (f.length() > 0) "going on from ${formatBytes(f.length())}" else "trying again")
                    Thread.sleep(1500L * waits)
                }
                is Came.Page -> {
                    f.delete()
                    if (!fresh("page " + c.url) || done.count { it.startsWith("page ") } > 3) { t.say("it only leads to web pages"); return null }
                    val on = find(c.url, c.html, null, emptyList(), false)
                    val ext = FileTypes.extOf(first.fileName)
                    val next = on.filter { it.url != item.url }.let { l -> l.firstOrNull { it.fileName.equals(first.fileName, true) } ?: l.firstOrNull { ext.isNotEmpty() && FileTypes.extOf(it.fileName) == ext } ?: l.firstOrNull { it.category == Category.LINK } ?: l.singleOrNull { it.category != Category.IMAGE } }
                    if (next == null) { t.say("a web page came instead of the file, without a download on it"); return null }
                    t.say("a web page came instead of the file: going on with ${next.fileName} on it")
                    item = next; referer = c.url
                }
            }
        }
        t.say("gave up after 12 tries")
        return null
    }

    private fun again(first: LinkItem, t: Tries): LinkItem? {
        val l = try { find(first.referer, null, null, emptyList(), false) } catch (e: IOException) { t.say("the page itself does not load: ${e.message}"); return null }
        fun bare(n: String) = n.substringBeforeLast('.').lowercase().replace(Regex("[\\d_-]+"), "")
        return l.firstOrNull { it.url != first.url && it.fileName.equals(first.fileName, true) } ?: l.firstOrNull { it.url != first.url && first.label.isNotBlank() && it.label.equals(first.label, true) }
            ?: l.firstOrNull { it.url != first.url && bare(it.fileName).length > 3 && bare(it.fileName) == bare(first.fileName) && FileTypes.extOf(it.fileName) == FileTypes.extOf(first.fileName) }
    }

    private fun ask(item: LinkItem, referer: String, agent: String, f: File): Came {
        val have = if (f.exists()) f.length() else 0
        try {
            val b = Request.Builder().url(item.url).header("User-Agent", agent).header("Accept", "*/*").header("Accept-Language", "en-US,en;q=0.9").header("Accept-Encoding", "identity")
            if (referer.isNotBlank()) b.header("Referer", referer)
            if (have > 0) b.header("Range", "bytes=$have-")
            client.newCall(b.build()).execute().use { r ->
                if (!r.isSuccessful) return Came.Refused(r.code)
                val type = r.header("Content-Type")
                val body = r.body ?: return Came.Broken("nothing came")
                val attached = r.header("Content-Disposition")?.contains("attachment", true) == true
                val ext = FileTypes.extOf(item.fileName)
                val page = type?.contains("text/html", true) == true && !attached && ext !in setOf("html", "htm")
                if (page) return Came.Page(body.source().let { it.request(3L shl 20); it.buffer.snapshot(minOf(it.buffer.size, 3L shl 20).toInt()).utf8() }, r.request.url.toString())
                val on = r.code == 206 && have > 0
                val whole = if (body.contentLength() < 0) -1 else body.contentLength() + if (on) have else 0
                if (whole > 0 && (f.parentFile?.usableSpace ?: Long.MAX_VALUE) < whole * 2) return Came.Broken("there is not enough room for ${formatBytes(whole)}")
                java.io.FileOutputStream(f, on).use { o -> body.byteStream().use { i -> val buf = ByteArray(1 shl 16); while (true) { if (Thread.currentThread().isInterrupted) throw InterruptedException(); val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n) } } }
                if (whole > 0 && f.length() < whole) return Came.Broken("the connection broke off")
                if (f.length() == 0L) return Came.Broken("an empty file came")
                val head = f.inputStream().use { val h = ByteArray(1024); val n = it.read(h); String(h, 0, maxOf(0, n), Charsets.ISO_8859_1) }
                // Some servers send a page with an error in it and call it a file.
                if (ext in setOf("pdf", "zip", "docx", "xlsx", "pptx", "apk", "jpg", "png", "mp4", "mp3", "epub") && Regex("(?is)^\\s*(<!doctype html|<html)").containsMatchIn(head)) return Came.Page(f.readText().take(3 shl 20), r.request.url.toString())
                if (ext == "pdf" && !head.contains("%PDF")) { f.delete(); return Came.Broken("what came is not a PDF") }
                val named = FileTypes.refine(item, type, r.header("Content-Disposition"), f.length())
                return Came.Whole(named)
            }
        } catch (e: java.net.UnknownHostException) { return Came.Broken("the site ${hostOf(item.url)} was not found")
        } catch (e: java.net.SocketTimeoutException) { return Came.Broken("the server did not answer in time")
        } catch (e: javax.net.ssl.SSLException) { return Came.Broken("the secure connection failed")
        } catch (e: IOException) { return Came.Broken(e.message ?: "the connection broke off")
        } catch (e: IllegalArgumentException) { return Came.Refused(400) }
    }
}
