package com.haloapps.pilot

import android.content.Context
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
        Discovery(ip).run { synchronized(got) { got[it.host] = it } }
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
