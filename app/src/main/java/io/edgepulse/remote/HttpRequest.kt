package io.edgepulse.remote

import java.io.InputStream
import java.net.URLDecoder

class BadRequest(message: String) : Exception(message)

class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
) {
    /** Token from "Authorization: Bearer ..." or, failing that, the "token" query parameter. */
    val bearerToken: String?
        get() = headers["authorization"]
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring(7)?.trim()
            ?: query["token"]

    companion object {
        const val MAX_HEAD_BYTES = 8 * 1024

        /** Reads and parses the request head. Bodies are never read: the API is read-only. */
        fun read(input: InputStream, deadlineMs: Long = Long.MAX_VALUE): HttpRequest {
            val head = StringBuilder()
            var matched = 0
            val started = System.nanoTime()
            while (matched < 4) {
                val b = input.read()
                if ((System.nanoTime() - started) / 1_000_000 > deadlineMs) throw BadRequest("Request took too long")
                if (b < 0) throw BadRequest("Connection closed before the request was complete")
                head.append(b.toChar())
                if (head.length > MAX_HEAD_BYTES) throw BadRequest("Request header too large")
                matched = if (b == TERMINATOR[matched].code) matched + 1 else if (b == '\r'.code) 1 else 0
            }
            return parse(head.toString())
        }

        fun parse(head: String): HttpRequest {
            val lines = head.split("\r\n")
            val requestLine = lines.firstOrNull()?.split(' ') ?: throw BadRequest("Empty request")
            if (requestLine.size != 3 || !requestLine[2].startsWith("HTTP/")) throw BadRequest("Malformed request line")
            val target = requestLine[1]
            if (!target.startsWith("/")) throw BadRequest("Unsupported request target")
            val headers = HashMap<String, String>()
            for (line in lines.drop(1)) {
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) throw BadRequest("Malformed header")
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
            val queryStart = target.indexOf('?')
            val path = decode(if (queryStart < 0) target else target.substring(0, queryStart))
            val query = if (queryStart < 0) emptyMap() else parseQuery(target.substring(queryStart + 1))
            return HttpRequest(requestLine[0].uppercase(), path, query, headers)
        }

        fun parseQuery(query: String): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            for (pair in query.split('&')) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                val key = decode(if (eq < 0) pair else pair.substring(0, eq))
                val value = if (eq < 0) "" else decode(pair.substring(eq + 1))
                if (key.isNotEmpty()) result[key] = value
            }
            return result
        }

        private fun decode(text: String): String = try {
            URLDecoder.decode(text, "UTF-8")
        } catch (e: IllegalArgumentException) {
            throw BadRequest("Malformed percent-encoding")
        }

        private const val TERMINATOR = "\r\n\r\n"
    }
}
