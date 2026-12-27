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
    class Said(@JvmField val good: Boolean, @JvmField val text: String, @JvmField val code: Boolean = false)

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
    @JvmStatic fun forget(c: Context) { close(); prefs(c).edit().clear().apply() }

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
        if (what == "find") {
            close()
            val l = search(c) ?: return Said(false, "This phone is not on Wi-Fi, so I can't reach a TV.")
            return if (l.isEmpty()) Said(false, "I found no TV. It has to be on, and on the same Wi-Fi as this phone.") else Said(true, "I found " + l.joinToString(" and ") { it.name } + ".")
        }
        if (address(c) == null) return Said(false, "This phone is not on Wi-Fi, so I can't reach the TV.")
        if (what.startsWith("watch:")) return watch(c, what.substringAfter(':'), which, note)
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

    /** One command in the shell of a Fire TV, with its answer. The remote's own connection only sends. */
    private fun shell(c: Context, host: String, command: String, note: java.util.function.Consumer<String>): String {
        val me = com.halo.remote.core.ClientIdentity.loadOrCreate(Keys(c).identityFile)
        java.net.Socket().use { s ->
            try { s.connect(java.net.InetSocketAddress(host, 5555), 5000) } catch (e: java.io.IOException) { throw java.io.IOException("Can't reach the Fire TV. It has to be on, with ADB debugging on: Settings, My Fire TV, Developer options.") }
            s.tcpNoDelay = true
            s.soTimeout = 10_000
            val i = java.io.DataInputStream(s.getInputStream().buffered())
            val o = s.getOutputStream()
            fun send(cmd: Int, a: Int, b: Int, data: ByteArray = ByteArray(0)) { o.write(Adb.pack(cmd, a, b, data)); o.flush() }
            class Msg(val cmd: Int, val a: Int, val b: Int, val data: ByteArray)
            fun read(): Msg {
                val h = ByteArray(24); i.readFully(h)
                val b = java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                val cmd = b.int; val x = b.int; val y = b.int; val n = b.int
                if (n < 0 || n > 1 shl 20) throw java.io.IOException("The Fire TV answered something strange.")
                return Msg(cmd, x, y, ByteArray(n).also { i.readFully(it) })
            }
            send(Adb.CNXN, Adb.VERSION, 4096, "host::\u0000".toByteArray())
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
            s.soTimeout = 75_000
            send(Adb.OPEN, 1, 0, ("shell:$command\u0000").toByteArray())
            val all = java.io.ByteArrayOutputStream()
            while (true) {
                val m = read()
                if (m.cmd == Adb.CLSE) return all.toString("UTF-8")
                if (m.cmd == Adb.WRTE) { if (all.size() < 1 shl 20) all.write(m.data); send(Adb.OKAY, 1, m.a) }
            }
        }
    }

    private const val HALO_TV = "com.halo.tv"
    /** The version of Halo TV that can be asked for a film. */
    private const val ASKS = 9

    /** Has Halo TV on the Fire TV look for a film, series or channel and play it. */
    private fun watch(c: Context, x: String, which: String, note: java.util.function.Consumer<String>): Said {
        val (title, season, episode) = x.split("|").let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) }
        fun fire() = saved(c).firstOrNull { it.platform == Platform.FIRE_TV && fits(it, which) } ?: saved(c).firstOrNull { it.platform == Platform.FIRE_TV }
        var d = fire()
        if (d == null) { note.accept("Looking for your Fire TV"); search(c); d = fire() }
        if (d == null) return Said(false, "Halo TV runs on your Fire TV, and I can't find that one. It has to be on, on the same Wi-Fi, with ADB debugging on.")
        close()
        note.accept("Asking Halo TV for $title")
        val id = "a" + java.lang.Long.toString(System.currentTimeMillis(), 36)
        fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
        val more = (season.toIntOrNull()?.let { " --ei season $it" } ?: "") + (episode.toIntOrNull()?.let { " --ei episode $it" } ?: "")
        val r = try {
            shell(c, d.host, "input keyevent 224; v=$(dumpsys package $HALO_TV | grep -m1 versionCode); if [ -z \"\$v\" ]; then echo MISSING; exit; fi; echo VERSION \$v; " +
                "am start -f 0x24000000 -n $HALO_TV/.MainActivity -a $HALO_TV.ASK --es ask ${q(title)} --es id $id$more >/dev/null 2>&1; " +
                "i=0; while [ \$i -lt 55 ]; do r=$(logcat -d -s HaloTVAsk:I | grep $id); if [ -n \"\$r\" ]; then echo \"\$r\"; exit; fi; case \"\$v\" in ${(1 until ASKS).joinToString("|") { "*versionCode=$it\\ *" }}) exit;; esac; sleep 1; i=\$((i+1)); done", note)
        } catch (e: java.io.IOException) { return Said(false, e.message ?: "The Fire TV did not answer.") }
        Brain.log("halo tv: " + r.trim().replace("\n", " / ").take(400))
        val answer = r.lineSequence().firstOrNull { it.contains("$id ") }?.substringAfter("$id ")?.trim()
        // Without Halo TV there, or with an old one, the phone finds the film with the same sign-in and has VLC on the TV play it.
        if ((answer == null || answer.startsWith("login")) && Films.signedIn(c)) {
            val f = Films.find(c, title, season.toIntOrNull() ?: 0, episode.toIntOrNull() ?: 0)
            val film = f.film ?: return Said(false, f.why)
            val o = try { shell(c, d.host, "am start -n org.videolan.vlc/.gui.video.VideoPlayerActivity -a android.intent.action.VIEW -d ${q(film.urls[0])} -t 'video/*' --es title ${q(film.name)} 2>&1", note) } catch (e: java.io.IOException) { return Said(false, e.message ?: "The Fire TV did not answer.") }
            Brain.log("vlc on the tv: " + (if (o.contains("Error")) "missing" else "started"))
            return if (o.contains("Error")) Said(false, "I found ${film.name}, but VLC is not installed on ${d.name}. Install it from the Amazon Appstore, then say it again.") else Said(true, "Playing ${film.name} on ${d.name}")
        }
        if (r.contains("MISSING")) return Said(false, "Halo TV is not installed on ${d.name}.")
        if (answer == null) {
            val v = Regex("versionCode=(\\d+)").find(r)?.groupValues?.get(1)?.toInt() ?: 0
            return Said(false, if (v in 1 until ASKS) "I opened Halo TV, but it needs its new version before I can choose a film in it." else "I opened Halo TV, but it did not answer. Is it signed in, and is your IPTV service working?")
        }
        val name = answer.substringAfter('|', "")
        return when (answer.substringBefore('|')) {
            "playing" -> { save(c, listOf(d) + saved(c).filter { it.id != d.id }); Said(true, "Playing $name on Halo TV") }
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
