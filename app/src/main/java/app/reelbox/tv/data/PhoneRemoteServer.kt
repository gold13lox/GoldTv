package app.reelbox.tv.data

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import app.reelbox.tv.Graph
import app.reelbox.tv.ui.AppViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.lang.ref.WeakReference
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * Phone remote: a small web page on the home network (http://<tv-ip>:8687) for searching the
 * library with the phone's keyboard (and its microphone for voice dictation), opening titles on
 * the TV, D-pad / playback buttons and typing into the focused text box.
 *
 * Safety: only answers devices on the local network (private / loopback addresses, and only when
 * the page is opened by IP address), and every phone has to enter a 4-digit PIN shown on the TV once
 * (then it's remembered with a cookie). The socket is only open while GoldTv is on screen.
 * Remote keys are delivered to GoldTv's own Activity on the main thread, nothing system-wide.
 */
object PhoneRemoteServer {
    private const val TAG = "PhoneRemote"
    private val PORTS = intArrayOf(8687, 8688, 8689, 8690)
    private const val COOKIE = "goldtv_remote"
    private const val MAX_TOKENS = 20

    private val main = Handler(Looper.getMainLooper())
    private val control = Executors.newSingleThreadExecutor { r -> Thread(r, "phone-remote-ctl").apply { isDaemon = true } }
    private val workers = Executors.newFixedThreadPool(4) { r -> Thread(r, "phone-remote-req").apply { isDaemon = true } }
    private val rng = SecureRandom()

    @Volatile private var server: ServerSocket? = null
    private val _port = MutableStateFlow(0)
    /** Port the server listens on; 0 while it's stopped. */
    val port: StateFlow<Int> = _port
    private val _pin = MutableStateFlow("")
    /** 4-digit PIN a phone must enter once. */
    val pin: StateFlow<String> = _pin

    private var prefs: SharedPreferences? = null
    private val tokens = LinkedHashSet<String>() // guarded by `this`
    private var failures = 0                       // guarded by `this`
    private var lockedUntil = 0L                   // guarded by `this`
    @Volatile private var lastPinHintAt = 0L

    // Main thread only.
    private var activityRef: WeakReference<ComponentActivity>? = null
    private lateinit var appCtx: Context
    private var startedCount = 0

    /** Call once from Application.onCreate (after Graph.store is set up). */
    fun install(app: Application) {
        appCtx = app
        val p = app.getSharedPreferences("phone_remote", Context.MODE_PRIVATE)
        prefs = p
        synchronized(this) { tokens.addAll(p.getStringSet("tokens", null).orEmpty()) }
        val saved = p.getString("pin", null)
        if (saved != null && saved.length == 4) _pin.value = saved else newPin()

        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (activity !is ComponentActivity) return
                activityRef = WeakReference(activity)
                startedCount++
                sync()
            }
            override fun onActivityStopped(activity: Activity) {
                if (activity !is ComponentActivity) return
                startedCount = (startedCount - 1).coerceAtLeast(0)
                sync()
            }
            override fun onActivityDestroyed(activity: Activity) {
                if (activityRef?.get() === activity) activityRef = null
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        })
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            Graph.store.state.map { it.settings.phoneRemoteEnabled }.distinctUntilChanged().collect { sync() }
        }
    }

    /** New random PIN; phones paired with the old one have to pair again. */
    fun newPin() {
        val p = String.format(Locale.US, "%04d", rng.nextInt(10_000))
        _pin.value = p
        synchronized(this) { tokens.clear() }
        prefs?.edit()?.putString("pin", p)?.putStringSet("tokens", HashSet())?.apply()
    }

    /** "http://<tv-ip>:<port>" while the server runs, else null. Enumerates interfaces: call off the main thread. */
    fun address(): String? {
        val p = _port.value
        if (p == 0) return null
        return lanIp()?.let { "http://$it:$p" }
    }

    /** Same lookup as [PhoneLoginServer.localIp], but prefers Wi-Fi / Ethernet over a VPN tunnel. */
    fun lanIp(): String? = runCatching {
        val ifs = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter { it.isUp && !it.isLoopback }
        fun v4(i: NetworkInterface): String? =
            i.inetAddresses.toList().firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        ifs.filter { it.name.startsWith("wlan") || it.name.startsWith("eth") }.firstNotNullOfOrNull { v4(it) }
            ?: ifs.filter { !it.name.startsWith("tun") && !it.name.startsWith("ppp") }.firstNotNullOfOrNull { v4(it) }
    }.getOrNull() ?: PhoneLoginServer.localIp()

    // ---------------- lifecycle ----------------

    /** Main thread: open the socket while GoldTv is on screen and the feature is on. */
    private fun sync() {
        val want = startedCount > 0 && runCatching { Graph.store.state.value.settings.phoneRemoteEnabled }.getOrDefault(false)
        control.execute { if (want) open() else close() }
    }

    private fun open() {
        if (server != null) return
        for (p in PORTS) {
            val s = try {
                ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(p)) }
            } catch (e: IOException) {
                continue
            }
            server = s
            _port.value = p
            Thread({ acceptLoop(s) }, "phone-remote").apply { isDaemon = true }.start()
            return
        }
        Log.w(TAG, "no free port for the phone remote")
    }

    private fun close() {
        val s = server ?: return
        server = null
        _port.value = 0
        runCatching { s.close() }
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val c = try { s.accept() } catch (e: IOException) { break }
            try {
                workers.execute {
                    try { handle(c) } catch (t: Throwable) { Log.w(TAG, "request failed: ${t.message}") }
                    finally { runCatching { c.close() } }
                }
            } catch (e: RejectedExecutionException) {
                runCatching { c.close() }
            }
        }
    }

    // ---------------- HTTP ----------------

    private class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val form: Map<String, String>,
        val body: ByteArray = ByteArray(0),
    )

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8_192) throw IOException("header too long")
            sb.append(b.toChar())
        }
    }

    private fun parseForm(s: String): Map<String, String> = s.split('&').filter { it.isNotEmpty() }.associate {
        val k = it.substringBefore('=')
        val v = it.substringAfter('=', "")
        runCatching { URLDecoder.decode(k, "UTF-8") }.getOrDefault(k) to runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
    }

    private fun read(c: Socket): Request? {
        val input = c.getInputStream().buffered()
        val line = readLine(input) ?: return null
        val parts = line.split(' ')
        if (parts.size < 2) return null
        val headers = HashMap<String, String>()
        while (true) {
            val h = readLine(input) ?: break
            if (h.isEmpty()) break
            if (headers.size < 64 && ':' in h) headers[h.substringBefore(':').trim().lowercase(Locale.US)] = h.substringAfter(':').trim()
        }
        // Photo uploads (already shrunk by the phone) may be bigger than normal form posts.
        val maxBody = if (parts[1].startsWith("/api/avatar")) 6_000_000 else 16_384
        val length = headers["content-length"]?.toIntOrNull()?.coerceIn(0, maxBody) ?: 0
        val body = ByteArray(length)
        var off = 0
        while (off < length) {
            val n = input.read(body, off, length - off)
            if (n < 0) break
            off += n
        }
        val target = parts[1]
        return Request(
            method = parts[0].uppercase(Locale.US),
            path = target.substringBefore('?'),
            query = parseForm(target.substringAfter('?', "")),
            headers = headers,
            form = if (length <= 16_384) parseForm(String(body, 0, off, Charsets.UTF_8)) else emptyMap(),
            body = if (off == length) body else body.copyOf(off),
        )
    }

    private fun respond(out: OutputStream, status: Int, type: String, body: ByteArray, extraHeaders: String = "") {
        val reason = when (status) {
            200 -> "OK"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 429 -> "Too Many Requests"
            else -> "Error"
        }
        val head = "HTTP/1.1 $status $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n$extraHeaders\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun json(out: OutputStream, status: Int, obj: JsonObject, extraHeaders: String = "") =
        respond(out, status, "application/json; charset=utf-8", obj.toString().toByteArray(Charsets.UTF_8), extraHeaders)

    private fun error(out: OutputStream, status: Int, msg: String) =
        json(out, status, buildJsonObject { put("ok", false); put("error", msg) })

    /** Private / loopback / link-local only (RFC1918, 127/8, 169.254/16, fc00::/7, fe80::/10). */
    private fun isLocal(a: InetAddress?): Boolean {
        if (a == null) return false
        if (a is Inet6Address) {
            val b = a.address
            // IPv4-mapped (::ffff:a.b.c.d): judge the embedded IPv4 address.
            if (b.size == 16 && (0..9).all { b[it].toInt() == 0 } && b[10].toInt() == -1 && b[11].toInt() == -1) {
                return isLocal(runCatching { InetAddress.getByAddress(b.copyOfRange(12, 16)) }.getOrNull())
            }
            if ((b[0].toInt() and 0xFE) == 0xFC) return true
        }
        return a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress
    }

    private val ipv4Host = Regex("""^\d{1,3}(\.\d{1,3}){3}(:\d+)?$""")

    /** Only accept the page when it's opened by IP address: stops DNS-rebinding tricks from websites. */
    private fun hostOk(host: String?): Boolean {
        val h = host?.trim()?.lowercase(Locale.US) ?: return false
        return ipv4Host.matches(h) || h.startsWith("[") || h == "localhost" || h.startsWith("localhost:")
    }

    private fun cookieToken(headers: Map<String, String>): String? =
        headers["cookie"]?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("$COOKIE=") }?.substringAfter('=')

    private fun authed(r: Request): Boolean {
        val t = cookieToken(r.headers) ?: return false
        return synchronized(this) { t in tokens }
    }

    private fun handle(c: Socket) {
        if (!isLocal(c.inetAddress)) return
        c.soTimeout = 10_000
        val r = read(c) ?: return
        val out = c.getOutputStream()
        if (!hostOk(r.headers["host"])) return error(out, 403, "Open this page by the TV's IP address")

        when (r.path) {
            "/", "/index.html" -> return respond(out, 200, "text/html; charset=utf-8", PAGE.toByteArray(Charsets.UTF_8))
            "/manifest.json" -> return respond(out, 200, "application/manifest+json", MANIFEST.toByteArray(Charsets.UTF_8))
            "/icon.svg" -> return respond(out, 200, "image/svg+xml", ICON.toByteArray(Charsets.UTF_8))
            "/api/pin" -> return if (r.method == "POST") pair(out, r.form["pin"].orEmpty()) else error(out, 404, "Not found")
            "/api/pinhint" -> {
                val now = SystemClock.elapsedRealtime()
                if (r.method == "POST" && now - lastPinHintAt > 15_000) {
                    lastPinHintAt = now
                    val p = _pin.value
                    main.post { vm()?.say("Phone remote PIN: $p") }
                }
                return json(out, 200, buildJsonObject { put("ok", true) })
            }
        }
        if (!r.path.startsWith("/api/")) return error(out, 404, "Not found")
        if (!authed(r)) return error(out, 401, "Enter the PIN shown on the TV")

        when (r.path) {
            "/api/status" -> {
                val name = onMain { vm()?.profile?.name }
                json(out, 200, buildJsonObject { put("ok", true); put("profile", name) })
            }
            "/api/search" -> search(out, r.query["q"].orEmpty())
            "/api/open" -> {
                val key = r.form["key"].orEmpty()
                if (key.isNotEmpty()) main.post { vm()?.openFromRemote(key) }
                json(out, 200, buildJsonObject { put("ok", key.isNotEmpty()) })
            }
            "/api/key" -> {
                val k = r.form["k"].orEmpty()
                if (k == "home") main.post { vm()?.homeFromRemote() }
                else KEYS[k]?.let { code -> main.post { injectKey(code) } }
                json(out, 200, buildJsonObject { put("ok", k == "home" || k in KEYS) })
            }
            "/api/text" -> {
                val t = r.form["t"].orEmpty().take(200)
                if (t.isNotEmpty()) main.post { typeText(t) }
                json(out, 200, buildJsonObject { put("ok", true) })
            }
            "/api/profiles" -> json(
                out, 200,
                buildJsonObject {
                    putJsonArray("items") {
                        for (pr in Graph.store.state.value.profiles) addJsonObject {
                            put("id", pr.id); put("name", pr.name); put("photo", pr.avatar != null)
                            put("color", String.format(Locale.US, "#%06X", pr.color and 0xFFFFFFL))
                        }
                    }
                },
            )
            "/api/avatarimg" -> {
                val pr = Graph.store.state.value.profiles.firstOrNull { it.id == r.query["id"] }
                val f = Avatars.file(appCtx, pr?.avatar) ?: return error(out, 404, "No photo")
                respond(out, 200, "image/jpeg", f.readBytes())
            }
            "/api/avatar" -> {
                val id = r.query["id"].orEmpty()
                if (r.method != "POST" || Graph.store.state.value.profiles.none { it.id == id }) return error(out, 404, "Unknown profile")
                val ok = runCatching { Avatars.save(appCtx, id, r.body) }.getOrDefault(false)
                json(out, if (ok) 200 else 400, buildJsonObject { put("ok", ok); if (!ok) put("error", "That file isn't a picture GoldTv can read") })
            }
            "/api/avatar/remove" -> {
                Avatars.remove(appCtx, r.form["id"].orEmpty())
                json(out, 200, buildJsonObject { put("ok", true) })
            }
            "/api/profile/name" -> {
                val id = r.form["id"].orEmpty()
                val name = r.form["name"].orEmpty().trim().take(30)
                if (name.isNotEmpty()) Graph.store.update { st -> st.copy(profiles = st.profiles.map { if (it.id == id) it.copy(name = name) else it }) }
                json(out, 200, buildJsonObject { put("ok", name.isNotEmpty()) })
            }
            "/api/crash" -> json(out, 200, buildJsonObject { put("ok", true); put("text", CrashReports.latestText()) })
            else -> error(out, 404, "Not found")
        }
    }

    private fun pair(out: OutputStream, entered: String) {
        val now = SystemClock.elapsedRealtime()
        val token: String = synchronized(this) {
            if (now < lockedUntil) return error(out, 429, "Too many tries. Wait a minute.")
            if (entered.trim() != _pin.value) {
                if (++failures >= 5) { failures = 0; lockedUntil = now + 60_000 }
                return error(out, 403, "Wrong PIN")
            }
            failures = 0
            val bytes = ByteArray(16).also { rng.nextBytes(it) }
            val t = bytes.joinToString("") { String.format(Locale.US, "%02x", it) }
            tokens += t
            while (tokens.size > MAX_TOKENS) tokens.remove(tokens.first())
            prefs?.edit()?.putStringSet("tokens", HashSet(tokens))?.apply()
            t
        }
        main.post { vm()?.say("Phone remote connected") }
        json(
            out, 200, buildJsonObject { put("ok", true) },
            "Set-Cookie: $COOKIE=$token; Max-Age=31536000; Path=/; HttpOnly; SameSite=Strict\r\n",
        )
    }

    private fun search(out: OutputStream, raw: String) {
        val q = raw.trim().take(80)
        if (q.isEmpty()) return json(out, 200, buildJsonObject { putJsonArray("items") {} })
        // A profile must be picked on the TV, so a kids profile / parental filter always applies.
        val profile = onMain { vm()?.profile }
            ?: return json(out, 200, buildJsonObject { putJsonArray("items") {}; put("error", "Pick a profile on the TV first") })
        val lib = Graph.library
        val results = runCatching { lib.search(q, profile).take(30) }.getOrDefault(emptyList())
        json(
            out, 200,
            buildJsonObject {
                putJsonArray("items") {
                    for (item in results) addJsonObject {
                        put("key", item.key)
                        put("title", item.title)
                        put("year", if (item.kind == Kind.LIVE) null else lib.year(item))
                        put("kind", when (item.kind) { Kind.MOVIE -> "Movie"; Kind.SERIES -> "Series"; Kind.LIVE -> "Live" })
                        put("poster", lib.poster(item))
                    }
                }
            },
        )
    }

    // ---------------- talking to the app (main thread) ----------------

    /** Main thread only. The same AppViewModel instance the Compose UI uses (activity-scoped). */
    private fun vm(): AppViewModel? {
        val a = activityRef?.get() ?: return null
        if (a.isFinishing) return null
        return runCatching { ViewModelProvider(a).get(AppViewModel::class.java) }.getOrNull()
    }

    /** Runs [f] on the main thread and waits (briefly) for its result. */
    private fun <T> onMain(f: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return f()
        val task = FutureTask(Callable { f() })
        main.post(task)
        return try { task.get(2, TimeUnit.SECONDS) } catch (e: Exception) { null }
    }

    private val KEYS = mapOf(
        "up" to KeyEvent.KEYCODE_DPAD_UP,
        "down" to KeyEvent.KEYCODE_DPAD_DOWN,
        "left" to KeyEvent.KEYCODE_DPAD_LEFT,
        "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
        "ok" to KeyEvent.KEYCODE_DPAD_CENTER,
        "back" to KeyEvent.KEYCODE_BACK,
        "menu" to KeyEvent.KEYCODE_MENU,
        "playpause" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        "rewind" to KeyEvent.KEYCODE_MEDIA_REWIND,
        "forward" to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
        "del" to KeyEvent.KEYCODE_DEL,
        "enter" to KeyEvent.KEYCODE_ENTER,
    )

    /** Main thread: a DOWN + UP pair delivered to GoldTv's Activity, exactly like the real remote. */
    private fun injectKey(code: Int) {
        val a = activityRef?.get() ?: return
        val source = when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER -> InputDevice.SOURCE_DPAD
            else -> InputDevice.SOURCE_KEYBOARD
        }
        val down = SystemClock.uptimeMillis()
        runCatching {
            a.dispatchKeyEvent(KeyEvent(down, down, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source))
            a.dispatchKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source))
        }
    }

    private val marks = Regex("\\p{Mn}+")

    /**
     * Main thread: types into whatever text box has focus on the TV, as key presses from a virtual
     * keyboard. Accents are dropped (é → e) when the virtual keymap can't produce a character.
     */
    private fun typeText(text: String) {
        val a = activityRef?.get() ?: return
        val kcm = runCatching { KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD) }.getOrNull() ?: return
        for (ch in text) {
            val events = kcm.getEvents(charArrayOf(ch))
                ?: java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFD).replace(marks, "")
                    .takeIf { it.isNotEmpty() }?.let { kcm.getEvents(it.toCharArray()) }
                ?: continue
            for (e in events) runCatching { a.dispatchKeyEvent(e) }
        }
    }

    // ---------------- the page ----------------

    private const val ICON = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><rect width="64" height="64" rx="14" fill="#0b0b0f"/><rect x="10" y="14" width="44" height="30" rx="5" fill="none" stroke="#F2C24B" stroke-width="4"/><path d="M28 22l10 7-10 7z" fill="#F2C24B"/><path d="M24 52h16" stroke="#F2C24B" stroke-width="4" stroke-linecap="round"/></svg>"""

    private const val MANIFEST = """{"name":"GoldTv Remote","short_name":"GoldTv","start_url":"/","display":"standalone","background_color":"#0b0b0f","theme_color":"#0b0b0f","icons":[{"src":"/icon.svg","sizes":"any","type":"image/svg+xml"}]}"""

    private const val PAGE = """<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#0b0b0f"><meta name="apple-mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-title" content="GoldTv"><link rel="manifest" href="/manifest.json">
<link rel="icon" href="/icon.svg"><link rel="apple-touch-icon" href="/icon.svg">
<title>GoldTv Remote</title>
<style>
:root{--bg:#0b0b0f;--card:#17171e;--line:#2a2a33;--text:#f2f2f5;--dim:#9a9aa6;--gold:#F2C24B}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;background:var(--bg);color:var(--text);font:16px/1.4 system-ui,-apple-system,Roboto,sans-serif}
body{padding:0 16px calc(84px + env(safe-area-inset-bottom));max-width:560px;margin:0 auto}
header{display:flex;align-items:center;justify-content:space-between;padding:16px 0 10px}
.brand{font-weight:800;font-size:20px}.brand b{color:var(--gold)}
#who{color:var(--dim);font-size:13px;text-align:right}
input{width:100%;padding:16px;font-size:18px;border-radius:14px;border:1px solid var(--line);background:var(--card);color:var(--text);outline:none;-webkit-appearance:none}
input:focus{border-color:var(--gold)}
.hint{color:var(--dim);font-size:13px;margin:8px 2px 12px}
.list{display:flex;flex-direction:column;gap:8px}
.item{display:flex;gap:12px;align-items:center;padding:8px;border-radius:14px;background:var(--card);border:1px solid transparent;cursor:pointer;min-height:76px}
.item:active{border-color:var(--gold)}
.item img,.item .ph{width:48px;height:72px;border-radius:8px;object-fit:cover;background:#24242c;flex:none}
.item .live{width:72px;height:48px;object-fit:contain}
.meta{min-width:0}.t{font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.s{color:var(--dim);font-size:13px}
button{font:inherit;color:var(--text);background:var(--card);border:1px solid var(--line);border-radius:16px;min-height:60px;font-size:18px;font-weight:600;touch-action:manipulation;user-select:none;-webkit-user-select:none;cursor:pointer}
button:active{background:var(--gold);color:#111}
.pad{display:grid;grid-template-columns:repeat(3,1fr);gap:10px;max-width:320px;margin:8px auto 4px}
.pad button{aspect-ratio:1/1;font-size:24px}
.pad .ok{background:var(--gold);color:#111;border:0;border-radius:50%;font-size:20px}
.row{display:grid;grid-template-columns:repeat(3,1fr);gap:10px;margin:10px 0}
.row button{font-size:16px}
nav{position:fixed;left:0;right:0;bottom:0;display:flex;background:#111117;border-top:1px solid var(--line);padding-bottom:env(safe-area-inset-bottom)}
nav button{flex:1;border:0;border-radius:0;background:none;min-height:60px;font-size:16px;color:var(--dim)}
nav button.on{color:var(--gold)}nav button:active{background:none;color:var(--gold)}
.hide{display:none!important}
.pinbox{text-align:center;padding-top:32px}
.pinbox input{text-align:center;font-size:34px;letter-spacing:14px;max-width:220px}
.err{color:#ff8a8a;min-height:22px;margin-top:10px}
.primary{background:var(--gold);color:#111;border:0;width:100%;max-width:220px;margin-top:12px}
h3{margin:22px 0 8px;font-size:15px;color:var(--dim);font-weight:600}
.typerow{display:flex;gap:8px}.typerow input{flex:1;min-width:0}.typerow button{min-width:64px}
.empty{color:var(--dim);text-align:center;padding:24px}
#flash{position:fixed;left:50%;bottom:calc(76px + env(safe-area-inset-bottom));transform:translateX(-50%);background:var(--gold);color:#111;font-weight:600;padding:10px 18px;border-radius:999px;opacity:0;transition:opacity .2s;pointer-events:none}
#flash.on{opacity:1}
.prow{display:flex;align-items:center;gap:12px;padding:10px 0;border-bottom:1px solid var(--line)}
.prow .av{width:64px;height:64px;border-radius:12px;object-fit:cover;flex:none;display:flex;align-items:center;justify-content:center;font-weight:800;font-size:26px;color:#fff}
.prow .pm{flex:1;min-width:0;display:flex;flex-direction:column;gap:6px}
.prow .pm input{width:100%}
.prow .pb{display:flex;gap:6px;flex-wrap:wrap}.prow .pb button,.prow .pb label{font-size:14px;min-height:40px;padding:0 12px}
.prow label.btn{display:inline-flex;align-items:center;border:1px solid var(--line);border-radius:12px;cursor:pointer}
.crash{white-space:pre-wrap;word-break:break-word;font-size:11px;background:#111117;border:1px solid var(--line);border-radius:10px;padding:10px;max-height:55vh;overflow:auto}
</style></head><body>
<header><div class="brand">Gold<b>Tv</b> remote</div><div id="who"></div></header>
<section id="pin" class="pinbox hide">
<p>Enter the PIN shown on your TV<br><span class="hint">It's also in Settings &rarr; Phone remote</span></p>
<input id="pinIn" inputmode="numeric" pattern="[0-9]*" maxlength="4" autocomplete="one-time-code" aria-label="PIN">
<div class="err" id="pinErr"></div>
<button class="primary" id="pinGo">Connect</button>
</section>
<section id="search" class="hide">
<input id="q" type="search" placeholder="Search movies, series, channels" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false" enterkeyhint="search" autofocus aria-label="Search">
<div class="hint">Tap the mic on your keyboard to speak</div>
<div id="res" class="list"></div>
</section>
<section id="remote" class="hide">
<div class="pad">
<span></span><button data-k="up" aria-label="Up">&#9650;</button><span></span>
<button data-k="left" aria-label="Left">&#9664;</button><button data-k="ok" class="ok">OK</button><button data-k="right" aria-label="Right">&#9654;</button>
<span></span><button data-k="down" aria-label="Down">&#9660;</button><span></span>
</div>
<div class="row"><button data-k="back">Back</button><button data-k="home">Home</button><button data-k="menu">Menu</button></div>
<div class="row"><button data-k="rewind" aria-label="Rewind">&#9194;</button><button data-k="playpause">Play / Pause</button><button data-k="forward" aria-label="Fast forward">&#9193;</button></div>
<h3>Type on TV</h3>
<div class="typerow"><input id="tt" placeholder="Text for the selected box" autocomplete="off" autocapitalize="off" enterkeyhint="send" aria-label="Text to type on TV"><button id="ttGo">Send</button><button data-k="del" aria-label="Delete">&#9003;</button></div>
<div class="hint">Select a text box on the TV first. Letters, numbers and common symbols work.</div>
</section>
<section id="profiles" class="hide">
<p class="hint">Rename a profile or give it a photo from your phone (Amazon Photos, Google Photos, camera roll…).</p>
<div id="plist" class="list"></div>
</section>
<section id="report" class="hide">
<h3>Latest crash report</h3>
<pre id="crash" class="crash">Loading…</pre>
<button class="primary" id="crashGh">Send to GitHub</button>
<button class="primary" id="crashCopy">Copy</button>
<div class="hint">Send to GitHub opens a ready-made report on GitHub: just tap Submit. Logins, server addresses and keys are already removed. Or copy it and paste it into your chat with Claude.</div>
</section>
<nav id="nav" class="hide"><button data-tab="search">Search</button><button data-tab="remote">Remote</button><button data-tab="profiles">Profiles</button><button data-tab="report">Report</button></nav>
<div id="flash"></div>
<script>
var tab='search';try{tab=localStorage.getItem('tab')||'search'}catch(e){}
function el(id){return document.getElementById(id)}
function post(url,data){return fetch(url,{method:'POST',credentials:'same-origin',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(data).toString()})}
function buzz(){try{if(navigator.vibrate)navigator.vibrate(12)}catch(e){}}
var flashT=null;function flash(m){var f=el('flash');f.textContent=m;f.classList.add('on');clearTimeout(flashT);flashT=setTimeout(function(){f.classList.remove('on')},1400)}
function show(w){if(w==='profiles')loadProfiles();if(w==='report')loadCrash();['pin','search','remote','profiles','report'].forEach(function(s){el(s).classList.toggle('hide',s!==w)});
el('nav').classList.toggle('hide',w==='pin');
Array.prototype.forEach.call(document.querySelectorAll('nav button'),function(b){b.classList.toggle('on',b.getAttribute('data-tab')===w)});
if(w!=='pin'){tab=w;try{localStorage.setItem('tab',w)}catch(e){}}
if(w==='search')setTimeout(function(){el('q').focus()},60);
if(w==='pin')setTimeout(function(){el('pinIn').focus()},60)}
function needPin(r){if(r.status===401){show('pin');post('/api/pinhint',{});return true}return false}
function status(){fetch('/api/status',{credentials:'same-origin'}).then(function(r){if(needPin(r))return null;return r.json()})
.then(function(j){if(!j)return;el('who').textContent=j.profile?j.profile:'No profile picked on TV';show(tab)})
.catch(function(){el('who').textContent='TV not reachable'})}
function pair(){var v=el('pinIn').value.trim();if(v.length<4)return;
post('/api/pin',{pin:v}).then(function(r){return r.json().then(function(j){return{s:r.status,j:j}})})
.then(function(x){if(x.s===200){el('pinErr').textContent='';status()}else{el('pinErr').textContent=x.j.error||'Wrong PIN';el('pinIn').value=''}})
.catch(function(){el('pinErr').textContent='TV not reachable'})}
el('pinIn').addEventListener('input',function(){if(this.value.length===4)pair()});
el('pinGo').addEventListener('click',pair);
var timer=null,seq=0;
el('q').addEventListener('input',function(){clearTimeout(timer);timer=setTimeout(search,250)});
el('q').addEventListener('keydown',function(e){if(e.key==='Enter'){clearTimeout(timer);search();el('q').blur()}});
function msg(t){var d=document.createElement('div');d.className='empty';d.textContent=t;el('res').appendChild(d)}
function search(){var v=el('q').value.trim();var my=++seq;if(!v){el('res').innerHTML='';return}
fetch('/api/search?q='+encodeURIComponent(v),{credentials:'same-origin'}).then(function(r){if(needPin(r))throw 0;return r.json()})
.then(function(j){if(my!==seq)return;render(j)}).catch(function(){})}
function render(j){var res=el('res');res.innerHTML='';
if(j.error){msg(j.error);return}
if(!j.items.length){msg('Nothing found');return}
j.items.forEach(function(it){var row=document.createElement('div');row.className='item';var img;
if(it.poster){img=document.createElement('img');img.loading='lazy';img.alt='';img.referrerPolicy='no-referrer';img.src=it.poster;img.onerror=function(){img.removeAttribute('src')}}
else{img=document.createElement('div');img.className='ph'}
if(it.kind==='Live')img.classList.add('live');
var m=document.createElement('div');m.className='meta';var t=document.createElement('div');t.className='t';t.textContent=it.title;
var s=document.createElement('div');s.className='s';s.textContent=it.kind+(it.year?' · '+it.year:'')+(it.kind==='Live'?' · tap to play':'');
m.appendChild(t);m.appendChild(s);row.appendChild(img);row.appendChild(m);
row.addEventListener('click',function(){buzz();post('/api/open',{key:it.key}).then(function(r){if(!needPin(r))flash(it.kind==='Live'?'Playing on TV':'Opened on TV')})});
res.appendChild(row)})}
var REPEAT=['up','down','left','right','del'];
Array.prototype.forEach.call(document.querySelectorAll('[data-k]'),function(b){var k=b.getAttribute('data-k'),hold=null,rep=null;
function send(){post('/api/key',{k:k}).then(needPin).catch(function(){flash('TV not reachable')})}
function stop(){clearTimeout(hold);clearInterval(rep);hold=null;rep=null}
b.addEventListener('pointerdown',function(e){e.preventDefault();buzz();send();if(REPEAT.indexOf(k)>=0)hold=setTimeout(function(){rep=setInterval(send,140)},450)});
['pointerup','pointerleave','pointercancel'].forEach(function(ev){b.addEventListener(ev,stop)});
b.addEventListener('contextmenu',function(e){e.preventDefault()})});
function sendText(){var v=el('tt').value;if(!v)return;post('/api/text',{t:v}).then(function(r){if(!needPin(r)){flash('Typed on TV');el('tt').value=''}})}
el('ttGo').addEventListener('click',sendText);
el('tt').addEventListener('keydown',function(e){if(e.key==='Enter'){e.preventDefault();sendText()}});
Array.prototype.forEach.call(document.querySelectorAll('nav button'),function(b){b.addEventListener('click',function(){show(b.getAttribute('data-tab'))})});
function loadCrash(){fetch('/api/crash',{credentials:'same-origin'}).then(function(r){if(needPin(r))throw 0;return r.json()})
.then(function(j){el('crash').textContent=j.text||'No crashes recorded.'}).catch(function(){})}
el('crashGh').addEventListener('click',function(){var t=el('crash').textContent;if(!t||t.indexOf('GoldTv crash')<0){flash('No crash to send');return}
var first=(t.split('\n').filter(function(l){return /Exception|Error/.test(l)})[0]||'crash').trim().slice(0,90);
var body='Sent from the GoldTv phone remote.\n\n```text\n'+t.slice(0,5500)+'\n```';
window.open('https://github.com/gold13lox/GoldTv/issues/new?title='+encodeURIComponent('Crash: '+first)+'&body='+encodeURIComponent(body),'_blank')});
el('crashCopy').addEventListener('click',function(){var t=el('crash').textContent;
if(navigator.clipboard&&window.isSecureContext){navigator.clipboard.writeText(t).then(function(){flash('Copied')})}
else{var a=document.createElement('textarea');a.value=t;document.body.appendChild(a);a.select();try{document.execCommand('copy');flash('Copied')}catch(e){flash('Select the text and copy it')}a.remove()}});
function shrink(file){return new Promise(function(ok,bad){var url=URL.createObjectURL(file);var im=new Image();
im.onload=function(){var s=Math.min(im.width,im.height),n=Math.min(512,s),c=document.createElement('canvas');c.width=n;c.height=n;
c.getContext('2d').drawImage(im,(im.width-s)/2,(im.height-s)/2,s,s,0,0,n,n);URL.revokeObjectURL(url);c.toBlob(function(b){b?ok(b):bad()},'image/jpeg',0.88)};
im.onerror=function(){URL.revokeObjectURL(url);bad()};im.src=url})}
function loadProfiles(){fetch('/api/profiles',{credentials:'same-origin'}).then(function(r){if(needPin(r))throw 0;return r.json()}).then(function(j){
var L=el('plist');L.innerHTML='';j.items.forEach(function(p){var row=document.createElement('div');row.className='prow';var av;
if(p.photo){av=document.createElement('img');av.src='/api/avatarimg?id='+encodeURIComponent(p.id)+'&t='+Date.now()}else{av=document.createElement('div');av.textContent=(p.name||'?').charAt(0).toUpperCase();av.style.background=p.color}
av.className='av';var pm=document.createElement('div');pm.className='pm';var nm=document.createElement('input');nm.value=p.name;nm.maxLength=30;nm.setAttribute('aria-label','Profile name');
var pb=document.createElement('div');pb.className='pb';var save=document.createElement('button');save.textContent='Save name';
save.onclick=function(){post('/api/profile/name',{id:p.id,name:nm.value}).then(function(r){if(!needPin(r)){flash('Name saved');status()}})};
var lab=document.createElement('label');lab.className='btn';lab.textContent='Choose photo';var fi=document.createElement('input');fi.type='file';fi.accept='image/*';fi.className='hide';lab.appendChild(fi);
fi.onchange=function(){var f=fi.files&&fi.files[0];if(!f)return;flash('Uploading…');shrink(f).then(function(b){return fetch('/api/avatar?id='+encodeURIComponent(p.id),{method:'POST',credentials:'same-origin',headers:{'Content-Type':'image/jpeg'},body:b})})
.then(function(r){if(needPin(r))return;flash(r.ok?'Photo set':'Couldn\'t use that picture');loadProfiles()}).catch(function(){flash('Couldn\'t read that picture')})};
pb.appendChild(save);pb.appendChild(lab);
if(p.photo){var rm=document.createElement('button');rm.textContent='Remove photo';rm.onclick=function(){post('/api/avatar/remove',{id:p.id}).then(function(){loadProfiles()})};pb.appendChild(rm)}
pm.appendChild(nm);pm.appendChild(pb);row.appendChild(av);row.appendChild(pm);L.appendChild(row)})}).catch(function(){})}
document.addEventListener('visibilitychange',function(){if(!document.hidden)status()});
status();
</script></body></html>"""
}
