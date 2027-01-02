package com.openlit.litkoi.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.openlit.litkoi.core.data.auth.CampusEndpoints
import com.openlit.litkoi.core.data.jw.AuthLog
import com.openlit.litkoi.core.data.net.LitApi
import java.net.URI
import java.net.URL
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

//通过拦截 CAS 回跳 URL 提取一次性 ticket，避免 WebView 加载移动端 SPA 时先消费掉 ticket。
internal object EduAppWebSession {

    private const val LOG_TAG = "EduAppWeb"
    private const val TIMEOUT_MS = 15_000L
    private const val CAS_REDIRECT_GRACE_MS = 3_000L

    internal fun extractTicket(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.host.equals(LitApi.HOST, ignoreCase = true)) return null
        if (uri.userInfo != null || (uri.port != -1 && uri.port != 443)) return null
        val path = uri.path.orEmpty()
        if (!path.startsWith("/app")) return null
        return CampusEndpoints.ticketOf(url)
            ?.substringBefore('#')
            ?.takeIf { it.isNotBlank() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun obtainTicket(context: Context): String? = CasSso.withWebLock {
        if (!CasSso.hasTgc(CasSso.readIdsCookie())) {
            AuthLog.record(LOG_TAG, "obtain skip: no TGC")
            return@withWebLock null
        }
        suspendCancellableCoroutine { cont ->
            val main = Handler(Looper.getMainLooper())
            var view: WebView? = null
            var settled = false
            lateinit var timeout: Runnable
            var pendingCasFail: Runnable? = null

            fun settle(ticket: String?, reason: String) {
                if (settled) return
                settled = true
                AuthLog.record(LOG_TAG, "settled reason=$reason hasTicket=${!ticket.isNullOrBlank()}")
                main.removeCallbacks(timeout)
                pendingCasFail?.let { main.removeCallbacks(it) }
                pendingCasFail = null
                main.post {
                    view?.stopLoading()
                    view?.destroy()
                    view = null
                }
                if (cont.isActive) cont.resume(ticket)
            }

            fun cancelCasFail() {
                pendingCasFail?.let { main.removeCallbacks(it) }
                pendingCasFail = null
            }

            val entryUrl = CampusEndpoints.casLoginFor(LitApi.APP_CAS_SERVICE)
            AuthLog.record(LOG_TAG, "obtain start")
            timeout = Runnable { settle(null, "timeout") }
            main.postDelayed(timeout, TIMEOUT_MS)
            main.post {
                if (!cont.isActive) return@post
                val web = WebView(context.applicationContext)
                view = web
                web.settings.javaScriptEnabled = true
                web.settings.domStorageEnabled = true
                web.settings.allowFileAccess = false
                web.settings.allowContentAccess = false
                runCatching {
                    CookieManager.getInstance().apply {
                        setAcceptCookie(true)
                        setAcceptThirdPartyCookies(web, true)
                    }
                }
                web.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        v: WebView,
                        request: WebResourceRequest,
                    ): Boolean {
                        val url = request.url?.toString()
                        val ticket = extractTicket(url)
                        if (ticket != null) {
                            cancelCasFail()
                            settle(ticket, "ticket-ok")
                            return true
                        }
                        return false
                    }

                    override fun onPageStarted(v: WebView, url: String?, favicon: Bitmap?) {
                        val ticket = extractTicket(url)
                        if (ticket != null) {
                            cancelCasFail()
                            v.stopLoading()
                            settle(ticket, "ticket-started")
                        }
                    }

                    override fun onReceivedError(
                        v: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError,
                    ) {
                        if (request.isForMainFrame) {
                            AuthLog.record(
                                LOG_TAG,
                                "error code=${error.errorCode} desc=${error.description} url=${AuthLog.sanitizeUrl(request.url.toString())}",
                            )
                        }
                    }

                    override fun onReceivedHttpError(
                        v: WebView,
                        request: WebResourceRequest,
                        errorResponse: WebResourceResponse,
                    ) {
                        if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                            AuthLog.record(
                                LOG_TAG,
                                "httpError code=${errorResponse.statusCode} url=${AuthLog.sanitizeUrl(request.url.toString())}",
                            )
                        }
                    }

                    override fun onPageFinished(v: WebView, url: String?) {
                        val ticket = extractTicket(url)
                        if (ticket != null) {
                            cancelCasFail()
                            settle(ticket, "ticket-finished")
                            return
                        }
                        val host = runCatching { URL(url ?: "").host }.getOrNull()
                        if (host.equals(CampusEndpoints.CAS_HOST, ignoreCase = true)) {
                            AuthLog.record(LOG_TAG, "pageFinished at CAS url=${AuthLog.sanitizeUrl(url)}")
                            if (pendingCasFail == null) {
                                val failTask = Runnable {
                                    pendingCasFail = null
                                    settle(null, "cas-login-page")
                                }
                                pendingCasFail = failTask
                                main.postDelayed(failTask, CAS_REDIRECT_GRACE_MS)
                            }
                        } else {
                            cancelCasFail()
                        }
                    }
                }
                web.loadUrl(entryUrl)
            }
            cont.invokeOnCancellation { main.post { settle(null, "cancelled") } }
        }
    }
}
