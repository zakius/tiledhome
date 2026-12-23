package com.zakius.tiledhome

import android.content.ComponentName
import android.content.Intent
import android.graphics.RectF
import android.os.Bundle
import android.os.Message
import android.os.RemoteException
import android.os.UserHandle

/**
 * The swipe that leaves an app for the home screen, as Android's own launcher shares it with others.
 *
 * Android's launcher runs that animation even when another one is the default. With the HOME intent it says which app
 * is being left, and waits to hear where that app's icon is, so that the window can shrink into it; without an answer
 * the window shrinks to the middle of the screen. Taken from GestureNavContract.java in AOSP's Launcher3. It is not a
 * documented API: when a phone doesn't send it, nothing happens here.
 */
class HomeGesture private constructor(val app: ComponentName, val user: UserHandle, private val reply: Message) {

    fun answer(icon: RectF) {
        val message = Message.obtain()
        message.copyFrom(reply)
        message.data = Bundle().apply { putParcelable("gesture_nav_contract_icon_position", icon) }
        try {
            reply.replyTo.send(message)
        } catch (_: RemoteException) {
            // The gesture is over; there is nobody left to tell.
        }
    }

    companion object {
        fun from(intent: Intent): HomeGesture? = try {
            read(intent)
        } catch (_: RuntimeException) {
            // Any app can start the home screen, with extras that Android fails to unpack.
            null
        }

        @Suppress("DEPRECATION") // The typed getters are only in Android 13 and later.
        private fun read(intent: Intent): HomeGesture? {
            val extras = intent.getBundleExtra("gesture_nav_contract_v1") ?: return null
            val app = extras.getParcelable<ComponentName>(Intent.EXTRA_COMPONENT_NAME) ?: return null
            val user = extras.getParcelable<UserHandle>(Intent.EXTRA_USER) ?: return null
            val reply = extras.getParcelable<Message>("android.intent.extra.REMOTE_CALLBACK") ?: return null
            if (reply.replyTo == null) return null
            return HomeGesture(app, user, reply)
        }
    }
}
