package com.example.appupdater

import android.app.Activity
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel

/** Main-thread Activity adapter for Java and Kotlin hosts. */
class TvUpdates(
    private val activity: Activity,
    private val repository: String,
    origin: String
) {
    private val scope = MainScope()
    // Self-updates check the installed signer directly.
    private val service = origin.takeIf { it.isNotBlank() }?.let { Distribution(it, emptySet()) }

    init {
        AppUpdater.cleanupInstalled(activity)
    }

    fun onStart() {
        if (service == null) return
        AppUpdater.checkAndPrompt(activity, scope, repository, interactive = false, distribution = service)
    }

    fun onStop() {
        AppUpdater.cancelAutomaticCheck(activity)
    }

    fun checkNow() {
        AppUpdater.checkAndPrompt(activity, scope, repository, interactive = true, distribution = service)
    }

    fun close() {
        scope.cancel()
        AppUpdater.dismiss(activity)
    }
}
