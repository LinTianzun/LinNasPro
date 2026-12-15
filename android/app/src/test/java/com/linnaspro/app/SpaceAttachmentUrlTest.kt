package com.linnaspro.app

import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Space attachment URL helpers must return absolute URLs: the server stamps a
 * relative signed path (no scheme/host) and Coil/OkHttp cannot use it as-is.
 */
@RunWith(RobolectricTestRunner::class)
class SpaceAttachmentUrlTest {
    private lateinit var client: LinNasProClient

    @Before
    fun setUp() {
        Prefs.init(RuntimeEnvironment.getApplication())
        ServerConfig.baseUrl = "192.168.1.2:52780"
        client = LinNasProClient()
    }

    private fun attachment(url: String = "", thumbUrl: String = "") = SpaceAttachment(
        id = "att-1",
        name = "pic.jpg",
        size = 12L,
        mime = "image/jpeg",
        created = 0L,
        url = url,
        thumbUrl = thumbUrl,
    )

    @Test
    fun relativeAttachmentUrlGetsAbsoluteBase() {
        val a = attachment(url = "/api/space/attachment?id=att-1&exp=1&sig=s")
        assertEquals(
            "http://192.168.1.2:52780/api/space/attachment?id=att-1&exp=1&sig=s",
            client.spaceAttachmentUrl(a),
        )
    }

    @Test
    fun blankAttachmentUrlFallsBackToAbsoluteIdUrl() {
        assertEquals(
            "http://192.168.1.2:52780/api/space/attachment?id=att-1",
            client.spaceAttachmentUrl(attachment(url = "")),
        )
        assertEquals(
            "http://192.168.1.2:52780/api/space/attachment?id=att-1&dl=1",
            client.spaceAttachmentUrl(attachment(url = ""), download = true),
        )
    }

    @Test
    fun absoluteAttachmentUrlIsNotPrefixedAgain() {
        val a = attachment(url = "https://nas.example/test/api/space/attachment?id=att-1&sig=s")
        assertEquals("https://nas.example/test/api/space/attachment?id=att-1&sig=s", client.spaceAttachmentUrl(a))
    }

    @Test
    fun relativeThumbUrlGetsAbsoluteBase() {
        val a = attachment(thumbUrl = "/api/space/attachment/thumb?id=att-1&exp=1&sig=s&w=320")
        assertEquals(
            "http://192.168.1.2:52780/api/space/attachment/thumb?id=att-1&exp=1&sig=s&w=320",
            client.spaceAttachmentThumbUrl(a),
        )
    }

    @Test
    fun blankThumbUrlFallsBackToAbsoluteIdUrl() {
        assertEquals(
            "http://192.168.1.2:52780/api/space/attachment/thumb?id=att-1&w=320",
            client.spaceAttachmentThumbUrl(attachment(thumbUrl = "")),
        )
    }

    @Test
    fun spaceDownloadAttachmentToAcceptsRelativeSignedUrl() {
        val server = ServerSocket(0)
        val requestLine = AtomicReference("")
        val worker = Thread {
            try {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
                    requestLine.set(reader.readLine().orEmpty())
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = "ok".toByteArray(Charsets.UTF_8)
                    val head = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().write(head.toByteArray(Charsets.UTF_8))
                    socket.getOutputStream().write(body)
                    socket.getOutputStream().flush()
                }
            } catch (_: Exception) {
                // The assertion below reports the failure if the request never arrives.
            }
        }
        worker.start()
        try {
            ServerConfig.baseUrl = "http://127.0.0.1:${server.localPort}"
            val out = ByteArrayOutputStream()
            client.spaceDownloadAttachmentTo("att-1", "/api/space/attachment?id=att-1&exp=1&sig=s", out)
            assertEquals("ok", out.toString(Charsets.UTF_8.name()))
            assertTrue(
                "request must be sent to the absolutized path, got: ${requestLine.get()}",
                requestLine.get().startsWith("GET /api/space/attachment?id=att-1&exp=1&sig=s "),
            )
        } finally {
            server.close()
            worker.join(2000)
        }
    }
}
