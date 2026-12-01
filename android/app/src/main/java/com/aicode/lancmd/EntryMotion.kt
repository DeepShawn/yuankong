package com.aicode.lancmd

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.Settings

/** Window transitions keep content visible/interactive and leave connection work alone. */
internal object EntryMotion {
    fun enabled(ctx: Context, restored: Boolean) = !restored && runCatching {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f &&
            Settings.Global.getFloat(ctx.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) > 0f
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun enter(activity: Activity, state: Bundle?) {
        if (!enabled(activity, restored = false)) return
        if (Build.VERSION.SDK_INT >= 34) {
            if (state == null) activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN, R.anim.workspace_enter, R.anim.workspace_leave
            )
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE, R.anim.workspace_reveal, R.anim.workspace_close
            )
        } else if (state == null) {
            activity.overridePendingTransition(R.anim.workspace_enter, R.anim.workspace_leave)
        }
    }

    @Suppress("DEPRECATION")
    fun exit(activity: Activity) {
        if (Build.VERSION.SDK_INT < 34 && enabled(activity, restored = false)) {
            activity.overridePendingTransition(R.anim.workspace_reveal, R.anim.workspace_close)
        }
    }
}
