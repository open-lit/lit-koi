package com.openlit.litkoi.login

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.openlit.litkoi.core.data.security.SecretStore
import com.openlit.litkoi.testStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WebSsoConsentTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store by lazy { testStore(context) }
    private val secretPrefs by lazy {
        context.getSharedPreferences("litkb-secret", Context.MODE_PRIVATE)
    }

    @Before
    fun clear() {
        context.getSharedPreferences("litkb", Context.MODE_PRIVATE).edit().clear().commit()
        secretPrefs.edit().clear().commit()
    }

    @Test
    fun `记住密码默认关闭`() {
        assertFalse(store.preference.rememberSsoPassword)
    }

    @Test
    fun `未同意记住密码时网页回传凭证不落盘并清掉旧凭证`() {
        secretPrefs.edit().putString("credentials.sso", "old-ciphertext").commit()
        store.preference.rememberSsoPassword = false

        var persisted: SecretStore.Credentials? = null
        WebSsoConsent.apply(store, SecretStore.Credentials("2024001", "new-password")) { pending ->
            persisted = pending
            true
        }

        assertEquals("未同意时不能调用持久化", null, persisted)
        assertFalse(store.session.secrets.has(SecretStore.Scope.Sso))
        assertFalse(secretPrefs.contains("credentials.sso"))
    }

    @Test
    fun `已同意记住密码时网页回传凭证正常保存`() {
        store.preference.rememberSsoPassword = true
        val pending = SecretStore.Credentials("2024001", "new-password")
        var persisted: SecretStore.Credentials? = null

        WebSsoConsent.apply(store, pending) { creds ->
            persisted = creds
            true
        }

        assertEquals(pending, persisted)
    }

    @Test
    fun `退出登录清除记住密码同意状态`() {
        store.preference.rememberSsoPassword = true
        store.clearAll()
        assertFalse(store.preference.rememberSsoPassword)
    }
}
