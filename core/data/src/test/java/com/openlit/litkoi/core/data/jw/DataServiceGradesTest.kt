package com.openlit.litkoi.core.data.jw

import com.openlit.litkoi.core.data.net.ApiException
import com.openlit.litkoi.core.data.net.LitApi
import com.openlit.litkoi.core.model.User
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataServiceGradesTest {

    private fun obj(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private fun withGradeServer(
        handler: () -> Pair<Int, String>,
        block: (baseUrl: String) -> Unit,
    ) {
        val running = AtomicBoolean(true)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            while (running.get()) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    val input = BufferedInputStream(s.getInputStream())
                    var contentLength = 0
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
                    readLineAscii() ?: return@use
                    while (true) {
                        val h = readLineAscii() ?: break
                        if (h.isEmpty()) break
                        if (h.lowercase().startsWith("content-length:")) {
                            contentLength = h.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                    }
                    if (contentLength > 0) input.readNBytes(contentLength)
                    val (status, body) = handler()
                    val payload = body.toByteArray(Charsets.UTF_8)
                    val header = (
                        "HTTP/1.1 $status OK\r\n" +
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
    fun `合并去重时正式成绩优先且保留绩点并补充免修新成绩`() {
        val primary = listOf(
            obj("""{"cjdm":"101","xnxqmc":"2025-2026-2","kcmc":"Java程序设计","xf":3,"zcjfs":76,"cjjd":2.6,"cjfsmc":"百分制","xsxm":"张三","xsbh":"B2401"}"""),
            obj("""{"cjdm":"102","xnxqmc":"2025-2026-1","kcmc":"离散数学","xf":3.5,"zcjfs":60,"cjjd":1.0,"cjfsmc":"百分制","xsxm":"张三","xsbh":"B2401"}"""),
        )
        val extra = listOf(
            obj("""{"cjdm":"101","xnxqmc":"2025-2026-2","kcmc":"Java程序设计","xf":3,"zcj":"80","isactive":"1"}"""),
            obj("""{"cjdm":"999","xnxqmc":"2025-2026-1","kcmc":"离散数学","xf":3.5,"zcj":"65","isactive":"1"}"""),
            obj("""{"cjdm":"201","xnxqdm":"202502","kcmc":"操作系统","xf":4,"zcj":"88","isactive":"1"}"""),
            obj("""{"cjdm":"202","xnxqmc":"2025-2026-2","kcmc":"专业认识实习","xf":1,"zcj":"良好","isactive":"1"}"""),
        )

        val merged = DataService.mergeGradeRows(primary, extra)
        assertEquals(4, merged.size)

        val grades = DataService.buildGrades(merged)
        assertEquals(2, grades.terms.size)

        val latest = grades.terms[0]
        assertEquals("2025-2026-2", latest.name)
        assertEquals(3, latest.items.size)

        val java = latest.items.first { it.course == "Java程序设计" }
        assertEquals(76.0, java.score)
        assertEquals("", java.scoreText)
        assertEquals(2.6, java.gp)

        val os = latest.items.first { it.course == "操作系统" }
        assertEquals(88.0, os.score)
        assertEquals("", os.scoreText)
        assertNull(os.gp)

        val practice = latest.items.first { it.course == "专业认识实习" }
        assertNull(practice.score)
        assertEquals("良好", practice.scoreText)
        assertNull(practice.gp)
    }

    @Test
    fun `免修列表同课程重复时优先保留有效记录且按较大 cjdm 决胜`() {
        val extra = listOf(
            obj("""{"cjdm":"301","xnxqmc":"2025-2026-2","kcmc":"计算机网络","xf":3,"zcj":"55","isactive":"0"}"""),
            obj("""{"cjdm":"302","xnxqmc":"2025-2026-2","kcmc":"计算机网络","xf":3,"zcj":"78","isactive":"1"}"""),
            obj("""{"cjdm":"303","xnxqmc":"2025-2026-2","kcmc":"软件工程","xf":2,"zcj":"81","isactive":"1"}"""),
            obj("""{"cjdm":"305","xnxqmc":"2025-2026-2","kcmc":"软件工程","xf":2,"zcj":"86","isactive":"1"}"""),
        )

        val merged = DataService.mergeGradeRows(emptyList(), extra)
        assertEquals(2, merged.size)
        val grades = DataService.buildGrades(merged)
        val items = grades.terms.single().items
        assertEquals(78.0, items.first { it.course == "计算机网络" }.score)
        assertEquals(86.0, items.first { it.course == "软件工程" }.score)
    }

    @Test
    fun `正式成绩成功但为空时可使用免修成绩与 resolveUser`() {
        withGradeServer(handler = { 200 to """{"rows":[]}""" }) { baseUrl ->
            var resolved = false
            val result = runBlocking {
                DataService.fetchMergedGrades(LitApi("JSESSIONID=ok", baseUrl)) {
                    DataService.ExtraGrades(
                        rows = listOf(obj("""{"cjdm":"401","xnxqmc":"2026-2027-1","kcmc":"编译原理","xf":3,"zcj":"91","isactive":"1"}""")),
                        resolveUser = {
                            resolved = true
                            User("李四", "B2402")
                        },
                    )
                }
            }
            assertTrue(resolved)
            assertEquals("李四", result.user.name)
            assertEquals("B2402", result.user.id)
            assertEquals(1, result.grades.terms.single().items.size)
            assertEquals(91.0, result.grades.terms.single().items.single().score)
        }
    }

    @Test
    fun `正式成绩报认证失效时直接抛出 auth 异常`() {
        withGradeServer(handler = { 200 to """{"code":-401,"message":"未登录"}""" }) { baseUrl ->
            val err = runCatching {
                runBlocking {
                    DataService.fetchMergedGrades(LitApi("JSESSIONID=dead", baseUrl)) {
                        DataService.ExtraGrades(
                            rows = listOf(obj("""{"cjdm":"401","xnxqmc":"2026-2027-1","kcmc":"编译原理","xf":3,"zcj":"91"}""")),
                        )
                    }
                }
            }.exceptionOrNull() as? ApiException
            assertTrue(err?.auth == true)
        }
    }

    @Test
    fun `免修接口失败时不影响正式成绩返回`() {
        val body = """{"rows":[{"cjdm":"501","xnxqmc":"2025-2026-2","kcmc":"算法设计","xf":3,"zcjfs":89,"cjjd":3.9,"xsxm":"王五","xsbh":"B2403"}]}"""
        withGradeServer(handler = { 200 to body }) { baseUrl ->
            val result = runBlocking {
                DataService.fetchMergedGrades(LitApi("JSESSIONID=ok", baseUrl)) {
                    throw ApiException(false, "免修接口超时")
                }
            }
            assertEquals("王五", result.user.name)
            assertEquals(1, result.grades.terms.single().items.size)
            assertEquals(89.0, result.grades.terms.single().items.single().score)
        }
    }
}
