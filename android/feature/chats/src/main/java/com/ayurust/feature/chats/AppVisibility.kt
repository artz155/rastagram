package com.ayurust.feature.chats

import android.app.ActivityManager

/** Whether the process currently has a foreground activity. */
internal fun interface AppVisibility {
    fun isForeground(): Boolean

    companion object {
        /** Default check used by the conversation: process importance, no context needed. */
        val fromActivityManager: AppVisibility = object : AppVisibility {
            override fun isForeground(): Boolean {
                val info = ActivityManager.RunningAppProcessInfo()
                ActivityManager.getMyMemoryState(info)
                return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            }
        }
    }
}
