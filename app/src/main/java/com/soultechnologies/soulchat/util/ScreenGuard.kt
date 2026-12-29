package com.soultechnologies.soulchat.util

import android.app.Activity
import android.view.WindowManager

/**
 * Screenshot blocking for the screen that is open. Android lets an app block capture of its own
 * window: this turns it on while a chat that asks for it is on screen, and off when it is left.
 * It cannot stop a second phone photographing the screen, and the recents thumbnail needs the same flag.
 */
object ScreenGuard {
    fun apply(activity: Activity?, blocked: Boolean) {
        val w = activity?.window ?: return
        if (blocked) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}
