package com.openlit.litkoi.core.data.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import com.openlit.litkoi.core.data.net.ApiException
import com.openlit.litkoi.core.data.net.LitApi
import java.io.BufferedInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class LitApiAuthTest {

    @Test
    fun `terms 遇到首个 -401 时立即熔断不再继续枚举剩余月份`() {
        val hits = AtomicInteger(0)
        val running = AtomicBoolean(true)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            val payload = """{"code":-401,"data":"","message":"对不起，您的帐号[B24041316]已在别处登录"}"""
                .toByteArray(Charsets.UTF_8)
            while (running.get()) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    hits.incrementAndGet()
                    val header = (
                        "HTTP/1.1 200 OK\r\n" +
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
            val api = LitApi("JSESSIONID=dead", baseUrl = "http://127.0.0.1:${server.localPort}")
            val err = runCatching {
                runBlocking { api.terms(24) }
            }.exceptionOrNull() as? ApiException

            assertTrue("应抛出 auth=true 的 ApiException", err?.auth == true)
            assertEquals("遇到首个 -401 应立刻熔断，只发 1 次请求", 1, hits.get())
        } finally {
            running.set(false)
            runCatching { server.close() }
            worker.join(1_000)
        }
    }

    private data class RecordedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private data class TestResponse(
        val code: Int,
        val body: String,
        val headers: List<Pair<String, String>> = emptyList(),
    )

    private fun withTestServer(
        handler: (RecordedRequest) -> TestResponse,
        block: (baseUrl: String, requests: MutableList<RecordedRequest>) -> Unit,
    ) {
        val requests = mutableListOf<RecordedRequest>()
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
                    val parts = startLine.split(' ')
                    val method = parts.getOrElse(0) { "" }
                    val path = parts.getOrElse(1) { "" }
                    val reqHeaders = LinkedHashMap<String, String>()
                    var contentLength = 0
                    while (true) {
                        val line = readLineAscii() ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) {
                            val k = line.substring(0, idx).trim().lowercase()
                            val v = line.substring(idx + 1).trim()
                            reqHeaders[k] = v
                            if (k == "content-length") contentLength = v.toIntOrNull() ?: 0
                        }
                    }
                    val bodyBytes = if (contentLength > 0) input.readNBytes(contentLength) else ByteArray(0)
                    val recorded = RecordedRequest(method, path, reqHeaders, bodyBytes.toString(Charsets.UTF_8))
                    synchronized(requests) { requests.add(recorded) }
                    val resp = handler(recorded)
                    val payload = resp.body.toByteArray(Charsets.UTF_8)
                    val extra = resp.headers.joinToString("") { "${it.first}: ${it.second}\r\n" }
                    val header = (
                        "HTTP/1.1 ${resp.code} OK\r\n" +
                            "Content-Type: application/json; charset=UTF-8\r\n" +
                            extra +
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
            block("http://127.0.0.1:${server.localPort}", requests)
        } finally {
            running.set(false)
            runCatching { server.close() }
            worker.join(1_000)
        }
    }

    @Test
    fun `exchangeAppTicket 发送 ssologin JSON 并合并 Set-Cookie 与用户信息`() {
        withTestServer(
            handler = {
                TestResponse(
                    code = 200,
                    body = """{"code":200,"iszr":1,"user":{"token":"tok-123","userxm":"张三","userbh":"B2401"}}""",
                    headers = listOf("Set-Cookie" to "APP_SESSION=abc; Path=/; HttpOnly"),
                )
            },
        ) { baseUrl, requests ->
            val api = LitApi("JSESSIONID=jw1", baseUrl = baseUrl)
            val auth = runBlocking { api.exchangeAppTicket("ST-ticket-1") }
            assertEquals("tok-123", auth.token)
            assertEquals("张三", auth.user.name)
            assertEquals("B2401", auth.user.id)
            assertEquals("JSESSIONID=jw1; APP_SESSION=abc", auth.cookie)

            val req = requests.single()
            assertEquals("POST", req.method)
            assertEquals(LitApi.APP_SSOLOGIN_PATH, req.path)
            val payload = Json.parseToJsonElement(req.body).jsonObject
            assertEquals("ST-ticket-1", payload["ticket"]?.jsonPrimitive?.content)
            assertEquals(LitApi.APP_CAS_SERVICE, payload["service"]?.jsonPrimitive?.content)
            assertEquals(LitApi.APP_CAS_VALIDATE, payload["serverUrlPrefix"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `exemptionGrades 附带 token 与空学期并解析 xsmxsqyxcjxn`() {
        withTestServer(
            handler = {
                TestResponse(
                    code = 200,
                    body = """{"code":200,"msg":"ok","xsmxsqyxcjxn":[{"cjdm":"1","kcmc":"操作系统","xnxqmc":"2025-2026-2","zcj":"88","xf":4,"isactive":"1"}]}""",
                )
            },
        ) { baseUrl, requests ->
            val rows = runBlocking {
                LitApi("JSESSIONID=jw1", baseUrl = baseUrl).exemptionGrades("tok-123")
            }
            assertEquals(1, rows.size)
            assertEquals("操作系统", LitApi.str(rows.single(), "kcmc"))

            val req = requests.single()
            assertEquals("POST", req.method)
            assertEquals(LitApi.APP_EXEMPTION_GRADES_PATH, req.path)
            assertEquals("tok-123", req.headers["token"])
            val payload = Json.parseToJsonElement(req.body).jsonObject
            assertEquals("", payload["xnxqdm"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `exemptionGrades 遇到 JSON 401 或 HTTP 401 抛出 auth 异常`() {
        withTestServer(handler = { TestResponse(200, """{"code":401,"msg":"登录过期"}""") }) { baseUrl, _ ->
            val err = runCatching {
                runBlocking { LitApi("JSESSIONID=jw1", baseUrl).exemptionGrades("expired") }
            }.exceptionOrNull() as? ApiException
            assertTrue(err?.auth == true)
        }
        withTestServer(handler = { TestResponse(401, """{"msg":"unauthorized"}""") }) { baseUrl, _ ->
            val err = runCatching {
                runBlocking { LitApi("JSESSIONID=jw1", baseUrl).exemptionGrades("expired") }
            }.exceptionOrNull() as? ApiException
            assertTrue(err?.auth == true)
        }
    }

    @Test
    fun `exchangeAppTicket 兼容布尔 iszr true 并拒绝 iszr 为 0`() {
        withTestServer(
            handler = {
                TestResponse(
                    code = 200,
                    body = """{"code":200,"msg":"app_retrun_success_public","iszr":true,"user":{"token":"tok-bool","userxm":"张三","userbh":"B2401"}}""",
                )
            },
        ) { baseUrl, _ ->
            val auth = runBlocking { LitApi("JSESSIONID=jw1", baseUrl).exchangeAppTicket("ST-bool") }
            assertEquals("tok-bool", auth.token)
            assertEquals("张三", auth.user.name)
            assertEquals("B2401", auth.user.id)
        }
        withTestServer(
            handler = {
                TestResponse(
                    code = 200,
                    body = """{"code":200,"msg":"not allowed","iszr":0,"user":{"token":"tok-no"}}""",
                )
            },
        ) { baseUrl, _ ->
            val err = runCatching {
                runBlocking { LitApi("JSESSIONID=jw1", baseUrl).exchangeAppTicket("ST-no") }
            }.exceptionOrNull() as? ApiException
            assertTrue(err != null && !err.auth)
        }
    }

    @Test
    fun `appTokenUser 携带 token 读取用户信息`() {
        withTestServer(
            handler = {
                TestResponse(
                    code = 200,
                    body = """{"code":200,"msg":"ok","user":{"token":"tok-123","userxm":"李四","userAccount":"B2402"}}""",
                )
            },
        ) { baseUrl, requests ->
            val user = runBlocking { LitApi("JSESSIONID=jw1", baseUrl).appTokenUser("tok-123") }
            assertEquals("李四", user.name)
            assertEquals("B2402", user.id)
            val req = requests.single()
            assertEquals("GET", req.method)
            assertEquals(LitApi.APP_ISTOKEN_PATH, req.path)
            assertEquals("tok-123", req.headers["token"])
        }
    }
}
