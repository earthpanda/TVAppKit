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
    // For self-updates Distribution.manual checks the installed signer directly.
    private val service = origin.takeIf { it.isNotBlank() }?.let { Distribution(it, emptySet()) }

    init {
        AppUpdater.cleanupInstalled(activity)
    }

    fun onStart() {
        AppUpdater.checkAndPrompt(activity, scope, repository, interactive = false)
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
