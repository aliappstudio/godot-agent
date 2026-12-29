package com.example.godotaiagent

import android.app.Application
import com.example.godotaiagent.core.AppContainer

class GodotAiAgentApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
