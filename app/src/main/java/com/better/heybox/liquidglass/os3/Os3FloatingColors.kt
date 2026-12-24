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
        // 图文配色对齐原版 QWEA0 LiquidGlassTabBar.updateTabStyles：
        // 浅色（overLight）选中 0xE6000000、未选中 0x8C000000；
        // 深色选中 0xFFFFFFFF、未选中 0xB8FFFFFF。
        private const val LIGHT_CONTENT = 0x8C000000.toInt()
        private const val LIGHT_ACTIVE_CONTENT = 0xE6000000.toInt()
        private const val DARK_CONTENT = 0xB8FFFFFF.toInt()
        private const val DARK_ACTIVE_CONTENT = 0xFFFFFFFF.toInt()

        @JvmStatic
        fun resolve(context: Context): Os3FloatingColors {
            val dark = ThemeUtils.isDarkTheme(context)
            val activeContent = if (dark) DARK_ACTIVE_CONTENT else LIGHT_ACTIVE_CONTENT
            return Os3FloatingColors(
                containerColor = ThemeUtils.surfaceVariantColor(context),
                indicatorColor = Os3FloatingMetrics.selectedTint(activeContent),
                contentColor = if (dark) DARK_CONTENT else LIGHT_CONTENT,
                activeContentColor = activeContent,
                shadowColor = shadowColor(dark)
            )
        }

        @JvmStatic
        fun shadowColor(dark: Boolean): Int =
            if (dark) Color.argb(51, 0, 0, 0) else Color.argb(26, 0, 0, 0)
    }
}
