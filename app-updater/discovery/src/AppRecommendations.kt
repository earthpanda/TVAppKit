package com.example.appupdater

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job

/** Dialog entry for hosts without a dedicated navigation tab. */
object AppRecommendations {
    fun show(activity: Activity, scope: CoroutineScope, distribution: Distribution) {
        if (activity.isFinishing || activity.isDestroyed || scope.coroutineContext[Job]?.isActive == false) return
        val previous = activity.currentFocus
        val session = DiscoverySession(activity, distribution)
        val dialog = object : Dialog(activity, android.R.style.Theme_Material_NoActionBar) {
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                super.onWindowFocusChanged(hasFocus)
                if (hasFocus && isShowing) session.refreshInstalled()
            }
        }
        val metrics = activity.resources.displayMetrics
        val scale = minOf(metrics.widthPixels / 1920f, metrics.heightPixels / 1080f)
        val panel = DiscoveryPanel(activity, session, scale, Runnable { dialog.dismiss() })
        val root = FrameLayout(activity).apply {
            setBackgroundColor(0xff111119.toInt())
            addView(panel, FrameLayout.LayoutParams((1524 * scale).toInt(), (1080 * scale).toInt(),
                android.view.Gravity.CENTER))
        }
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        dialog.setOnKeyListener { _, code, event ->
            if (code == KeyEvent.KEYCODE_MENU) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) panel.manage()
                true
            } else false
        }
        val completion = scope.coroutineContext[Job]?.invokeOnCompletion {
            activity.runOnUiThread { if (dialog.isShowing) dialog.dismiss() }
        }
        dialog.setOnDismissListener {
            completion?.dispose()
            session.close()
            previous?.requestFocus()
        }
        dialog.show()
        panel.enter()
    }
}
