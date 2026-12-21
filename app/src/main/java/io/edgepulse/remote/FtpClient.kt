package io.edgepulse.remote

import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket

class FtpException(message: String) : IOException(message)

/**
 * Minimal FTP client for uploads (RFC 959, with EPSV from RFC 2428). FTP is unencrypted:
 * credentials and data cross the network in clear text, so it belongs on trusted networks only.
 */
class FtpClient(
    private val host: String,
    private val port: Int,
    private val timeoutMs: Int = 10_000,
    private val log: (String) -> Unit = {},
) : Closeable {

    @Volatile private var control: Socket? = null
    @Volatile private var data: Socket? = null

    /** Unblocks any read or write in progress, from another thread, by closing the sockets. */
    fun abort() {
        runCatching { data?.close() }
        runCatching { control?.close() }
    }
    private lateinit var reader: BufferedReader
    private lateinit var writer: OutputStreamWriter

    fun connect(username: String, password: String) {
        val socket = Socket()
        socket.connect(InetSocketAddress(host, port), timeoutMs)
        socket.soTimeout = timeoutMs
        control = socket
        reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
        writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)

        expect(readReply(), 220)
        log("Connected to $host:$port")
        var reply = command("USER $username")
        if (reply.code == 331) reply = command("PASS $password", shown = "PASS ****")
        if (reply.code != 230 && reply.code != 202) throw FtpException("Login refused: ${reply.text}")
        log("Signed in as $username")
        expect(command("TYPE I"), 200)
    }

    /** Changes into [path], creating each missing directory on the way. */
    fun changeDirectory(path: String) {
        val parts = path.split('/').filter { it.isNotBlank() }
        if (path.startsWith("/")) expect(command("CWD /"), 250)
        for (part in parts) {
            requireSafe(part)
            if (command("CWD $part").code != 250) {
                val made = command("MKD $part")
                if (made.code != 257 && made.code != 250) throw FtpException("Cannot create directory $part: ${made.text}")
                expect(command("CWD $part"), 250)
            }
        }
    }

    fun upload(remoteName: String, content: InputStream): Long {
        requireSafe(remoteName)
        val data = openPassive().also { this.data = it }
        var sent = 0L
        try {
            val start = command("STOR $remoteName")
            if (start.code != 150 && start.code != 125) throw FtpException("Upload refused: ${start.text}")
            data.getOutputStream().use { out ->
                val chunk = ByteArray(16 * 1024)
                while (true) {
                    val read = content.read(chunk)
                    if (read < 0) break
                    out.write(chunk, 0, read)
                    sent += read
                }
                out.flush()
            }
        } finally {
            runCatching { data.close() }
            this.data = null
        }
        val done = readReply()
        if (done.code != 226 && done.code != 250) throw FtpException("Transfer not confirmed: ${done.text}")
        log("Stored $remoteName ($sent bytes)")
        return sent
    }

    private fun openPassive(): Socket {
        val extended = command("EPSV")
        // The data connection goes to the same address the control connection reached. Servers
        // behind NAT often advertise an unroutable one, and resolving the name again could pick
        // a different address family.
        val peer = control?.inetAddress ?: throw FtpException("Not connected")
        val address = if (extended.code == 229) {
            InetSocketAddress(peer, parseEpsv(extended.text))
        } else {
            val passive = command("PASV")
            if (passive.code != 227) throw FtpException("Passive mode refused: ${passive.text}")
            InetSocketAddress(peer, parsePasv(passive.text).second)
        }
        return Socket().apply {
            connect(address, timeoutMs)
            soTimeout = timeoutMs
        }
    }

    private fun command(line: String, shown: String = line): Reply {
        if (line.any { it == '\r' || it == '\n' }) throw FtpException("Illegal character in command")
        writer.write(line + "\r\n")
        writer.flush()
        val reply = readReply()
        log("$shown → ${reply.code}")
        return reply
    }

    private fun readReply(): Reply = readReply(reader)

    private fun expect(reply: Reply, code: Int) {
        if (reply.code != code) throw FtpException(reply.text.ifBlank { "Unexpected reply ${reply.code}" })
    }

    private fun requireSafe(name: String) {
        if (name.isBlank() || name.any { it == '\r' || it == '\n' || it == '/' || it.code == 0 }) {
            throw FtpException("Invalid remote name")
        }
    }

    override fun close() {
        val socket = control ?: return
        runCatching {
            writer.write("QUIT\r\n")
            writer.flush()
        }
        runCatching { socket.close() }
        control = null
    }

    data class Reply(val code: Int, val text: String)

    companion object {
        /** Reads one reply, following the multi-line form "123-first ... 123 last". */
        fun readReply(reader: BufferedReader): Reply {
            val first = reader.readLine() ?: throw FtpException("Server closed the connection")
            val code = first.take(3).toIntOrNull() ?: throw FtpException("Malformed reply: $first")
            if (first.length > 3 && first[3] == '-') {
                val text = StringBuilder(first.substring(4))
                while (true) {
                    val next = reader.readLine() ?: throw FtpException("Server closed the connection")
                    if (next.startsWith("$code ") || next == code.toString()) {
                        text.append('\n').append(next.drop(4))
                        break
                    }
                    text.append('\n').append(next)
                }
                return Reply(code, text.toString())
            }
            return Reply(code, first.drop(4))
        }

        private val pasv = Regex("""(\d{1,3}),(\d{1,3}),(\d{1,3}),(\d{1,3}),(\d{1,3}),(\d{1,3})""")
        private val epsv = Regex("""\(\|\|\|(\d{1,5})\|\)""")

        /** "227 Entering Passive Mode (h1,h2,h3,h4,p1,p2)" → host and port. */
        fun parsePasv(text: String): Pair<String, Int> {
            val m = pasv.find(text) ?: throw FtpException("Malformed PASV reply")
            val n = m.groupValues.drop(1).map { it.toInt() }
            if (n.any { it > 255 }) throw FtpException("Malformed PASV reply")
            return "${n[0]}.${n[1]}.${n[2]}.${n[3]}" to (n[4] shl 8) + n[5]
        }

        /** "229 Entering Extended Passive Mode (|||port|)" → port. */
        fun parseEpsv(text: String): Int {
            val port = epsv.find(text)?.groupValues?.get(1)?.toIntOrNull()
            if (port == null || port !in 1..65535) throw FtpException("Malformed EPSV reply")
            return port
        }
    }
}
