package dev.satotek.cellscope

import android.app.Application
import android.content.ComponentCallbacks2

class CellScopeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Remove credentials left by versions that offered AI integration.
        deleteSharedPreferences("ai_secrets")
    }

    private val dependencies by lazy { AppDependencies(this) }
    @Volatile private var vmCreated = false

    /** Settings outlive any one activity, so screens without the view model can still read them. */
    val settingsStore get() = dependencies.settings

    /** Process-wide VM so the overlay HUD keeps polling after the activity is backgrounded. */
    val vm: MainViewModel by lazy {
        vmCreated = true
        MainViewModel(dependencies)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (vmCreated && level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            vm.flushStorage()
        }
    }
}
