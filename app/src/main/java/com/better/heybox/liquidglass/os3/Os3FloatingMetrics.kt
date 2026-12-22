package com.better.heybox.liquidglass.os3

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * OS3 悬浮底栏静态尺寸与布局计算。
 * 视觉参数来自 InstallerX Revived 的 FloatingBottomBar 实现（GPL-3.0-only），
 * 这里按 View 体系改写为纯像素计算，便于复用和单测。
 */
internal object Os3FloatingMetrics {

    const val BAR_HEIGHT_DP = 64f
    const val BAR_PADDING_DP = 4f
    const val INDICATOR_HEIGHT_DP = 56f
    const val MIN_TAB_WIDTH_DP = 76f
    const val NAV_GAP_DP = 12f
    const val LABEL_SIZE_SP = 11f
    const val ICON_SIZE_DP = 24f
    const val ICON_LABEL_GAP_DP = 1f
    const val SHADOW_RADIUS_DP = 10f
    const val SELECTED_ALPHA = 0.15f
    const val PLUS_SIZE_DP = 56f
    const val PLUS_GAP_DP = 8f

    class Layout(
        @JvmField val barWidthPx: Int,
        @JvmField val barLeftPx: Int,
        @JvmField val barHeightPx: Int,
        @JvmField val tabWidthPx: Float,
        @JvmField val plusVisible: Boolean,
        @JvmField val plusLeftPx: Int,
        @JvmField val plusTopPx: Int,
        @JvmField val plusSizePx: Int
    )

    @JvmStatic
    fun computeLayout(
        availableWidthPx: Int,
        tabCount: Int,
        plusVisible: Boolean,
        density: Float
    ): Layout = computeLayout(availableWidthPx, tabCount, plusVisible, density, false)

    @JvmStatic
    fun computeLayout(
        availableWidthPx: Int,
        tabCount: Int,
        plusVisible: Boolean,
        density: Float,
        rtl: Boolean
    ): Layout {
        val den = max(density, 0.01f)
        val padding = (BAR_PADDING_DP * den).roundToInt()
        val barHeight = (BAR_HEIGHT_DP * den).roundToInt()
        val minTab = (MIN_TAB_WIDTH_DP * den).roundToInt()
        val plusSize = (PLUS_SIZE_DP * den).roundToInt()
        val plusGap = (PLUS_GAP_DP * den).roundToInt()
        val desired = if (tabCount > 0) tabCount * minTab + padding * 2 else 0
        val reserved = if (plusVisible && tabCount > 0) plusSize + plusGap else 0
        val capsuleLimit = if (availableWidthPx > 0) {
            max(0, availableWidthPx - reserved)
        } else {
            desired
        }
        val barWidth = if (tabCount > 0) min(desired, capsuleLimit) else 0
        val contentWidth = max(0, barWidth - padding * 2)
        val tabWidth = if (tabCount > 0) contentWidth.toFloat() / tabCount else 0f
        val groupWidth = barWidth + reserved
        val ltrBarLeft = if (availableWidthPx > 0) {
            max(0, (availableWidthPx - groupWidth) / 2)
        } else {
            0
        }
        val showPlus = plusVisible && tabCount > 0
        val ltrPlusLeft = if (showPlus) ltrBarLeft + barWidth + plusGap else 0
        val plusTop = if (showPlus) (barHeight - plusSize) / 2 else 0
        val barLeft: Int
        val plusLeft: Int
        if (rtl && availableWidthPx > 0) {
            barLeft = max(0, availableWidthPx - ltrBarLeft - barWidth)
            plusLeft = if (showPlus) {
                max(0, availableWidthPx - ltrPlusLeft - plusSize)
            } else {
                0
            }
        } else {
            barLeft = ltrBarLeft
            plusLeft = ltrPlusLeft
        }
        return Layout(
            barWidthPx = barWidth,
            barLeftPx = barLeft,
            barHeightPx = barHeight,
            tabWidthPx = tabWidth,
            plusVisible = showPlus,
            plusLeftPx = plusLeft,
            plusTopPx = plusTop,
            plusSizePx = plusSize
        )
    }

    /**
     * 计算悬浮底栏距父容器底部的内边距：系统导航栏高度减掉根布局已经避让的
     * 部分，再加上固定的 12dp 间距，避免沉浸式/非沉浸式重复叠加底部间距。
     */
    @JvmStatic
    fun computeBottomPaddingPx(
        navInsetPx: Int,
        belowRootPx: Int,
        rootPaddingBottomPx: Int,
        density: Float
    ): Int {
        val den = max(density, 0.01f)
        val nav = max(0, navInsetPx)
        val remaining = max(0, nav - max(0, belowRootPx) - max(0, rootPaddingBottomPx))
        return remaining + (NAV_GAP_DP * den).roundToInt()
    }

    @JvmStatic
    fun selectedTint(primary: Int): Int {
        val alpha = (255f * SELECTED_ALPHA).roundToInt()
        return (alpha shl 24) or (primary and 0x00FFFFFF)
    }
}
