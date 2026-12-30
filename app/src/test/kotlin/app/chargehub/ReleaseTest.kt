package app.chargehub

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

/** The answer of GitHub about version 1.0.0 of 30 December 2026, without the fields that the app doesn't read. */
private const val ANSWER = """{
  "html_url": "https://github.com/adacch1/ametsuyu-lab/releases/tag/v1.0.0", "tag_name": "v1.0.0", "name": "Ametsuyu Lab 1.0.0", "draft": false, "prerelease": false,
  "assets": [
    {"name": "Ametsuyu-Lab-landscape.mp4", "state": "uploaded", "size": 11448240, "digest": "sha256:a6e5c64b2f75565622ea5badecbc6a8378ee8443bde46589ad697395bd7e9fae",
     "browser_download_url": "https://github.com/adacch1/ametsuyu-lab/releases/download/v1.0.0/Ametsuyu-Lab-landscape.mp4"},
    {"name": "Ametsuyu-Lab.apk", "state": "uploaded", "size": 4633411, "digest": "sha256:f40b11f16cceab934eebc9ecbc356156e3411937748ced805c8b5949c8b8f926",
     "browser_download_url": "https://github.com/adacch1/ametsuyu-lab/releases/download/v1.0.0/Ametsuyu-Lab.apk"},
    {"name": "Ametsuyu-Lab.apk.sha256", "state": "uploaded", "size": 83, "digest": "sha256:21ab8de42fadf8a887ec5f3d4ce3ad9835c2716717b191dc6d749a4b4178ae0e",
     "browser_download_url": "https://github.com/adacch1/ametsuyu-lab/releases/download/v1.0.0/Ametsuyu-Lab.apk.sha256"}
  ],
  "body": "The first public version of Ametsuyu Lab.\n\n- See the power, the voltage, and the current of every port live."
}"""

class ReleaseTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val apk = ByteArray(200_000) { (it * 31).toByte() }
    private val seen = mutableMapOf<String, String>()

    /** Plays GitHub: `/file` has the APK, and everything else is missing. */
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { call ->
            call.requestHeaders.forEach { (name, value) -> seen[name.lowercase()] = value.joinToString() }
            val found = call.requestURI.path == "/file"
            call.sendResponseHeaders(if (found) 200 else 404, if (found) apk.size.toLong() else -1)
            runCatching { call.responseBody.use { if (found) it.write(apk) } }
        }
        start()
    }
    private val base = "http://${server.address.hostString}:${server.address.port}"

    @After
    fun stop() = server.stop(0)

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun offer(path: String = "/file", size: Int = apk.size, sha256: String = sha256(apk)) = Release("1.1.0", "", base + path, size.toLong(), sha256)

    private val target get() = File(folder.root, "update/app.apk")

    @Test
    fun readsTheAnswerOfGitHub() {
        val release = release(ANSWER, "Ametsuyu-Lab.apk")
        assertEquals("1.0.0", release.version)
        assertEquals("https://github.com/adacch1/ametsuyu-lab/releases/download/v1.0.0/Ametsuyu-Lab.apk", release.url)
        assertEquals(4_633_411L, release.size)
        assertEquals("f40b11f16cceab934eebc9ecbc356156e3411937748ced805c8b5949c8b8f926", release.sha256)
        assertTrue(release.news, release.news.startsWith("The first public version of Ametsuyu Lab.\n\n- See the power"))
    }

    @Test
    fun saysWhenGitHubSendsSomethingElse() {
        for (answer in listOf("", "<html>", "{}", "[]", """{"tag_name":"v2.0.0","assets":[]}""", ANSWER.replace("sha256:f40b", "md5:f40b"), ANSWER.replace("Ametsuyu-Lab.apk\"", "Other.apk\"")))
            assertThrows(answer, IOException::class.java) { release(answer, "Ametsuyu-Lab.apk") }
    }

    @Test
    fun comparesVersionsAsNumbers() {
        assertTrue(isNewer("1.10.0", "1.9.0"))
        assertTrue(isNewer("1.1.1", "1.1"))
        assertTrue(isNewer("2.0.0", "1.9.9"))
        assertFalse(isNewer("1.0.0", "1.0.0"))
        assertFalse(isNewer("1.1", "1.1.0"))
        assertFalse(isNewer("1.9.0", "1.10.0"))
        // A tag that is no version must not start an update.
        for (tag in listOf("", "nightly", "1.2.0-beta", "99999999999999999999.0")) assertFalse(tag, isNewer(tag, "1.0.0"))
    }

    @Test
    fun downloadsTheFile() {
        val parts = mutableListOf<Float>()
        offer().download(target) { parts += it }
        assertArrayEquals(apk, target.readBytes())
        assertEquals(1f, parts.last())
        assertEquals(parts.sorted(), parts)
    }

    @Test
    fun tellsGitHubNothingAboutThePhone() {
        askGitHub("$base/file")
        assertEquals("Ametsuyu-Lab", seen["user-agent"])
        assertEquals(emptySet<String>(), seen.keys - setOf("user-agent", "host", "accept", "connection"))
    }

    @Test
    fun namesTheErrorOfTheServer() {
        val download = assertThrows(IOException::class.java) { offer("/missing").download(target) {} }
        val question = assertThrows(IOException::class.java) { askGitHub("$base/missing") }
        for (e in listOf(download, question)) assertTrue(e.message, "404" in e.message!!)
    }

    @Test
    fun saysWhenGitHubIsOutOfReach() {
        server.stop(0)
        for (e in listOf(assertThrows(IOException::class.java) { askGitHub("$base/file") }, assertThrows(IOException::class.java) { offer().download(target) {} }))
            assertTrue(e.message, "doesn't answer" in e.message!!)
    }

    @Test
    fun saysWhenGitHubBreaksOff() {
        // This server promises 10,000 bytes, sends 1,000, and hangs up.
        val server = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { call ->
                    call.getInputStream().bufferedReader().run { while (readLine().isNotEmpty()) Unit }
                    call.getOutputStream().write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2710\r\n".toByteArray() + apk.copyOf(1_000))
                }
            }
        }
        server.use {
            val url = "http://${it.inetAddress.hostAddress}:${it.localPort}/"
            for (e in listOf(assertThrows(IOException::class.java) { askGitHub(url) }, assertThrows(IOException::class.java) { Release("1.1.0", "", url, apk.size.toLong(), "").download(target) {} }))
                assertEquals("GitHub doesn't answer. Check the internet connection.", e.message)
        }
    }

    @Test
    fun stopsAFileThatNeverEnds() {
        assertThrows(IOException::class.java) { offer(size = 100_000).download(target) {} }
        assertTrue("${target.length()} bytes", target.length() <= 100_000)
    }

    @Test
    fun needsRoomForTheFile() {
        val e = assertThrows(IOException::class.java) { Release("1.1.0", "", "$base/file", 1L shl 60, "").download(target) {} }
        assertEquals("The phone has no room for the update.", e.message)
        assertFalse(target.exists())
    }

    @Test
    fun stopsWhenTheOwnerCancels() {
        class Canceled : RuntimeException()
        assertThrows(Canceled::class.java) { offer().download(target) { throw Canceled() } }
    }

    @Test
    fun refusesEverythingButTheRightUpdate() {
        val file = File(folder.root, "app.apk").apply { writeBytes(apk) }
        val app = Identity("app.chargehub", 11, "new key", setOf("old key", "new key"))
        val update = Identity("app.chargehub", 12, "new key", setOf("new key"))
        fun check(itself: Identity? = update, of: Identity = app, release: Release = offer()) = release.refusal(file, itself, of)

        assertNull(check())
        // The key of the update can be younger than the one of the app.
        assertNull(check(update.copy(signer = "next key", signers = setOf("new key", "next key"))))

        assertTrue(check(release = offer(size = apk.size + 1))!!, "damaged" in check(release = offer(size = apk.size + 1))!!)
        assertTrue("damaged" in check(release = offer(sha256 = sha256(ByteArray(1))))!!)
        assertTrue("damaged" in check(null, release = offer(sha256 = sha256(ByteArray(1))))!!)
        // Android can't read an APK that needs a later Android, although the file is complete.
        assertTrue("later version of Android" in check(null)!!)
        assertTrue("another app" in check(update.copy(name = "app.other"))!!)
        assertTrue("not newer" in check(update.copy(code = 11))!!)
        assertTrue("signing key" in check(update.copy(signer = "foreign key", signers = setOf("foreign key")))!!)
        // The app had this key once, but it changed it since then.
        assertTrue("signing key" in check(update.copy(signer = "old key", signers = setOf("old key")))!!)
    }
}
