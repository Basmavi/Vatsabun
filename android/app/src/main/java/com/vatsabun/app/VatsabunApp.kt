package com.vatsabun.app

import android.app.Application

class VatsabunApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        Repo.init(this)
    }
}
