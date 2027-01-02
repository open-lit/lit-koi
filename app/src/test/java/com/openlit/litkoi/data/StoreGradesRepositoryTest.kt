package com.openlit.litkoi.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.openlit.litkoi.core.data.jw.DataService
import com.openlit.litkoi.core.data.net.LitApi
import com.openlit.litkoi.core.model.GradeItem
import com.openlit.litkoi.core.model.GradeStat
import com.openlit.litkoi.core.model.GradeTerm
import com.openlit.litkoi.core.model.Grades
import com.openlit.litkoi.core.model.Snapshot
import com.openlit.litkoi.core.model.TimetableData
import com.openlit.litkoi.core.model.User
import com.openlit.litkoi.testStore
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StoreGradesRepositoryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store by lazy { testStore(context) }

    @Before
    fun clear() {
        context.getSharedPreferences("litkb", Context.MODE_PRIVATE).edit().clear().commit()
        store.clearAll()
    }

    @Test
    fun `无缓存无登录时要求登录`() = runTest {
        val repository = StoreGradesRepository(store)
        assertTrue(repository.state.value.requiresLogin)
        assertFalse(repository.state.value.readOnly)
    }

    @Test
    fun `有缓存无登录时保留成绩并进入只读`() {
        writeGrades()
        store.session.clearCookie()

        val repository = StoreGradesRepository(store)

        assertNotNull(repository.state.value.grades)
        assertTrue(repository.state.value.readOnly)
        assertFalse(repository.state.value.requiresLogin)
        assertEquals(1, repository.state.value.grades?.terms?.single()?.items?.size)
    }

    @Test
    fun `有缓存且有登录时可刷新`() {
        writeGrades()
        store.session.cookie = "JSESSIONID=test"

        val repository = StoreGradesRepository(store)

        assertFalse(repository.state.value.readOnly)
        assertFalse(repository.state.value.requiresLogin)
    }

    @Test
    fun `无登录刷新不发网络请求且保持只读`() = runTest {
        writeGrades()
        store.session.clearCookie()
        val repository = StoreGradesRepository(store)

        repository.refresh()

        assertTrue(repository.state.value.readOnly)
        assertFalse(repository.state.value.isRefreshing)
    }

    @Test
    fun `刷新时合并正式成绩与免修替换课程成绩`() {
        store.session.cookie = "JSESSIONID=ok"
        val primaryBody = """{"rows":[{"cjdm":"1","xnxqmc":"2025-2026-2","kcmc":"Java程序设计","xf":3,"zcjfs":76,"cjjd":2.6,"xsxm":"张三","xsbh":"B2401"}]}"""
        val extraRow = Json.parseToJsonElement(
            """{"cjdm":"2","xnxqmc":"2025-2026-2","kcmc":"操作系统","xf":4,"zcj":"90","isactive":"1"}""",
        ).jsonObject
        withGradeServer(primaryBody) { baseUrl ->
            val repository = StoreGradesRepository(
                store = store,
                fetchExtraGrades = { DataService.ExtraGrades(rows = listOf(extraRow)) },
                apiFactory = { cookie -> LitApi(cookie, baseUrl) },
            )
            runBlocking { repository.refresh() }
            val items = repository.state.value.grades?.terms?.single()?.items.orEmpty()
            assertEquals(2, items.size)
            assertEquals(76.0, items.first { it.course == "Java程序设计" }.score)
            assertEquals(2.6, items.first { it.course == "Java程序设计" }.gp)
            assertEquals(90.0, items.first { it.course == "操作系统" }.score)
        }
    }

    @Test
    fun `正式成绩为空时仍可用免修成绩与用户身份完成刷新`() {
        store.session.cookie = "JSESSIONID=ok"
        val extraRow = Json.parseToJsonElement(
            """{"cjdm":"2","xnxqmc":"2026-2027-1","kcmc":"编译原理","xf":3,"zcj":"良好","isactive":"1"}""",
        ).jsonObject
        withGradeServer("""{"rows":[]}""") { baseUrl ->
            val repository = StoreGradesRepository(
                store = store,
                fetchExtraGrades = {
                    DataService.ExtraGrades(
                        rows = listOf(extraRow),
                        user = User("张三", "B2401"),
                    )
                },
                apiFactory = { cookie -> LitApi(cookie, baseUrl) },
            )
            runBlocking { repository.refresh() }
            val item = repository.state.value.grades?.terms?.single()?.items?.single()
            assertEquals("编译原理", item?.course)
            assertEquals("良好", item?.scoreText)
            assertEquals("B2401", store.readSnapshot()?.user?.id)
        }
    }

    @Test
    fun `正式成绩请求失败时保留界面与本地缓存的成绩`() {
        writeGrades()
        store.session.cookie = "JSESSIONID=ok"
        val cached = store.readSnapshot()?.data?.grades
        assertNotNull(cached)
        val extraRow = Json.parseToJsonElement(
            """{"cjdm":"2","xnxqmc":"2026-2027-1","kcmc":"编译原理","xf":3,"zcj":"良好","isactive":"1"}""",
        ).jsonObject
        withGradeServer("{}", status = "500 Internal Server Error") { baseUrl ->
            val repository = StoreGradesRepository(
                store = store,
                fetchExtraGrades = {
                    DataService.ExtraGrades(rows = listOf(extraRow), user = User("张三", "B2401"))
                },
                apiFactory = { cookie -> LitApi(cookie, baseUrl) },
            )

            runBlocking { repository.refresh() }

            assertNotNull(repository.state.value.error)
            assertEquals(cached, repository.state.value.grades)
            assertEquals(cached, store.readSnapshot()?.data?.grades)
        }
    }

    private fun withGradeServer(
        body: String,
        status: String = "200 OK",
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
                    val buf = StringBuilder()
                    fun readLineAscii(): String? {
                        buf.setLength(0)
                        while (true) {
                            val b = input.read()
                            if (b == -1) return if (buf.isEmpty()) null else buf.toString()
                            if (b == '\n'.code) {
                                if (buf.isNotEmpty() && buf.last() == '\r') buf.setLength(buf.length - 1)
                                return buf.toString()
                            }
                            buf.append(b.toChar())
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
                    val payload = body.toByteArray(Charsets.UTF_8)
                    val header = (
                        "HTTP/1.1 $status\r\n" +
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

    private fun writeGrades() {
        val item = GradeItem("高等数学", 4.0, score = 92.0, gp = 4.2)
        val grades = Grades(
            terms = listOf(GradeTerm("2025-2026-1", "第一学期", listOf(item), GradeStat())),
        )
        store.writeSnapshot(Snapshot(TimetableData(grades = grades)))
    }
}
