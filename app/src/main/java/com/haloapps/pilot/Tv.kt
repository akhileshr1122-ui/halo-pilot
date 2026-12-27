package com.haloapps.pilot

import android.content.Context
import com.halo.remote.core.Adb
import com.halo.remote.core.ConnState
import com.halo.remote.core.CredentialStore
import com.halo.remote.core.Discovery
import com.halo.remote.core.Key
import com.halo.remote.core.Platform
import com.halo.remote.core.StreamingApp
import com.halo.remote.core.TvDevice
import com.halo.remote.core.TvDriver
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Controls TVs over the home Wi-Fi, without internet and without opening an app. The protocols are the ones of the user's
 * OneBeam app (package com.halo.remote.core, copied unchanged from its repository). The TV is asked once to allow this.
 */
object Tv {
    /** What to tell the user. `code`: the TV shows a code that has to be given to `code()`. */
    /** `more`: what is left to do by looking at the TV, as a task for Claude. `picture`: what the TV shows now. */
    class Said(@JvmField val good: Boolean, @JvmField val text: String, @JvmField val code: Boolean = false, @JvmField val more: String = "", @JvmField val picture: android.graphics.Bitmap? = null)

    private class Keys(c: Context) : CredentialStore {
        private val p = c.getSharedPreferences("tv", Context.MODE_PRIVATE)
        override val identityFile = File(c.filesDir, "tv.p12")
        override fun get(key: String): String? = p.getString(key, null)
        override fun put(key: String, value: String?) { p.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("tvs", Context.MODE_PRIVATE)

    /** The TVs of this home, the last used one first. */
    private fun saved(c: Context): List<TvDevice> = (prefs(c).getString("list", "") ?: "").split("\n").mapNotNull {
        val x = it.split("\t")
        if (x.size < 3) null else Platform.of(x[1])?.let { p -> TvDevice(x[0], p, x[2]) }
    }
    private fun save(c: Context, l: List<TvDevice>) = prefs(c).edit().putString("list", l.joinToString("\n") { "${it.host}\t${it.platform.name}\t${it.name.replace(Regex("\\s+"), " ")}" }).apply()

    @JvmStatic fun names(c: Context): List<String> = saved(c).map { it.name }
    @JvmStatic fun forget(c: Context) { close(); synchronized(this) { links.values.forEach { it.close() }; links.clear() }; prefs(c).edit().clear().apply() }

    private fun address(c: Context): String? {
        val m = c.getSystemService(android.net.ConnectivityManager::class.java)
        // With mobile data as the main way out, the Wi-Fi can still be there beside it.
        for (n in m.allNetworks) {
            val k = m.getNetworkCapabilities(n) ?: continue
            if (!k.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) && !k.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            if (k.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue
            m.getLinkProperties(n)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.let { return it.hostAddress }
        }
        return null
    }

    /** Looks for TVs in the home. Takes about eight seconds. Null when there is no Wi-Fi. */
    private fun search(c: Context): List<TvDevice>? {
        val ip = address(c) ?: return null
        val got = LinkedHashMap<String, TvDevice>()
        // The phone itself can look like one, when it allows debugging over Wi-Fi.
        val me = java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.mapNotNull { it.hostAddress }.toSet()
        Discovery(ip).run { synchronized(got) { if (it.host !in me || BuildConfig.DEBUG) got[it.host] = it.copy(name = it.name.replace("TV TV", "TV")) } }
        // The tests use the test phone as its own Fire TV; the pretended one is the one to press buttons on.
        if (BuildConfig.DEBUG) me.forEach { h -> got.remove(h)?.let { got[h] = it } }
        Brain.log("tv: found " + got.values.joinToString { "${it.name} (${it.platform.short})" })
        val all = synchronized(got) { got.values.toList() }
        // An address can change; the same name is the same TV.
        val old = saved(c).filter { o -> all.none { it.host == o.host || it.name == o.name && it.platform == o.platform } }
        save(c, all + old)
        return all
    }

    private fun fits(d: TvDevice, which: String): Boolean {
        if (which.isBlank()) return true
        val n = (d.name + " " + d.platform.label + " " + d.platform.short + " " + (d.brand ?: "")).lowercase()
        return which.lowercase().split(" ").filter { it.length > 1 && it !in setOf("tv", "the", "my") }.all { n.contains(it) }
    }

    /** Counts the orders: an older one gives up when there is a newer one. */
    @JvmField @Volatile var turn = 0
    @Volatile private var mine = 0

    private var driver: TvDriver? = null
    private var used = 0L
    private fun close() { driver?.close(); driver = null }

    private val APPS = mapOf("netflix" to StreamingApp.NETFLIX, "youtube" to StreamingApp.YOUTUBE, "prime video" to StreamingApp.PRIME, "hotstar" to StreamingApp.HOTSTAR, "disney" to StreamingApp.DISNEY,
        "hbo max" to StreamingApp.HBO_MAX, "spotify" to StreamingApp.SPOTIFY, "apple tv" to StreamingApp.APPLE_TV, "zee5" to StreamingApp.ZEE5, "sonyliv" to StreamingApp.SONYLIV)

    private fun word(k: Key) = when (k) {
        Key.VOL_UP -> "Volume up"; Key.VOL_DOWN -> "Volume down"; Key.MUTE -> "Mute"; Key.POWER -> "Power"; Key.PLAY_PAUSE -> "Play or pause"; Key.CH_UP -> "Next channel"; Key.CH_DOWN -> "Previous channel"
        Key.OK -> "Select"; Key.INPUT -> "Input"; else -> k.name.lowercase().replaceFirstChar { it.uppercase() }
    }

    /**
     * `what`: key:VOL_UP, app:netflix, channel:205, text:hello or find. `which`: words of the TV's name, or empty for the last one.
     * `note` is called when the user has to do something on the TV. Not on the main thread.
     */
    @JvmStatic
    @Synchronized
    fun send(c: Context, what: String, times: Int, which: String, note: java.util.function.Consumer<String>): Said {
        mine = turn
        if (what == "find") {
            close()
            val l = search(c) ?: return Said(false, "This phone is not on Wi-Fi, so I can't reach a TV.")
            return if (l.isEmpty()) Said(false, "I found no TV. It has to be on, and on the same Wi-Fi as this phone.") else Said(true, "I found " + l.joinToString(" and ") { it.name } + ".")
        }
        if (address(c) == null) return Said(false, "This phone is not on Wi-Fi, so I can't reach the TV.")
        if (what.startsWith("watch:")) return watch(c, what.substringAfter(':'), which, note)
        if (what.startsWith("eyes:")) return eyes(c, what.substringAfter(':'), which, note)
        var d = saved(c).firstOrNull { fits(it, which) }
        if (d == null) {
            note.accept("Looking for your TV")
            d = search(c)?.firstOrNull { fits(it, which) } ?: return Said(false, "I found no " + (if (which.isBlank()) "TV" else "TV called $which") + ". It has to be on, and on the same Wi-Fi as this phone.")
        }
        var r = press(c, d, what, times, note)
        if (!r.good && !r.code && r.text.startsWith("Can't reach")) {
            // It may have a new address since last time.
            val again = search(c)?.firstOrNull { it.name == d.name || it.platform == d.platform }
            if (again != null && again.host != d.host) { d = again; r = press(c, d, what, times, note) }
        }
        return r
    }

    /** The Wi-Fi itself, for a phone that sends everything else over mobile data. */
    private fun wifi(c: Context): android.net.Network? {
        val m = c.getSystemService(android.net.ConnectivityManager::class.java)
        return m.allNetworks.firstOrNull { n -> m.getNetworkCapabilities(n)?.let { it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) } == true }
    }

    /** What the user can do about a Fire TV that does not answer. */
    private class Away(say: String) : java.io.IOException(say)

    /**
     * One lasting connection to a Fire TV, for everything that is asked of it. A new one for every button wears the old Fire TVs out:
     * after some dozens, and with a film playing, they take no more.
     */
    private class Link(val c: Context, val host: String) {
        class Msg(val cmd: Int, val a: Int, val b: Int, val data: ByteArray)
        private val s = connect()
        private val i = java.io.DataInputStream(s.getInputStream().buffered(1 shl 16))
        private val o = s.getOutputStream()
        private var last = 0
        /** Whether the TV has taken the last command. Then it must not be sent once more. */
        var taken = false
        var used = 0L

        private fun connect(): java.net.Socket {
            var why = ""
            // With a film on, a small Fire TV can take its time. The second try goes the phone's usual way, not straight over the Wi-Fi.
            for ((n, wait) in listOf(4000, 5000, 9000).withIndex()) {
                if (turn != mine) throw Away("There is a newer order.")
                val s = java.net.Socket()
                try {
                    if (n != 1) try { wifi(c)?.bindSocket(s) } catch (e: java.io.IOException) { Brain.log("tv link: not bound: $e") }
                    s.connect(java.net.InetSocketAddress(host, 5555), wait); s.tcpNoDelay = true
                    if (n > 0) Brain.log("tv link: worked at try ${n + 1}")
                    return s
                } catch (e: java.io.IOException) {
                    try { s.close() } catch (x: java.io.IOException) { }
                    why = e.toString(); Brain.log("tv link: $host, try ${n + 1}: $why")
                    Thread.sleep(700)
                }
            }
            throw Away(if (why.contains("refused")) "It is on, but it refuses my connection. Turn ADB debugging off and on again on the TV: Settings, My Fire TV, Developer options."
                else if (alive(c, host)) "It is on, but it no longer answers me. Turn ADB debugging off and on once, or restart the Fire TV."
                else "It does not answer. Is it on, and on the same Wi-Fi?")
        }

        private fun send(cmd: Int, a: Int, b: Int, data: ByteArray = ByteArray(0)) { o.write(Adb.pack(cmd, a, b, data)); o.flush() }
        private fun read(): Msg {
            val h = ByteArray(24); i.readFully(h)
            val b = java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val cmd = b.int; val x = b.int; val y = b.int; val n = b.int
            if (n < 0 || n > 1 shl 21) throw java.io.IOException("The Fire TV answered something strange.")
            return Msg(cmd, x, y, ByteArray(n).also { i.readFully(it) })
        }

        fun greet(note: java.util.function.Consumer<String>) {
            val me = com.halo.remote.core.ClientIdentity.loadOrCreate(Keys(c).identityFile)
            s.soTimeout = 15_000
            send(Adb.CNXN, Adb.VERSION, 1 shl 18, "host::\u0000".toByteArray())
            var tried = 0
            while (true) {
                val m = read()
                if (m.cmd == Adb.CNXN) break
                if (m.cmd != Adb.AUTH || m.a != 1) continue
                when (tried++) {
                    0 -> send(Adb.AUTH, 2, 0, com.halo.remote.core.AdbCrypto.signToken(me.privateKey, m.data))
                    1 -> { send(Adb.AUTH, 3, 0, com.halo.remote.core.AdbCrypto.androidPublicKey(me.publicKey, "halo@remote") + byteArrayOf(0)); note.accept("On your TV, tick “Always allow” and choose OK"); s.soTimeout = 60_000 }
                    else -> throw java.io.IOException("The Fire TV refused the connection.")
                }
            }
        }

        /** `most`: how long it may be silent, in milliseconds. */
        fun ask(command: String, most: Int): ByteArray {
            taken = false
            val id = ++last
            s.soTimeout = most
            send(Adb.OPEN, id, 0, ("$command\u0000").toByteArray())
            val all = java.io.ByteArrayOutputStream()
            while (true) {
                val m = read()
                if (m.b != id) { if (m.cmd == Adb.WRTE) send(Adb.CLSE, m.b, m.a); continue }  // The rest of an older one.
                taken = true
                if (m.cmd == Adb.CLSE) { send(Adb.CLSE, id, m.a); used = android.os.SystemClock.uptimeMillis(); return all.toByteArray() }
                if (m.cmd == Adb.WRTE) { if (all.size() < 12 shl 20) all.write(m.data); send(Adb.OKAY, id, m.a) }
            }
        }
        fun close() { try { s.close() } catch (e: java.io.IOException) { } }
    }

    /** Whether anything at all is at that address, asked in the ways a Fire TV answers. */
    private fun alive(c: Context, host: String): Boolean {
        for (port in listOf(8009, 8008, 60000)) java.net.Socket().use { s ->
            try { wifi(c)?.bindSocket(s) } catch (e: java.io.IOException) { }
            try { s.connect(java.net.InetSocketAddress(host, port), 1500); return true } catch (e: java.net.ConnectException) { if (e.toString().contains("refused", true)) return true } catch (e: java.io.IOException) { }
        }
        return try { java.net.InetAddress.getByName(host).isReachable(1500) } catch (e: java.io.IOException) { false }
    }

    private val links = HashMap<String, Link>()
    private var tidy: java.util.Timer? = null
    private fun unlink(host: String) { links.remove(host)?.close() }
    /** After five minutes without a word the connection is given back. */
    private fun tidyLater() {
        tidy?.cancel()
        tidy = java.util.Timer(true).also { t -> t.schedule(object : java.util.TimerTask() { override fun run() { synchronized(Tv) { if (tidy === t) { links.values.forEach { it.close() }; links.clear() } }; t.cancel() } }, 300_000) }
    }

    /** One command in the shell of a Fire TV, with its answer. The remote's own connection only sends. */
    private fun shell(c: Context, host: String, command: String, note: java.util.function.Consumer<String>): String = String(ask(c, host, "shell:$command", note), Charsets.UTF_8)
    private fun ask(c: Context, host: String, command: String, note: java.util.function.Consumer<String>, most: Int = 75_000): ByteArray {
        tidyLater()
        for (again in 0..1) {
            val old = links[host]
            val l = old ?: Link(c, host).also { try { it.greet(note) } catch (e: java.io.IOException) { it.close(); throw if (e is java.net.SocketTimeoutException) Away("It no longer answers me. Turn ADB debugging off and on once, or restart the Fire TV.") else e }; links[host] = it; Brain.log("tv link: open to $host") }
            try { return l.ask(command, most) } catch (e: java.io.IOException) {
                unlink(host)
                // A connection from before may have been cut in the meantime. A command that has arrived is never given twice.
                if (old == null || l.taken || again == 1) throw if (e is java.net.SocketTimeoutException) java.io.IOException("The Fire TV did not answer in time.") else e
                Brain.log("tv link: was cut ($e), opens again")
            }
        }
        throw java.io.IOException("The Fire TV did not answer.")
    }

    /** What is running on the TV: "playing" with sound, "player" when one is open but silent, or "". */
    private fun plays(c: Context, d: TvDevice, front: String, note: java.util.function.Consumer<String>): String {
        if (!Regex("(?i).*(player|playback|video).*").matches(front.substringAfter(' '))) return ""
        // While sound comes out, the output is not on standby. This is the same in all versions of Fire OS.
        val x = shell(c, d.host, "dumpsys media.audio_flinger | grep -i standby: | head -8", note)
        return if (Regex("(?i)standby:\\s*(no|0)\\b").containsMatchIn(x)) "playing" else "player"
    }

    /** Halo TV comes in more than one app: on its own, in Halo and in Duet. Each with the part of it that can be asked for a film, from which version on. */
    private class App(val id: String, val part: String, val from: Int, val flags: String)
    private val HALOS = listOf(App("com.halo.tv", "com.halo.tv/.MainActivity -a com.halo.tv.ASK", 9, "0x24000000"),
        App("com.haloapps.halo", "com.haloapps.halo/com.haloapps.duet.halotv.AskActivity", 0, "0x18000000"),
        App("com.haloapps.duet", "com.haloapps.duet/com.haloapps.duet.halotv.AskActivity", 0, "0x18000000"))

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** The Fire TVs, the one where Halo TV was found before first. */
    private fun fires(c: Context, which: String): List<TvDevice> {
        val all = saved(c).filter { it.platform == Platform.FIRE_TV }
        val named = all.filter { fits(it, which) }
        val last = prefs(c).getString("halo", "")
        return named.ifEmpty { all }.sortedByDescending { it.name == last }
    }

    /** What one Fire TV said about Halo TV. `has`: its apps with Halo TV. `answer`: what Halo TV itself replied. */
    private class Asked(val d: TvDevice, val has: List<String>, val answer: String?)

    private fun askOne(c: Context, d: TvDevice, title: String, more: String, note: java.util.function.Consumer<String>): Asked {
        val id = "a" + java.lang.Long.toString(System.currentTimeMillis(), 36)
        // An app that is there but cannot be asked yet says "Error", and the next one gets its turn.
        val script = StringBuilder("input keyevent 224; ")
        for (a in HALOS) script.append("v=$(dumpsys package ${a.id} | grep -m1 versionCode=); if [ -n \"\$v\" ]; then echo HAS ${a.id} \$v; v=\${v#*versionCode=}; v=\${v%% *}; if [ \"\$v\" -ge ${a.from} ]; then " +
            "o=$(am start -f ${a.flags} -n ${a.part} --es ask ${q(title)} --es id $id$more 2>&1); case \"\$o\" in *rror*|*xception*|*enial*) echo OLD ${a.id};; *) " +
            "i=0; while [ \$i -lt 60 ]; do r=$(logcat -d -s HaloTVAsk:I | grep $id); if [ -n \"\$r\" ]; then echo \"\$r\"; case \"\$r\" in *login*) break;; *) exit;; esac; fi; sleep 1; i=\$((i+1)); done;; esac; fi; fi; ")
        script.append("pm list packages | grep -iE 'halo|duet'")
        val r = shell(c, d.host, script.toString(), note)
        Brain.log("halo tv on ${d.name}: " + r.trim().replace("\n", " / ").take(500))
        val has = r.lineSequence().filter { it.startsWith("HAS ") }.map { it.split(" ")[1] }.toList()
        // A login that is missing in one app does not matter when another one played it.
        val said = r.lineSequence().filter { it.contains("$id ") }.map { it.substringAfter("$id ").trim() }.toList()
        return Asked(d, has, said.firstOrNull { !it.startsWith("login") } ?: said.firstOrNull())
    }

    // ---- Looking at the TV and pressing its buttons, as a person on the couch does

    private val CODES = mapOf("up" to 19, "down" to 20, "left" to 21, "right" to 22, "ok" to 23, "enter" to 66, "back" to 4, "home" to 3, "menu" to 82, "play" to 126, "pause" to 127, "playpause" to 85, "forward" to 90, "rewind" to 89, "delete" to 67, "space" to 62)

    /** The picture on the TV, small enough to send. Null when the TV gives none, as with protected films. */
    private fun picture(c: Context, d: TvDevice, note: java.util.function.Consumer<String>): android.graphics.Bitmap? {
        val at = android.os.SystemClock.uptimeMillis()
        // Some never finish a picture while a film is on.
        val raw = try { ask(c, d.host, "exec:screencap -p", note, 12_000) } catch (e: java.io.IOException) { Brain.log("tv eyes: no picture: $e"); return null }
        val b = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size)
        Brain.log("tv eyes: ${raw.size / 1024} kB after ${android.os.SystemClock.uptimeMillis() - at} ms" + (if (b == null) ", no picture" else ""))
        if (b == null) return null
        val w = minOf(960, b.width)
        return android.graphics.Bitmap.createScaledBitmap(b, w, w * b.height / b.width, true)
    }
    private fun front(c: Context, d: TvDevice, note: java.util.function.Consumer<String>) =
        Regex("([a-zA-Z0-9_.]+)/([a-zA-Z0-9_.]+)").find(shell(c, d.host, "dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity|mFocusedActivity' | head -1", note))?.let { it.groupValues[1] + " " + it.groupValues[2].substringAfterLast('.') } ?: "unknown"

    /** Starts Halo TV afresh, gets past its logo, and types the title into its search. What was done, for whoever looks next. */
    private fun begin(c: Context, d: TvDevice, app: String, title: String, note: java.util.function.Consumer<String>): String {
        // Whatever it shows, a film too, is ended first: only from its beginning is it sure where the search is.
        shell(c, d.host, "input keyevent 224; am force-stop $app", note)
        note.accept("Opening Halo TV")
        shell(c, d.host, "monkey -p $app -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p $app 1", note)
        if (app != "com.haloapps.halo") { Thread.sleep(6000); return "I just opened it. Its logo may still be playing." }
        // Any button ends the logo and does nothing else. Search is the first of the tabs at the top.
        Thread.sleep(4500); shell(c, d.host, "input keyevent 19", note)
        Thread.sleep(2500)
        shell(c, d.host, "input keyevent 19 19 19 19 21 21 21 21 21 21 21 21 21 23", note)
        Thread.sleep(1200)
        note.accept("Searching for $title")
        shell(c, d.host, "input text ${q(typed(title))}", note)
        Thread.sleep(1800)
        return "I opened it, went to its search and typed the title. Look whether that worked."
    }
    /** As the TV's shell takes it: letters and numbers, spaces as %s. */
    private fun typed(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^A-Za-z0-9 ]"), " ").trim().replace(Regex(" +"), "%s").take(80)

    /** `x`: see, "keys up up ok", "type some words", "clear" or "open app". Always answers with what the TV shows after it. */
    private fun eyes(c: Context, x: String, which: String, note: java.util.function.Consumer<String>): Said {
        close()
        if (fires(c, which).isEmpty()) { note.accept("Looking for your Fire TV"); search(c) }
        val d = fires(c, which).firstOrNull() ?: return Said(false, "I can only see and work a Fire TV like this, and I found none. It has to be on, on the same Wi-Fi, with ADB debugging on.")
        try {
            val op = x.substringBefore(' '); val rest = x.substringAfter(' ', "")
            var wait = 0L
            when (op) {
                "see" -> { wait = rest.toLongOrNull()?.coerceIn(0, 10)?.times(1000) ?: 0 }
                "keys" -> {
                    val k = rest.lowercase().split(Regex("[ ,]+")).filter { it.isNotEmpty() }.take(40).map { CODES[it] ?: return Said(false, "There is no button \"$it\". There are: " + CODES.keys.joinToString(", ") + ".") }
                    if (k.isEmpty()) return Said(false, "Say which buttons.")
                    shell(c, d.host, "input keyevent " + k.joinToString(" "), note); wait = if (k.last() in listOf(23, 66, 4, 3)) 1800 else 700
                }
                "type" -> { val t = typed(rest); if (t.isEmpty()) return Said(false, "Only English letters and numbers can be typed on the TV."); shell(c, d.host, "input text ${q(t)}", note); wait = 1500 }
                "open" -> {
                    val name = rest.lowercase().trim()
                    val app = if (name.contains("halo") || name.contains("duet")) { val l = shell(c, d.host, "pm list packages", note); HALOS.map { it.id }.reversed().sortedBy { if (it == "com.haloapps.halo") 0 else 1 }.firstOrNull { l.contains("package:$it\n") || l.contains("package:$it\r") } } else if (name.matches(Regex("[a-z0-9_]+(?:\\.[a-z0-9_]+)+"))) name else null
                    if (app == null) return Said(false, "I don't know that app on the TV. Use home and the buttons.")
                    shell(c, d.host, "input keyevent 224; monkey -p $app -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p $app 1", note); wait = 6000
                }
                else -> return Said(false, "op can be see, keys, type or open.")
            }
            Thread.sleep(wait)
            var f = front(c, d, note); var on = plays(c, d, f, note)
            // A film from the internet takes some seconds until it runs.
            var n = 0
            var sure = false
            while (on != "" && !sure && n++ < 10) {
                // The click of a button is a sound too, for three seconds; a film goes on.
                val was = on
                Thread.sleep(if (was == "playing") 3600 else 2000); f = front(c, d, note); on = plays(c, d, f, note)
                sure = was == "playing" && on == "playing"
            }
            Brain.log("tv eyes: $x on ${d.name}: $f $on")
            if (on == "playing") return Said(true, "The film is PLAYING on ${d.name} now: a player is in front ($f) and its sound is on. No picture is needed.")
            val p = picture(c, d, note)
            return Said(true, "In front on ${d.name}: $f." + (if (p == null) " The TV gives no picture now; a player with a protected film does that." else " The picture shows the TV now."), picture = p)
        } catch (e: java.io.IOException) { return Said(false, e.message ?: "The Fire TV did not answer.") }
    }

    /** Has Halo TV on the Fire TV look for a film, series or channel and play it, in whichever of its apps and on whichever TV it is. */
    private fun watch(c: Context, x: String, which: String, note: java.util.function.Consumer<String>): Said {
        val (title, season, episode) = x.split("|").let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) }
        val more = (season.toIntOrNull()?.let { " --ei season $it" } ?: "") + (episode.toIntOrNull()?.let { " --ei episode $it" } ?: "")
        var trouble = ""
        val asked = ArrayList<Asked>()
        fun round(tvs: List<TvDevice>): Asked? {
            for (d in tvs) {
                if (asked.any { it.d.host == d.host }) continue
                val a = try { askOne(c, d, title, more, note) } catch (e: java.io.IOException) { trouble = (e.message ?: "It does not answer."); Brain.log("halo tv: ${d.name}: $trouble"); continue }
                asked.add(a)
                if (a.has.isNotEmpty()) return a
            }
            return null
        }
        close()
        if (fires(c, which).isEmpty()) { note.accept("Looking for your Fire TV"); search(c) }
        if (fires(c, which).isEmpty()) return Said(false, "I can't find your Fire TV. It has to be on, on the same Wi-Fi, with ADB debugging on.")
        note.accept("Asking Halo TV for $title")
        var got = round(fires(c, which))
        // Perhaps it is on another TV, one that was off or not known yet.
        // One that did not answer gets a second chance when the search sees it.
        if (got == null && turn == mine) {
            val seen = search(c)?.map { it.host }?.toSet() ?: emptySet()
            got = round(fires(c, which).filter { it.host in seen })
        }
        if (got == null && asked.isEmpty()) return Said(false, "I can't reach your Fire TV. $trouble")
        val d = got?.d ?: asked[0].d
        if (got != null) { prefs(c).edit().putString("halo", d.name).apply(); save(c, listOf(d) + saved(c).filter { it.id != d.id }) }
        val answer = got?.answer
        // Halo TV is there, but in a version that cannot be asked. Then it is done as a person would: open it, search, choose, by looking at the TV.
        if (got != null && answer == null) {
            val part = if (season.isEmpty() && episode.isEmpty()) "" else " (season ${season.ifEmpty { "1" }}, episode ${episode.ifEmpty { "1" }})"
            val app = got.has.firstOrNull { it != "com.halo.tv" } ?: got.has[0]
            val state = try { begin(c, d, app, title, note) } catch (e: java.io.IOException) { return Said(false, e.message ?: "The Fire TV did not answer.") }
            return Said(false, "Halo TV is open on ${d.name}, but I need Claude to find $title there, and Claude is not connected.", more = "On the Fire TV: play \"$title\"$part in Halo TV (app $app). $state")
        }
        // When there is no Halo TV that can play it, the phone finds the film with the same sign-in and has VLC on the TV play it.
        if ((answer == null || answer.startsWith("login")) && Films.signedIn(c)) {
            val f = Films.find(c, title, season.toIntOrNull() ?: 0, episode.toIntOrNull() ?: 0)
            val film = f.film ?: return Said(false, f.why)
            for (t in listOf(d) + asked.map { it.d }.filter { it.host != d.host }) {
                val o = try { shell(c, t.host, "am start -n org.videolan.vlc/.gui.video.VideoPlayerActivity -a android.intent.action.VIEW -d ${q(film.urls[0])} -t 'video/*' --es title ${q(film.name)} 2>&1", note) } catch (e: java.io.IOException) { continue }
                Brain.log("vlc on ${t.name}: " + (if (o.contains("Error")) "missing" else "started"))
                if (!o.contains("Error")) return Said(true, "Playing ${film.name} on ${t.name}")
            }
            return Said(false, "I found ${film.name}. To play it on ${d.name} I need VLC there: install it once from the Amazon Appstore, then say it again.")
        }
        if (got == null) return Said(false, "I looked on ${asked.map { it.d.name }.distinct().joinToString(" and ")} and did not see Halo TV there." + (if (trouble.isEmpty()) "" else " Another one did not answer.") + " Sign in to Halo TV in my settings, and I can play it through VLC instead.")
        val name = answer!!.substringAfter('|', "")
        return when (answer.substringBefore('|')) {
            "playing" -> Said(true, "Playing $name on Halo TV")
            "none" -> Said(false, "Halo TV does not have $title." + if (name.isBlank()) "" else " The closest are " + name.replace(";", ", ") + ".")
            "episode" -> Said(false, "Halo TV has $name, but not that episode.")
            "login" -> Said(false, "Halo TV is not signed in on the TV.")
            "vlc" -> Said(false, "Halo TV found $name, but VLC is not installed on the TV. Choose how to play it there.")
            else -> Said(false, "Halo TV could not do that. $name")
        }
    }

    private fun press(c: Context, d: TvDevice, what: String, times: Int, note: java.util.function.Consumer<String>): Said {
        val old = driver
        // Kept open for a while, so that the next press is quick.
        if (old != null && (old.device.id != d.id || old.state != ConnState.Connected || android.os.SystemClock.uptimeMillis() - used > 90_000)) close()
        val t = driver ?: TvDriver.create(d, Keys(c)).also { driver = it }
        used = android.os.SystemClock.uptimeMillis()
        t.listener = { if (it is ConnState.WaitingForApproval) note.accept(it.message.replace("OneBeam", "Halo")) }
        val kind = what.substringBefore(':')
        val x = what.substringAfter(':')
        val say: String
        when (kind) {
            "key" -> {
                val k = Key.values().firstOrNull { it.name == x } ?: return Said(false, "I don't know that button.")
                if (k !in t.supportedKeys) return Said(false, "${d.name} has no such button for me.")
                repeat(times.coerceIn(1, 30)) { t.press(k) }
                say = word(k) + if (times > 1) ", $times times" else ""
            }
            "app" -> {
                val a = APPS[x] ?: return Said(false, "I can't open $x on a TV.")
                if (a !in t.apps) return Said(false, "${d.name} does not let me open ${a.label}.")
                t.launch(a); say = "Opening ${a.label} on ${d.name}"
            }
            "channel" -> { x.filter { it.isDigit() }.forEach { t.press(Key.digit(it - '0')) }; if (Key.OK in t.supportedKeys) t.press(Key.OK); say = "Channel $x" }
            "text" -> { if (!t.supportsText) return Said(false, "${d.name} does not let me type."); t.text(x); say = "Typed on ${d.name}" }
            else -> return Said(false, "I can't do that on a TV.")
        }
        val wait = CountDownLatch(1)
        t.afterQueued { wait.countDown() }
        wait.await(70, TimeUnit.SECONDS)
        Brain.log("tv: $what x$times on ${d.name}: ${t.state.javaClass.simpleName}")
        return when (val s = t.state) {
            ConnState.Connected -> { save(c, listOf(d) + saved(c).filter { it.id != d.id }); Said(true, say) }
            is ConnState.NeedsCode -> Said(false, s.error ?: "${d.name} shows a code. What is it?", true)
            is ConnState.Failed -> { close(); Said(false, s.message.replace("OneBeam", "Halo")) }
            else -> { close(); Said(false, "${d.name} did not answer.") }
        }
    }

    /** The code that a Google TV shows the first time. */
    @JvmStatic
    @Synchronized
    fun code(c: Context, code: String): Said {
        val t = driver ?: return Said(false, "The TV is no longer waiting. Try again.")
        val clean = code.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
        if (clean.length != 6) return Said(false, "The code has six letters and numbers. What is it?", true)
        t.submitCode(clean)
        for (i in 0 until 60) { Thread.sleep(200); val s = t.state; if (s == ConnState.Connected) { save(c, listOf(t.device) + saved(c).filter { it.id != t.device.id }); return Said(true, "${t.device.name} is connected. Say it again.") }; if (s is ConnState.Failed) return Said(false, s.message) }
        return Said(false, "That code did not work. What does the TV show?", true)
    }
}
