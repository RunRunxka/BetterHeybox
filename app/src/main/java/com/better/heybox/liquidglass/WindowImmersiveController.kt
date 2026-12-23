package com.better.heybox.liquidglass

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import java.util.Collections
import java.util.WeakHashMap

@Suppress("DEPRECATION")
internal object WindowImmersiveController {

    private val STATES: MutableMap<Activity, State> =
        Collections.synchronizedMap(WeakHashMap<Activity, State>())
    private val ACTIVITIES: MutableMap<Activity, Boolean> =
        Collections.synchronizedMap(WeakHashMap<Activity, Boolean>())

    @JvmStatic
    fun refresh() {
        val activities: ArrayList<Activity> =
            synchronized(ACTIVITIES) { ArrayList(ACTIVITIES.keys) }
        for (activity in activities) {
            if (!activity.isFinishing() && !activity.isDestroyed()) {
                apply(activity)
            }
        }
    }

    @JvmStatic
    fun apply(activity: Activity) {
        ACTIVITIES[activity] = true
        try {
            val window = activity.getWindow()
            if (window == null) {
                return
            }
            if (!GlassConfig.immersiveGestureNavigation) {
                restore(activity, window)
                return
            }
            val existing = STATES[activity]
            val state = existing ?: State(window).also { STATES[activity] = it }
            val decor = window.getDecorView()
            decor.setSystemUiVisibility(
                state.systemUiVisibility or
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
            clearDrawerStatusBarScrim(decor)
            window.setNavigationBarColor(Color.TRANSPARENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.setNavigationBarDividerColor(Color.TRANSPARENT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setNavigationBarContrastEnforced(false)
            }
            window.setFlags(
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS,
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
            )
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
        } catch (t: Throwable) {
            LiquidGlassLog.logErr(
                WindowImmersiveController::class.java.simpleName, t
            )
        }
    }

    @JvmStatic
    fun restore(activity: Activity) {
        val window = activity.getWindow() ?: return
        ACTIVITIES.remove(activity)
        restore(activity, window)
    }

    @JvmStatic
    fun forget(activity: Activity) {
        ACTIVITIES.remove(activity)
        STATES.remove(activity)
    }

    private fun restore(activity: Activity, window: Window) {
        val state = STATES.remove(activity) ?: return
        try {
            val decor = window.getDecorView()
            decor.setSystemUiVisibility(state.systemUiVisibility)
            if (state.drawsSystemBarBackgrounds) {
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            }
            if (state.translucentNavigation) {
                window.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
            }
            window.setNavigationBarColor(state.navigationBarColor)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.setNavigationBarDividerColor(state.navigationBarDividerColor)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setNavigationBarContrastEnforced(state.navigationBarContrastEnforced)
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr(
                WindowImmersiveController::class.java.simpleName, t
            )
        }
    }

    private fun clearDrawerStatusBarScrim(decor: View?) {
        if (decor == null) {
            return
        }
        try {
            val drawer: View? = decor.findViewById(
                decor.resources.getIdentifier(
                    "drawer_layout", "id", decor.context.packageName
                )
            )
            if (drawer == null) {
                return
            }
            val m = drawer.javaClass
                .getMethod("setStatusBarBackgroundColor", Int::class.javaPrimitiveType)
            m.invoke(drawer, Color.TRANSPARENT)
        } catch (ignored: Throwable) {
        }
    }

    private class State(window: Window) {
        val systemUiVisibility: Int =
            window.getDecorView().getSystemUiVisibility()
        val navigationBarColor: Int = window.getNavigationBarColor()
        val navigationBarDividerColor: Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.getNavigationBarDividerColor()
            } else {
                Color.TRANSPARENT
            }
        val navigationBarContrastEnforced: Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && window.isNavigationBarContrastEnforced()
        private val flags = window.getAttributes().flags
        val drawsSystemBarBackgrounds: Boolean =
            (flags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) != 0
        val translucentNavigation: Boolean =
            (flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION) != 0
    }
}
