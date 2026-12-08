package org.nama2.android

import android.app.Application

/** Prepara i testi prima che qualsiasi schermata o controller li usi. */
class NamApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        T.init(this)
    }
}
