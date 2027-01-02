package com.openlit.litkoi.data

import com.openlit.litkoi.core.data.auth.mergeCookiesLast
import com.openlit.litkoi.core.data.jw.AuthLog
import com.openlit.litkoi.core.data.jw.DataService
import com.openlit.litkoi.core.data.net.ApiException
import com.openlit.litkoi.core.data.net.LitApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

//免修替换课程走 /dev-api/appapi/*，与 /new/* 会话独立；所有并发刷新共享 mintMutex 避免重复换票。
internal class EduAppGradeSource(
    private val store: Store,
    private val obtainTicket: suspend () -> String? = { EduAppWebSession.obtainTicket(store.appContext) },
    private val tryCasAutoLogin: suspend () -> CasAutoAuth.Result = {
        CasAutoAuth.tryAutoLoginIfEnabled(store.appContext, store)
    },
    private val apiFactory: (String) -> LitApi = { cookie -> LitApi(cookie) },
) {

    suspend fun fetch(eduCookie: String): DataService.ExtraGrades {
        if (eduCookie.isBlank()) return DataService.ExtraGrades()
        try {
            val cachedToken = store.session.eduAppToken
            if (cachedToken.isNotBlank()) {
                val cached = tryFetchWithToken(eduCookie, cachedToken, store.session.eduAppCookie)
                if (cached != null) return cached
            }
            return mintMutex.withLock {
                if (store.session.cookie != eduCookie) return@withLock DataService.ExtraGrades()
                val latestToken = store.session.eduAppToken
                if (latestToken.isNotBlank()) {
                    val reused = tryFetchWithToken(eduCookie, latestToken, store.session.eduAppCookie)
                    if (reused != null) return@withLock reused
                }
                var ticket = obtainTicket()
                if (ticket.isNullOrBlank() && CasAutoAuth.canAttempt(store)) {
                    val auto = tryCasAutoLogin()
                    if (auto is CasAutoAuth.Result.Success && store.session.cookie == eduCookie) {
                        ticket = obtainTicket()
                    }
                }
                if (ticket.isNullOrBlank()) {
                    AuthLog.record(LOG_TAG, "skip: no ticket")
                    return@withLock DataService.ExtraGrades()
                }
                if (store.session.cookie != eduCookie) return@withLock DataService.ExtraGrades()
                val auth = apiFactory(eduCookie).exchangeAppTicket(ticket)
                if (store.session.cookie != eduCookie) return@withLock DataService.ExtraGrades()
                store.session.eduAppToken = auth.token
                store.session.eduAppCookie = auth.cookie
                val authedApi = apiFactory(mergeCookiesLast(eduCookie, auth.cookie))
                val rows = try {
                    authedApi.exemptionGrades(auth.token)
                } catch (e: ApiException) {
                    if (e.auth && store.session.cookie == eduCookie) {
                        store.session.clearEduAppSession()
                    }
                    throw e
                }
                AuthLog.record(LOG_TAG, "fetch ok count=${rows.size} via=fresh")
                DataService.ExtraGrades(
                    rows = rows,
                    user = auth.user,
                    resolveUser = { authedApi.appTokenUser(auth.token) },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthLog.record(LOG_TAG, "fetch failed msg=${e.message}")
            return DataService.ExtraGrades()
        }
    }

    private suspend fun tryFetchWithToken(
        eduCookie: String,
        token: String,
        appCookie: String,
    ): DataService.ExtraGrades? {
        val api = apiFactory(mergeCookiesLast(eduCookie, appCookie))
        return try {
            val rows = api.exemptionGrades(token)
            AuthLog.record(LOG_TAG, "fetch ok count=${rows.size} via=cache")
            DataService.ExtraGrades(
                rows = rows,
                resolveUser = { api.appTokenUser(token) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.auth) {
                AuthLog.record(LOG_TAG, "cached token expired")
                if (store.session.cookie == eduCookie) store.session.clearEduAppSession()
                null
            } else {
                throw e
            }
        }
    }

    companion object {
        private const val LOG_TAG = "EduAppGrades"
        private val mintMutex = Mutex()
    }
}
