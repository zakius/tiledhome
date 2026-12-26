package com.zakius.tiledhome

import android.app.Application

class App : Application() {
    lateinit var store: Store
        private set
    lateinit var icons: Icons
        private set
    lateinit var apps: Apps
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        store = Store(this)
        icons = Icons(this, store)
        apps = Apps(this, store, icons)
    }
}
