package io.github.amandhakar.agentbridge

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** A small HTTP/1.1 server on 127.0.0.1 only. The tunnel is the one thing that reaches it from outside. */
class HttpServer(private val port: Int, private val handler: (Request) -> Response) {
    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

    class Response(
        val status: Int,
        val body: ByteArray = ByteArray(0),
        val contentType: String? = null,
        val headers: Map<String, String> = emptyMap(),
        /**
         * For a long-lived reply such as Server-Sent Events: called after the headers with a function that sends
         * one piece of the body at once. It returns when the reply is over; sending throws once the client is gone.
         */
        val stream: ((send: (String) -> Unit) -> Unit)? = null,
    ) {
        companion object {
            fun text(status: Int, text: String) = Response(status, text.toByteArray(), "text/plain; charset=utf-8")
            fun json(text: String) = Response(200, text.toByteArray(), "application/json")
        }
    }

    private var server: ServerSocket? = null
    private var pool: ExecutorService? = null

    @Synchronized
    fun start() {
        if (server != null) return
        val s = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1")).apply { reuseAddress = true }
        val p = Executors.newCachedThreadPool()
        server = s
        pool = p
        Thread({
            while (!s.isClosed) {
                val socket = try { s.accept() } catch (_: IOException) { break }
                p.execute { serve(socket) }
            }
        }, "bridge-http-accept").apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stop() {
        try { server?.close() } catch (_: IOException) {}
        pool?.shutdownNow()
        server = null
        pool = null
    }

    val running: Boolean get() = server?.isClosed == false

    private fun serve(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 300_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()
            try {
                while (true) {
                    val req = readRequest(input) ?: return
                    val res = try {
                        handler(req)
                    } catch (e: Throwable) {
                        BridgeState.logMcp("Error answering ${req.method} ${req.path.substringBefore("/mcp/")}: ${e.javaClass.simpleName}: ${e.message}")
                        Response.text(500, "Internal error: ${e.javaClass.simpleName}")
                    }
                    if (res.stream != null) {
                        writeStream(output, res)
                        return
                    }
                    val keepAlive = !req.headers["connection"].equals("close", ignoreCase = true)
                    write(output, res, keepAlive)
                    if (!keepAlive) return
                }
            } catch (_: SocketException) {
            } catch (_: IOException) {
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString(Charsets.ISO_8859_1.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > 16_384) throw IOException("Header line too long")
        }
        return buf.toString(Charsets.ISO_8859_1.name())
    }

    private fun readRequest(input: InputStream): Request? {
        var first = readLine(input) ?: return null
        while (first.isEmpty()) first = readLine(input) ?: return null
        val parts = first.split(' ')
        if (parts.size < 2) throw IOException("Bad request line")
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
            if (headers.size > 100) throw IOException("Too many headers")
        }
        val body = when {
            headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true -> readChunked(input)
            headers["content-length"] != null -> readFixed(input, headers["content-length"]!!.toInt())
            else -> ByteArray(0)
        }
        return Request(parts[0].uppercase(), parts[1].substringBefore('?'), headers, body)
    }

    private fun readFixed(input: InputStream, length: Int): ByteArray {
        if (length < 0 || length > MAX_BODY) throw IOException("Body too large")
        val out = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(out, read, length - read)
            if (n < 0) throw IOException("Body cut short")
            read += n
        }
        return out
    }

    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input) ?: throw IOException("Chunk cut short")
            val size = sizeLine.substringBefore(';').trim().toInt(16)
            if (size == 0) {
                while (true) { val l = readLine(input) ?: break; if (l.isEmpty()) break } // trailers
                return out.toByteArray()
            }
            if (out.size() + size > MAX_BODY) throw IOException("Body too large")
            out.write(readFixed(input, size))
            readLine(input) // CRLF after each chunk
        }
    }

    private fun write(out: OutputStream, res: Response, keepAlive: Boolean) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(res.status).append(' ').append(reason(res.status)).append("\r\n")
        if (res.contentType != null) sb.append("Content-Type: ").append(res.contentType).append("\r\n")
        sb.append("Content-Length: ").append(res.body.size).append("\r\n")
        sb.append("Cache-Control: no-store\r\n")
        for ((k, v) in res.headers) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        out.write(res.body)
        out.flush()
    }

    /** Sends a reply whose body comes in pieces (chunked), then closes the connection. */
    private fun writeStream(out: OutputStream, res: Response) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(res.status).append(' ').append(reason(res.status)).append("\r\n")
        if (res.contentType != null) sb.append("Content-Type: ").append(res.contentType).append("\r\n")
        sb.append("Transfer-Encoding: chunked\r\n")
        sb.append("Cache-Control: no-store\r\n")
        // Asks proxies in front of the tunnel not to hold the stream back.
        sb.append("X-Accel-Buffering: no\r\n")
        for ((k, v) in res.headers) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
        val send: (String) -> Unit = { piece ->
            val bytes = piece.toByteArray(Charsets.UTF_8)
            if (bytes.isNotEmpty()) {
                out.write((Integer.toHexString(bytes.size) + "\r\n").toByteArray(Charsets.ISO_8859_1))
                out.write(bytes)
                out.write("\r\n".toByteArray(Charsets.ISO_8859_1))
                out.flush()
            }
        }
        try {
            res.stream!!.invoke(send)
            out.write("0\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            out.flush()
        } catch (_: Exception) {
            // The client left, or the server is stopping (which interrupts the wait for the next message).
        }
    }

    private fun reason(code: Int) = when (code) {
        200 -> "OK"; 202 -> "Accepted"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"
        404 -> "Not Found"; 405 -> "Method Not Allowed"; 500 -> "Internal Server Error"; else -> "Status"
    }

    companion object {
        const val MAX_BODY = 4 * 1024 * 1024
    }
}
