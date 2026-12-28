package com.vatsabun.app

import android.app.Application
import android.os.Build
import java.io.File

class VatsabunApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // GeckoView sayfaları ayrı süreçlerde çizer; o süreçlerde uygulama kurulumu yapılmamalı
        // (yalıtılmış süreç uygulama dosyalarına erişemez ve çöker)
        if (!isMainProcess()) return
        Notifier.createChannels(this)
        Sounds.init(this)
        Repo.init(this)
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName() else
            try { File("/proc/self/cmdline").readText().trim { it <= ' ' } } catch (_: Exception) { packageName }
        return name == packageName
    }
}
