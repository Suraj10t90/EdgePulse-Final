package io.edgepulse

import io.edgepulse.model.Sample
import io.edgepulse.remote.BadRequest
import io.edgepulse.remote.FtpClient
import io.edgepulse.remote.FtpException
import io.edgepulse.remote.HttpRequest
import io.edgepulse.remote.HttpServer
import io.edgepulse.remote.ServerState
import io.edgepulse.remote.TelemetrySource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class RemoteTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val samples = (1..30).map { Sample(timestamp = it * 1000L, rttMs = it.toDouble()) }
    private val server = HttpServer(scope, object : TelemetrySource {
        override fun recent(count: Int) = samples.takeLast(count)
        override fun deviceId() = "UE-1"
        override fun appVersion() = "test"
        override fun recordingSessionId(): Long? = null
    })

    @After
    fun tearDown() {
        server.stop()
        scope.cancel()
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    /** Sends raw bytes and returns the status code and body. */
    private fun exchange(port: Int, raw: String): Pair<Int, String> = Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = 5000
        socket.getOutputStream().apply { write(raw.toByteArray()); flush() }
        val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        val status = response.substringAfter(' ').take(3).toInt()
        status to response.substringAfter("\r\n\r\n", "")
    }

    private fun get(port: Int, target: String, token: String? = null): Pair<Int, String> {
        val auth = token?.let { "Authorization: Bearer $it\r\n" }.orEmpty()
        return exchange(port, "GET $target HTTP/1.1\r\nHost: x\r\n$auth\r\n")
    }

    @Test
    fun `request line headers and query are parsed`() {
        val r = HttpRequest.parse("GET /api/v1/samples?n=20&host_id=lab%20pc&flag HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer abc\r\n\r\n")
        assertEquals("GET", r.method)
        assertEquals("/api/v1/samples", r.path)
        assertEquals("20", r.query["n"])
        assertEquals("lab pc", r.query["host_id"])
        assertEquals("", r.query["flag"])
        assertEquals("abc", r.bearerToken)
        assertEquals("q", HttpRequest.parse("GET /?token=q HTTP/1.1\r\n\r\n").bearerToken)
        assertNull(HttpRequest.parse("GET / HTTP/1.1\r\n\r\n").bearerToken)
    }

    @Test
    fun `malformed requests are rejected`() {
        assertThrows(BadRequest::class.java) { HttpRequest.parse("GET\r\n\r\n") }
        assertThrows(BadRequest::class.java) { HttpRequest.parse("GET http://evil/ HTTP/1.1\r\n\r\n") }
        assertThrows(BadRequest::class.java) { HttpRequest.parse("GET /%zz HTTP/1.1\r\n\r\n") }
        assertThrows(BadRequest::class.java) { HttpRequest.parse("GET / HTTP/1.1\r\nno-colon\r\n\r\n") }
        val huge = "GET / HTTP/1.1\r\nX: " + "a".repeat(HttpRequest.MAX_HEAD_BYTES) + "\r\n\r\n"
        assertThrows(BadRequest::class.java) { HttpRequest.read(ByteArrayInputStream(huge.toByteArray())) }
        assertThrows(BadRequest::class.java) { HttpRequest.read(ByteArrayInputStream("GET / HTTP/1.1\r\n".toByteArray())) }
    }

    @Test
    fun `server enforces the token`() {
        val port = freePort()
        server.start(port, requiredToken = "secret")
        assertEquals(ServerState.Running(port), server.state.value)
        assertEquals(401, get(port, "/api/v1/status").first)
        assertEquals(401, get(port, "/api/v1/status", "wrong").first)
        assertEquals(200, get(port, "/api/v1/status", "secret").first)
        assertEquals(200, get(port, "/api/v1/status?token=secret").first)
    }

    @Test
    fun `server serves bounded samples`() {
        val port = freePort()
        server.start(port, requiredToken = null)
        val (status, body) = get(port, "/api/v1/samples?n=5")
        assertEquals(200, status)
        val array = Json.parseToJsonElement(body).jsonArray
        assertEquals(5, array.size)
        assertEquals(30_000L, array.last().jsonObject["timestamp"]!!.jsonPrimitive.content.toLong())

        assertEquals(2, Json.parseToJsonElement(get(port, "/api/v1/samples?n=30&since=28000").second).jsonArray.size)
        assertEquals(400, get(port, "/api/v1/samples?n=-5").first)
        assertEquals(400, get(port, "/api/v1/samples?n=100000").first)
        assertEquals(400, get(port, "/api/v1/samples?n=abc").first)
        assertEquals(30, Json.parseToJsonElement(get(port, "/api/v1/samples").second).jsonArray.size)

        val latest = Json.parseToJsonElement(get(port, "/api/v1/latest").second).jsonObject
        assertEquals(30.0, latest["rttMs"]!!.jsonPrimitive.content.toDouble(), 1e-9)
    }

    @Test
    fun `server keeps the legacy endpoint and rejects everything else`() {
        val port = freePort()
        server.start(port, requiredToken = null)
        val legacy = Json.parseToJsonElement(get(port, "/logs?n=1&host_id=lab&device_id=UE-1").second).jsonArray
        assertEquals(30.0, legacy[0].jsonObject["ping"]!!.jsonPrimitive.content.toDouble(), 1e-9)
        assertEquals(403, get(port, "/logs?device_id=other").first)
        assertEquals(404, get(port, "/etc/passwd").first)
        assertEquals(405, exchange(port, "POST /logs HTTP/1.1\r\n\r\n").first)
        assertEquals(400, exchange(port, "nonsense\r\n\r\n").first)
        assertTrue(server.accessLog.value.isNotEmpty())
    }

    @Test
    fun `server survives clients that vanish or stall`() {
        val port = freePort()
        server.start(port, requiredToken = null)
        // Garbage, then an abrupt reset before the reply can be written.
        repeat(20) {
            Socket("127.0.0.1", port).use { socket ->
                socket.setSoLinger(true, 0)
                socket.getOutputStream().apply { write("X\r\n\r\n".toByteArray()); flush() }
            }
        }
        // A client that opens a connection and says nothing must not block others.
        val idle = Socket("127.0.0.1", port)
        try {
            assertEquals(200, get(port, "/api/v1/status").first)
        } finally {
            idle.close()
        }
        assertEquals(ServerState.Running(port), server.state.value)
    }

    @Test
    fun `since is applied before the limit`() {
        val port = freePort()
        server.start(port, requiredToken = null)
        val rows = Json.parseToJsonElement(get(port, "/api/v1/samples?n=3&since=10000").second).jsonArray
        assertEquals(listOf(28_000L, 29_000L, 30_000L), rows.map { it.jsonObject["timestamp"]!!.jsonPrimitive.content.toLong() })
    }

    @Test
    fun `multi-line ftp reply may end on a bare code`() {
        val reply = FtpClient.readReply(BufferedReader(StringReader("226-Closing\r\n226\r\n")))
        assertEquals(226, reply.code)
    }

    @Test
    fun `server reports a port that is already taken`() {
        ServerSocket(0).use { taken ->
            server.start(taken.localPort, null)
            assertTrue(server.state.value is ServerState.Failed)
        }
    }

    @Test
    fun `ftp replies are parsed including multi-line`() {
        fun reply(text: String) = FtpClient.readReply(BufferedReader(StringReader(text)))
        assertEquals(FtpClient.Reply(220, "ready"), reply("220 ready\r\n"))
        val multi = reply("230-Welcome\r\n line two\r\n230 Done\r\n")
        assertEquals(230, multi.code)
        assertTrue(multi.text.endsWith("Done"))
        assertThrows(FtpException::class.java) { reply("") }
        assertThrows(FtpException::class.java) { reply("oops\r\n") }
    }

    @Test
    fun `passive replies are parsed`() {
        assertEquals("192.168.1.5" to 50000, FtpClient.parsePasv("Entering Passive Mode (192,168,1,5,195,80)."))
        assertEquals(2222, FtpClient.parseEpsv("Entering Extended Passive Mode (|||2222|)"))
        assertThrows(FtpException::class.java) { FtpClient.parsePasv("nope") }
        assertThrows(FtpException::class.java) { FtpClient.parsePasv("(999,1,1,1,1,1)") }
        assertThrows(FtpException::class.java) { FtpClient.parseEpsv("(|||99999|)") }
    }

    @Test
    fun `ftp client uploads to a server`() {
        val fake = FakeFtpServer(extendedPassive = true)
        FtpClient("127.0.0.1", fake.port, timeoutMs = 5000).use { client ->
            client.connect("android", "pw")
            client.changeDirectory("telemetry/ue1")
            assertEquals(5L, client.upload("latest.json", ByteArrayInputStream("hello".toByteArray())))
        }
        fake.join()
        assertEquals("hello", fake.stored["latest.json"])
        assertEquals(listOf("telemetry", "ue1"), fake.directories)
        assertEquals("pw", fake.password)
    }

    @Test
    fun `ftp client falls back to PASV and reports refused logins`() {
        val fake = FakeFtpServer(extendedPassive = false)
        FtpClient("127.0.0.1", fake.port, timeoutMs = 5000).use { client ->
            client.connect("android", "pw")
            client.upload("a.json", ByteArrayInputStream("x".toByteArray()))
        }
        fake.join()
        assertEquals("x", fake.stored["a.json"])

        val locked = FakeFtpServer(extendedPassive = true, acceptLogin = false)
        val error = assertThrows(FtpException::class.java) {
            FtpClient("127.0.0.1", locked.port, timeoutMs = 5000).use { it.connect("android", "bad") }
        }
        assertTrue(error.message!!.contains("Login refused"))
    }

    @Test
    fun `ftp client refuses names that could inject commands`() {
        val fake = FakeFtpServer(extendedPassive = true)
        FtpClient("127.0.0.1", fake.port, timeoutMs = 5000).use { client ->
            client.connect("android", "pw")
            assertThrows(FtpException::class.java) { client.upload("a\r\nDELE b", ByteArrayInputStream(ByteArray(0))) }
            assertThrows(FtpException::class.java) { client.upload("../a", ByteArrayInputStream(ByteArray(0))) }
        }
    }
}

/** Just enough of an FTP server to exercise the client over real sockets. */
private class FakeFtpServer(private val extendedPassive: Boolean, private val acceptLogin: Boolean = true) {
    private val control = ServerSocket(0)
    val port: Int get() = control.localPort
    val stored = HashMap<String, String>()
    val directories = ArrayList<String>()
    var password: String? = null

    private val worker = thread {
        control.use { server ->
            server.accept().use { socket ->
                val input = socket.getInputStream().bufferedReader()
                val out = socket.getOutputStream()
                fun send(line: String) { out.write("$line\r\n".toByteArray()); out.flush() }
                var data: ServerSocket? = null
                val known = HashSet<String>()
                send("220-Fake FTP")
                send("220 ready")
                while (true) {
                    val line = input.readLine() ?: break
                    val verb = line.substringBefore(' ').uppercase()
                    val arg = line.substringAfter(' ', "")
                    when (verb) {
                        "USER" -> send("331 password required")
                        "PASS" -> { password = arg; send(if (acceptLogin) "230 ok" else "530 Login incorrect") }
                        "TYPE" -> send("200 ok")
                        "CWD" -> if (arg == "/" || arg in known) send("250 ok") else send("550 no such directory")
                        "MKD" -> { known += arg; directories += arg; send("257 created") }
                        "EPSV" -> if (extendedPassive) {
                            data = ServerSocket(0); send("229 Entering Extended Passive Mode (|||${data.localPort}|)")
                        } else send("500 unknown command")
                        "PASV" -> {
                            data = ServerSocket(0)
                            val p = data.localPort
                            // Advertise an unroutable address, as a server behind NAT would.
                            send("227 Entering Passive Mode (10,255,255,1,${p shr 8},${p and 0xFF})")
                        }
                        "STOR" -> {
                            send("150 go ahead")
                            data!!.use { d -> d.accept().use { stored[arg] = it.getInputStream().readBytes().toString(Charsets.UTF_8) } }
                            send("226 done")
                        }
                        "QUIT" -> { send("221 bye"); break }
                        else -> send("502 not implemented")
                    }
                }
            }
        }
    }

    fun join() = worker.join(5000)
}
