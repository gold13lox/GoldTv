package app.reelbox.tv.data

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * Tiny web server so you can type playlist logins on your phone instead of the remote.
 * Open http://<tv-ip>:8686 on a phone on the same Wi-Fi.
 */
class PhoneLoginServer(private val onSubmit: (Map<String, String>) -> Unit) {
    private var server: ServerSocket? = null

    fun start(port: Int = 8686): String? {
        stop()
        val s = runCatching { ServerSocket(port) }.getOrNull() ?: return null
        server = s
        Thread {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                runCatching { handle(c) }
                runCatching { c.close() }
            }
        }.apply { isDaemon = true; name = "phone-login" }.start()
        return localIp()?.let { "http://$it:$port" }
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private fun handle(c: Socket) {
        c.soTimeout = 10_000
        val reader = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.UTF_8))
        val requestLine = reader.readLine() ?: return
        var length = 0
        while (true) {
            val h = reader.readLine() ?: break
            if (h.isEmpty()) break
            if (h.startsWith("Content-Length:", ignoreCase = true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val out = c.getOutputStream()
        fun reply(html: String) {
            val body = html.toByteArray(Charsets.UTF_8)
            out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(body)
            out.flush()
        }
        if (requestLine.startsWith("POST")) {
            val buf = CharArray(length.coerceAtMost(64_000))
            var read = 0
            while (read < buf.size) {
                val n = reader.read(buf, read, buf.size - read)
                if (n < 0) break
                read += n
            }
            val form = String(buf, 0, read).split('&').filter { '=' in it }.associate {
                URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            onSubmit(form)
            reply(page("<h2>Sent to your TV ✓</h2><p>You can close this page.</p>"))
        } else {
            reply(page(FORM))
        }
    }

    private fun page(body: String) = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Reelbox login</title><style>
body{font-family:system-ui,sans-serif;background:#0b0b0f;color:#eee;max-width:480px;margin:auto;padding:20px}
input,select,button{width:100%;box-sizing:border-box;padding:12px;margin:6px 0 14px;border-radius:8px;border:1px solid #333;background:#16161c;color:#eee;font-size:16px}
button{background:#e50914;border:0;font-weight:600}label{font-size:14px;color:#aaa}fieldset{border:0;padding:0}
</style></head><body>$body</body></html>"""

    companion object {
        private const val FORM = """<h2>Reelbox</h2><form method="post">
<label>Type</label><select name="type" onchange="x.style.display=this.value=='xtream'?'block':'none';m.style.display=this.value=='m3u'?'block':'none'">
<option value="xtream">Xtream Codes</option><option value="m3u">M3U link</option></select>
<label>Name</label><input name="name" value="My playlist">
<fieldset id="x"><label>Server URL</label><input name="server" placeholder="http://host:port" autocapitalize="off">
<label>Username</label><input name="username" autocapitalize="off"><label>Password</label><input name="password" autocapitalize="off"></fieldset>
<fieldset id="m" style="display:none"><label>M3U URL</label><input name="m3u" autocapitalize="off"></fieldset>
<label>EPG / XMLTV URL (optional)</label><input name="epg" autocapitalize="off">
<label>TMDB API key (optional)</label><input name="tmdb" autocapitalize="off">
<label>OMDb API key (optional)</label><input name="omdb" autocapitalize="off">
<button type="submit">Send to TV</button></form>"""

        fun localIp(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        }.getOrNull()
    }
}
