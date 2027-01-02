package com.openlit.litkoi.data

import com.openlit.litkoi.testStore

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.openlit.litkoi.core.data.security.SecretStore
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CasAutoAuthDynamicCodeTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store by lazy { testStore(context) }

    @Before
    fun clear() {
        context.getSharedPreferences("litkb", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("litkb-secret", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `动态验证码状态下自动重登立即结束并写停机标记`() = runBlocking {
        store.preference.rememberSsoPassword = true
        context.getSharedPreferences("litkb-secret", Context.MODE_PRIVATE).edit()
            .putString("credentials.sso", "stored").commit()
        var calls = 0
        val loadCreds = suspend { SecretStore.Credentials("2024001", "pw") }
        val result = CasAutoAuth.tryAutoLoginIfEnabled(
            context = context,
            store = store,
            timeoutMs = 60_000L,
            bypassCooldown = true,
            force = true,
            loginFn = { _, _, _, _ ->
                calls++
                CasAutoAuth.Result.DynamicCodeRequired("需要企业微信动态验证码")
            },
            loadCredentials = loadCreds,
        )

        assertTrue(result is CasAutoAuth.Result.DynamicCodeRequired)
        assertTrue((result as CasAutoAuth.Result.DynamicCodeRequired).message.contains("手动登录"))
        assertEquals(1, calls)
        assertEquals(CasAutoAuth.BLOCKED_DYNAMIC_CODE, store.preference.ssoAutoBlockedReason)
        assertFalse(
            "命中动态验证码后必须停止后续自动重登",
            CasAutoAuth.canAttempt(store, now = System.currentTimeMillis() + 24 * 3_600_000L, bypassCooldown = true),
        )

        val again = CasAutoAuth.tryAutoLoginIfEnabled(
            context = context,
            store = store,
            timeoutMs = 60_000L,
            bypassCooldown = false,
            force = false,
            loginFn = { _, _, _, _ ->
                calls++
                CasAutoAuth.Result.DynamicCodeRequired("不应再次提交")
            },
            loadCredentials = loadCreds,
        )
        assertTrue(again is CasAutoAuth.Result.DynamicCodeRequired)
        assertEquals("停机标记后不应再周期性重试", 1, calls)
    }

    @Test
    fun `等待自动重登时动态验证码属于终止状态`() = runBlocking {
        val state = CasAutoAuth.waitForAutoLoginResult(
            states = flowOf(
                CasLoginState.Loading("正在登录"),
                CasLoginState.DynamicCodeRequired("需要动态验证码"),
            ),
            timeoutMs = 5_000L,
        )
        assertTrue(state is CasLoginState.DynamicCodeRequired)
    }
}
