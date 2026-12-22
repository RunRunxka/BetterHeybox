package com.better.heybox.liquidglass.os3

import android.content.Context
import android.graphics.Color
import com.better.heybox.ThemeUtils

/** OS3 悬浮底栏浅色/深色主题配色。 */
internal data class Os3FloatingColors(
    val containerColor: Int,
    val indicatorColor: Int,
    val contentColor: Int,
    val activeContentColor: Int,
    val shadowColor: Int
) {
    companion object {
        @JvmStatic
        fun resolve(context: Context): Os3FloatingColors {
            val accent = ThemeUtils.resolveAccent(context)
            val dark = ThemeUtils.isDarkTheme(context)
            return Os3FloatingColors(
                containerColor = ThemeUtils.surfaceVariantColor(context),
                indicatorColor = Os3FloatingMetrics.selectedTint(accent),
                contentColor = ThemeUtils.textPrimaryColor(context),
                activeContentColor = accent,
                shadowColor = shadowColor(dark)
            )
        }

        @JvmStatic
        fun shadowColor(dark: Boolean): Int =
            if (dark) Color.argb(51, 0, 0, 0) else Color.argb(26, 0, 0, 0)
    }
}
