package com.openlit.litkoi

import android.content.Context
import com.openlit.litkoi.data.Store

internal fun testStore(context: Context): Store = Store(
    context = context,
    sessionEncrypt = { "enc:$it" },
    sessionDecrypt = { it.removePrefix("enc:") },
)
