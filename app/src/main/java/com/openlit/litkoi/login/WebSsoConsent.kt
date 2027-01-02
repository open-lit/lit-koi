package com.openlit.litkoi.login

import com.openlit.litkoi.core.data.security.SecretStore
import com.openlit.litkoi.data.Store

internal object WebSsoConsent {

    fun apply(
        store: Store,
        pending: SecretStore.Credentials?,
        persist: (SecretStore.Credentials) -> Boolean = { creds ->
            store.session.secrets.remember(SecretStore.Scope.Sso, creds.account, creds.password)
        },
    ) {
        val secrets = store.session.secrets
        if (store.preference.rememberSsoPassword) {
            if (pending != null) persist(pending)
        } else if (secrets.has(SecretStore.Scope.Sso)) {
            secrets.forget(SecretStore.Scope.Sso)
        }
    }
}
