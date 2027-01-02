package com.openlit.litkoi.login

import com.openlit.litkoi.core.data.security.SecretStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CasFillTest {

    @Test
    fun `填表脚本限制主框架域名并携带令牌调用桥`() {
        val script = casFillScript(
            SecretStore.Credentials("2024001", "pw"),
            "LitkoiCardBridge.saveSso",
            "tok-123",
        )
        assertTrue(script.contains("if(window.top!==window.self) return;"))
        assertTrue(script.contains("location.protocol!=='https:'"))
        assertTrue(script.contains("location.hostname!=='ids.lit.edu.cn'"))
        assertTrue(script.contains("LitkoiCardBridge.saveSso((\"tok-123\"), uv, pv)"))
        assertFalse(script.contains("saveSso(u.value, p.value)"))
    }
}
