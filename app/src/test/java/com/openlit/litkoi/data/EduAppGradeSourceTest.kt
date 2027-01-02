package com.openlit.litkoi.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.openlit.litkoi.core.data.net.LitApi
import com.openlit.litkoi.testStore
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EduAppGradeSourceTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store by lazy { testStore(context) }

    @Before
    fun reset() {
        context.getSharedPreferences("litkb", Context.MODE_PRIVATE).edit().clear().commit()
        store.clearAll()
    }

    private fun withServer(
        handler: (path: String, token: String?) -> Pair<Int, String>,
        block: (baseUrl: String) -> Unit,
    ) {
        val running = AtomicBoolean(true)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            while (running.get()) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    val input = BufferedInputStream(s.getInputStream())
                    val lineBuf = StringBuilder()
                    fun readLineAscii(): String? {
                        lineBuf.setLength(0)
                        while (true) {
                            val b = input.read()
                            if (b == -1) return if (lineBuf.isEmpty()) null else lineBuf.toString()
                            if (b == '\n'.code) {
                                if (lineBuf.isNotEmpty() && lineBuf.last() == '\r') {
                                    lineBuf.setLength(lineBuf.length - 1)
                                }
                                return lineBuf.toString()
                            }
                            lineBuf.append(b.toChar())
                        }
                    }
                    val startLine = readLineAscii() ?: return@use
                    val path = startLine.split(' ').getOrElse(1) { "" }
                    var contentLength = 0
                    var token: String? = null
                    while (true) {
                        val h = readLineAscii() ?: break
                        if (h.isEmpty()) break
                        val idx = h.indexOf(':')
                        if (idx > 0) {
                            val k = h.substring(0, idx).trim().lowercase()
                            val v = h.substring(idx + 1).trim()
                            if (k == "content-length") contentLength = v.toIntOrNull() ?: 0
                            if (k == "token") token = v
                        }
                    }
                    if (contentLength > 0) input.readNBytes(contentLength)
                    val (code, body) = handler(path, token)
                    val payload = body.toByteArray(Charsets.UTF_8)
                    val header = (
                        "HTTP/1.1 $code OK\r\n" +
                            "Content-Type: application/json; charset=UTF-8\r\n" +
                            "Content-Length: ${payload.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        ).toByteArray(Charsets.US_ASCII)
                    s.getOutputStream().apply {
                        write(header)
                        write(payload)
                        flush()
                    }
                }
            }
        }
        try {
            block("http://127.0.0.1:${server.localPort}")
        } finally {
            running.set(false)
            runCatching { server.close() }
            worker.join(1_000)
        }
    }

    @Test
    fun `复用缓存 token 时不重复获取 ticket`() {
        store.session.cookie = "JSESSIONID=jw-1"
        store.session.eduAppToken = "cached-tok"
        val ticketCalls = AtomicInteger(0)

        withServer(
            handler = { path, token ->
                assertEquals(LitApi.APP_EXEMPTION_GRADES_PATH, path)
                assertEquals("cached-tok", token)
                200 to """{"code":200,"xsmxsqyxcjxn":[{"cjdm":"1","kcmc":"编译原理","xnxqmc":"2026-2027-1","zcj":"90","xf":3,"isactive":"1"}]}"""
            },
        ) { baseUrl ->
            val source = EduAppGradeSource(
                store = store,
                obtainTicket = {
                    ticketCalls.incrementAndGet()
                    "ST-should-not-use"
                },
                tryCasAutoLogin = { CasAutoAuth.Result.Skipped("unused") },
                apiFactory = { cookie -> LitApi(cookie, baseUrl) },
            )
            val result = runBlocking { source.fetch("JSESSIONID=jw-1") }
            assertEquals(0, ticketCalls.get())
            assertEquals(1, result.rows.size)
        }
    }

    @Test
    fun `缓存 token 过期时清除后只换票一次并保存新 token`() {
        store.session.cookie = "JSESSIONID=jw-1"
        store.session.eduAppToken = "expired-tok"
        val ticketCalls = AtomicInteger(0)

        withServer(
            handler = { path, token ->
                when (path) {
                    LitApi.APP_SSOLOGIN_PATH ->
                        200 to """{"code":200,"iszr":1,"user":{"token":"fresh-tok","userxm":"张三","userbh":"B2401"}}"""
                    LitApi.APP_EXEMPTION_GRADES_PATH ->
                        if (token == "expired-tok") {
                            200 to """{"code":401,"msg":"expired"}"""
                        } else {
                            200 to """{"code":200,"xsmxsqyxcjxn":[{"cjdm":"2","kcmc":"操作系统","xnxqmc":"2026-2027-1","zcj":"85","xf":4,"isactive":"1"}]}"""
                        }
                    else -> 404 to """{"code":404}"""
                }
            },
        ) { baseUrl ->
            val source = EduAppGradeSource(
                store = store,
                obtainTicket = {
                    ticketCalls.incrementAndGet()
                    "ST-fresh"
                },
                tryCasAutoLogin = { CasAutoAuth.Result.Skipped("unused") },
                apiFactory = { cookie -> LitApi(cookie, baseUrl) },
            )
            val result = runBlocking { source.fetch("JSESSIONID=jw-1") }
            assertEquals(1, ticketCalls.get())
            assertEquals("fresh-tok", store.session.eduAppToken)
            assertEquals("张三", result.user.name)
            assertEquals(1, result.rows.size)
        }
    }

    @Test
    fun `换票过程中切换账号时不写入旧账号 token`() {
        store.session.cookie = "JSESSIONID=old-account"
        withServer(
            handler = { path, _ ->
                if (path == LitApi.APP_SSOLOGIN_PATH) {
                    store.session.cookie = "JSESSIONID=new-account"
                    200 to """{"code":200,"iszr":1,"user":{"token":"stale-tok","userxm":"旧","userbh":"B0"}}"""
                } else {
                    500 to "{}"
                }
            },
        ) { baseUrl ->
            val source = EduAppGradeSource(
                store = store,
                obtainTicket = { "ST-old" },
                tryCasAutoLogin = { CasAutoAuth.Result.Skipped("unused") },
                apiFactory = { cookie -> LitApi(cookie, baseUrl) },
            )
            val result = runBlocking { source.fetch("JSESSIONID=old-account") }
            assertTrue(result.rows.isEmpty())
            assertEquals("", store.session.eduAppToken)
        }
    }

    @Test
    fun `无法获取 ticket 时静默返回空结果`() {
        store.session.cookie = "JSESSIONID=jw-1"
        val source = EduAppGradeSource(
            store = store,
            obtainTicket = { null },
            tryCasAutoLogin = { CasAutoAuth.Result.Skipped("no-creds") },
            apiFactory = { cookie -> LitApi(cookie, "http://127.0.0.1:1") },
        )
        val result = runBlocking { source.fetch("JSESSIONID=jw-1") }
        assertTrue(result.rows.isEmpty())
        assertEquals("", store.session.eduAppToken)
    }
}
