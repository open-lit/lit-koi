package com.openlit.litkoi.core.data.net

import com.openlit.litkoi.core.data.auth.mergeCookiesLast
import com.openlit.litkoi.core.data.jw.AuthLog
import com.openlit.litkoi.core.model.User
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.RequestBody

class LitApi(
    private val cookie: String,
    private val baseUrl: String = BASE,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun headers(): Map<String, String> = buildMap {
        put("User-Agent", UA)
        put("Cookie", cookie)
        put("Referer", "$baseUrl/new/welcome.page")
        put("X-Requested-With", "XMLHttpRequest")
        put("Accept", "application/json, text/javascript, */*; q=0.01")
    }

    private suspend fun post(path: String, form: Map<String, String>): String =
        exec(path, "POST", LitHttp.form(form))

    private suspend fun get(path: String, query: String): String =
        exec(if (query.isEmpty()) path else "$path?$query", "GET", null)

    private suspend fun exec(path: String, method: String, body: RequestBody?): String {
        val request = LitHttp.request(url = baseUrl + path, method = method, body = body, headers = headers())
        val response = try {
            LitHttp.execute(request)
        } catch (e: ApiException) {
            AuthLog.record("LitApi", "$method $path failed=${e.message}")
            throw e
        }
        return response.use { resp ->
            val code = resp.code
            if (code in 300..399) {
                AuthLog.record(
                    "LitApi",
                    "$method $path code=$code loc=${AuthLog.sanitizeUrl(resp.header("Location"))}",
                )
                throw ApiException(true, "登录态已失效，请重新登录")
            }
            val text = resp.body.string()
            val head = text.trimStart()
            if (head.isEmpty()) {
                AuthLog.record("LitApi", "$method $path empty body code=$code")
                throw ApiException(false, "接口返回空内容")
            }
            //返回 HTML 不等于「掉登录」：教务维护页、500 错误页、网关拦截页都是一段
            //只有页面里出现统一身份认证的痕迹时才算掉登录态，否则一次 502
            if (head.first() == '<') {
                val auth = text.contains("ids.lit.edu.cn") || text.contains("统一身份认证") ||
                    text.contains("L_account") || text.contains("/new/login") || text.contains("/new/ssoLogin")
                AuthLog.record("LitApi", "$method $path html auth=$auth code=$code len=${text.length}")
                throw ApiException(auth, if (auth) "登录态已失效，请重新登录" else "接口返回了网页而不是数据")
            }
            if (code >= 400) {
                AuthLog.record("LitApi", "$method $path httpError code=$code")
                throw ApiException(false, "接口返回 HTTP $code")
            }
            text
        }
    }

    private fun parse(text: String): JsonElement {
        val parsed = try {
            json.parseToJsonElement(text)
        } catch (e: Exception) {
            throw ApiException(false, "接口返回的不是 JSON")
        }
        if (parsed is JsonObject) {
            val code = parsed["code"]?.jsonPrimitive?.longOrNull
            if (code != null && code < 0) {
                val message = parsed["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val auth = code == -401L || code == -302L || code == -1L || message.contains("登录")
                AuthLog.record("LitApi", "json error code=$code auth=$auth msg=${AuthLog.sanitizeMessage(message).take(40)}")
                throw ApiException(auth, if (auth && message.isEmpty()) "登录态已失效，请重新登录" else "接口返回错误 $code：$message")
            }
        }
        return parsed
    }

    suspend fun calendar(start: LocalDate, end: LocalDate): List<JsonObject> {
        val form = linkedMapOf(
            "d1" to start.atStartOfDay().format(FMT),
            "d2" to end.atTime(23, 59, 59).format(FMT),
        )
        val parsed = parse(post("/new/desktop/getCalendar", form))
        val rows: JsonArray? = when (parsed) {
            is JsonArray -> parsed
            is JsonObject -> parsed["data"] as? JsonArray
            else -> null
        }
        return rows?.mapNotNull { it as? JsonObject } ?: emptyList()
    }

    suspend fun monthWeekMap(day: LocalDate): Map<String, JsonObject> {
        val month = "%04d-%02d".format(day.year, day.monthValue)
        val parsed = parse(get("/new/curMonthXnxq", "month=$month"))
        val rows = when (parsed) {
            is JsonArray -> parsed
            is JsonObject -> parsed["data"] as? JsonArray
            else -> null
        } ?: return emptyMap()
        val out = LinkedHashMap<String, JsonObject>()
        for (row in rows) {
            val obj = row as? JsonObject ?: continue
            val rq = obj["rq"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (rq.isNotEmpty()) out[rq] = obj
        }
        return out
    }

    suspend fun terms(months: Int = 36): List<String> {
        val out = LinkedHashSet<String>()
        var month = LocalDate.now().withDayOfMonth(1)
        repeat(months) {
            val parsed = try {
                parse(get("/new/curMonthXnxq", "month=%04d-%02d".format(month.year, month.monthValue)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.auth) throw e
                null
            } catch (_: Exception) {
                null
            }
            val rows: JsonArray? = when (parsed) {
                is JsonArray -> parsed
                is JsonObject -> parsed["data"] as? JsonArray
                else -> null
            }
            rows?.forEach { row ->
                val code = str(row as? JsonObject ?: return@forEach, "xnxqdm")
                if (code.isNotBlank()) out.add(code)
            }
            month = month.minusMonths(1)
        }
        return out.sortedDescending()
    }

    suspend fun examEvents(start: LocalDate, end: LocalDate): List<JsonObject> {
        val form = linkedMapOf(
            "d1" to start.atStartOfDay().format(FMT),
            "d2" to end.atTime(23, 59, 59).format(FMT),
        )
        val parsed = parse(post("/new/desktop/getCalendar", form))
        val rows: JsonArray? = when (parsed) {
            is JsonArray -> parsed
            is JsonObject -> parsed["data"] as? JsonArray
            else -> null
        }
        return (rows?.mapNotNull { it as? JsonObject } ?: emptyList())
            .filter { str(it, "lx") == "ks" }
    }

    suspend fun grades(): List<JsonObject> {
        val form = linkedMapOf(
            "xnxqdm" to "",
            "source" to "kccjlist",
            "primarySort" to "+cjdm+desc+",
            "page" to "1",
            "rows" to "2000",
            "sort" to "xnxqdm,kcmc",
            "order" to "asc",
        )
        val parsed = parse(post("/new/student/xskccj/kccjDatas", form))
        val rows = (parsed as? JsonObject)?.get("rows")
        return if (rows is JsonArray) rows.mapNotNull { it as? JsonObject } else emptyList()
    }

    data class AppGradeAuth(
        val token: String,
        val cookie: String = "",
        val user: User = User(),
    )

    private fun appHeaders(token: String = ""): Map<String, String> = buildMap {
        put("User-Agent", UA)
        if (cookie.isNotBlank()) put("Cookie", cookie)
        put("Accept", "application/json, text/plain, */*")
        put("Origin", baseUrl)
        put("Referer", "$baseUrl/app/")
        if (token.isNotBlank()) put("token", token)
    }

    private suspend fun execApp(
        path: String,
        method: String,
        body: RequestBody?,
        token: String = "",
    ): Pair<String, String> {
        val request = LitHttp.request(
            url = baseUrl + path,
            method = method,
            body = body,
            headers = appHeaders(token),
        )
        val response = try {
            LitHttp.execute(request)
        } catch (e: ApiException) {
            AuthLog.record("LitApi", "app $method $path failed=${e.message}")
            throw e
        }
        return response.use { resp ->
            val code = resp.code
            if (code in 300..399 || code == 401) {
                AuthLog.record(
                    "LitApi",
                    "app $method $path code=$code loc=${AuthLog.sanitizeUrl(resp.header("Location"))}",
                )
                throw ApiException(true, "教务移动端登录态已失效")
            }
            val text = resp.body.string()
            val head = text.trimStart()
            if (head.isEmpty()) {
                AuthLog.record("LitApi", "app $method $path empty body code=$code")
                throw ApiException(false, "接口返回空内容")
            }
            if (head.first() == '<') {
                val auth = text.contains("ids.lit.edu.cn") || text.contains("统一身份认证") ||
                    text.contains("L_account") || text.contains("/new/login") ||
                    text.contains("/new/ssoLogin") || text.contains("/login")
                AuthLog.record("LitApi", "app $method $path html auth=$auth code=$code len=${text.length}")
                throw ApiException(auth, if (auth) "教务移动端登录态已失效" else "接口返回了网页而不是数据")
            }
            if (code >= 400) {
                AuthLog.record("LitApi", "app $method $path httpError code=$code")
                throw ApiException(false, "接口返回 HTTP $code")
            }
            val setCookie = resp.headers("Set-Cookie")
                .map { it.substringBefore(';').trim() }
                .filter { it.isNotBlank() }
                .joinToString("; ")
            text to setCookie
        }
    }

    private fun parseApp(text: String): JsonObject {
        val parsed = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: throw ApiException(false, "接口返回的不是 JSON")
        val code = parsed["code"]?.jsonPrimitive?.longOrNull
        val message = str(parsed, "msg").ifBlank { str(parsed, "message") }
        if (code == 401L || code == 501L || code == -401L || code == -302L || code == -1L) {
            AuthLog.record("LitApi", "app json auth error code=$code msg=${AuthLog.sanitizeMessage(message).take(40)}")
            throw ApiException(true, message.ifBlank { "教务移动端登录态已失效" })
        }
        if (code != null && code != 200L) {
            AuthLog.record("LitApi", "app json error code=$code msg=${AuthLog.sanitizeMessage(message).take(40)}")
            throw ApiException(false, "接口返回错误 $code：$message")
        }
        return parsed
    }

    private fun appUserOf(userObj: JsonObject?): User {
        if (userObj == null) return User()
        return User(
            name = str(userObj, "userxm"),
            id = str(userObj, "userbh").ifBlank { str(userObj, "userAccount") },
        )
    }

    suspend fun exchangeAppTicket(
        ticket: String,
        service: String = APP_CAS_SERVICE,
        serverUrlPrefix: String = APP_CAS_VALIDATE,
    ): AppGradeAuth {
        val payload = JsonObject(
            mapOf(
                "ticket" to JsonPrimitive(ticket),
                "service" to JsonPrimitive(service),
                "serverUrlPrefix" to JsonPrimitive(serverUrlPrefix),
            ),
        ).toString()
        val (text, setCookie) = execApp(APP_SSOLOGIN_PATH, "POST", LitHttp.json(payload))
        val obj = parseApp(text)
        val userObj = obj["user"] as? JsonObject
        val token = userObj?.let { str(it, "token") }.orEmpty()
        val iszr = str(obj, "iszr")
        //后端可能返回布尔 true，JS 里 1 == true 为真，不能只比字符串 "1"。
        val allowed = iszr.isBlank() || iszr == "1" || iszr.equals("true", ignoreCase = true)
        if (!allowed) {
            AuthLog.record(
                "LitApi",
                "app ssologin rejected iszr=$iszr hasUser=${userObj != null} hasToken=${token.isNotBlank()} keys=${obj.keys.sorted().joinToString(",")}",
            )
            throw ApiException(false, str(obj, "msg").ifBlank { "教务移动端认证失败" })
        }
        if (token.isBlank()) {
            AuthLog.record("LitApi", "app ssologin empty token iszr=$iszr hasUser=${userObj != null}")
            throw ApiException(true, "教务移动端未返回令牌")
        }
        val mergedCookie = mergeCookiesLast(cookie, setCookie)
        return AppGradeAuth(token = token, cookie = mergedCookie, user = appUserOf(userObj))
    }

    suspend fun appTokenUser(token: String): User {
        val (text, _) = execApp(APP_ISTOKEN_PATH, "GET", null, token = token)
        val obj = parseApp(text)
        return appUserOf(obj["user"] as? JsonObject)
    }

    suspend fun exemptionGrades(token: String, termCode: String = ""): List<JsonObject> {
        val payload = JsonObject(mapOf("xnxqdm" to JsonPrimitive(termCode))).toString()
        val (text, _) = execApp(APP_EXEMPTION_GRADES_PATH, "POST", LitHttp.json(payload), token = token)
        val obj = parseApp(text)
        val rows = obj["xsmxsqyxcjxn"] as? JsonArray
            ?: obj["rows"] as? JsonArray
            ?: obj["data"] as? JsonArray
        return rows?.mapNotNull { it as? JsonObject }.orEmpty()
    }

    suspend fun alive(): Boolean = try {
        calendar(LocalDate.now(), LocalDate.now().plusDays(1))
        true
    } catch (e: ApiException) {
        !e.auth
    }

    companion object {
        const val HOST = "lljw.lit.edu.cn"
        const val BASE = "https://$HOST"
        const val SSO_LOGIN = "$BASE/new/ssoLogin"
        const val APP_BASE = "$BASE/app/"
        const val APP_CAS_SERVICE = APP_BASE
        const val APP_CAS_VALIDATE = "http://ids.lit.edu.cn/authserver/serviceValidate"
        const val APP_SSOLOGIN_PATH = "/dev-api/appapi/ssologin"
        const val APP_ISTOKEN_PATH = "/dev-api/appapi/getIstoken"
        const val APP_EXEMPTION_GRADES_PATH = "/dev-api/appapi/Studentxsmxsq/queryxsmxyxcjxn"

        const val UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0.0.0 Safari/537.36"

        private val FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        fun str(obj: JsonObject, key: String): String =
            (obj[key] as? JsonPrimitive)?.contentOrNull.nonNullText()

        fun num(obj: JsonObject, key: String): Double? =
            str(obj, key).toDoubleOrNull()?.takeIf { it.isFinite() }

        fun int(obj: JsonObject, key: String): Int =
            str(obj, key).toIntOrNull() ?: 0
    }
}
