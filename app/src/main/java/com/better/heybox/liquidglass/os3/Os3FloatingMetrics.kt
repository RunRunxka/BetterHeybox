package com.better.heybox.liquidglass.os3

import kotlin.math.ceil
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
    const val SIDE_MARGIN_DP = 12f
    const val INDICATOR_HEIGHT_DP = 56f
    const val MIN_TAB_WIDTH_DP = 76f
    const val CENTER_SLOT_DP = 64f
    const val NAV_GAP_DP = 12f
    const val LABEL_SIZE_SP = 11f
    const val ICON_SIZE_DP = 24f
    const val ICON_LABEL_GAP_DP = 1f
    const val SHADOW_RADIUS_DP = 10f
    const val SELECTED_ALPHA = 0.15f

    class Layout(
        @JvmField val barWidthPx: Int,
        @JvmField val barLeftPx: Int,
        @JvmField val barHeightPx: Int,
        @JvmField val leftTabWidthPx: Float,
        @JvmField val rightTabWidthPx: Float,
        @JvmField val plusVisible: Boolean,
        @JvmField val plusLeftPx: Int,
        @JvmField val plusTopPx: Int,
        @JvmField val plusWidthPx: Int,
        @JvmField val plusHeightPx: Int
    )

    class Slots(
        @JvmField val tabBounds: Array<IntArray>,
        @JvmField val gapLeftPx: Int,
        @JvmField val gapRightPx: Int,
        @JvmField val leftTabWidthPx: Float,
        @JvmField val rightTabWidthPx: Float,
        @JvmField val gapWidthPx: Float,
        @JvmField val gapIndex: Int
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
        val baseTab = (MIN_TAB_WIDTH_DP * den).roundToInt()
        val baseSlot = max(baseTab, (CENTER_SLOT_DP * den).roundToInt())
        val showPlus = plusVisible && tabCount > 0
        // 可用宽度内左右至少各留 12dp；向上取整避免小数密度下不足 12dp。
        val sideMargin = ceil(SIDE_MARGIN_DP * den).toInt()
        val desiredWidth = if (tabCount > 0) {
            tabCount * baseTab + padding * 2 + (if (showPlus) baseSlot else 0)
        } else {
            0
        }
        val maxBarWidth = if (availableWidthPx > 0) {
            max(0, availableWidthPx - sideMargin * 2)
        } else {
            desiredWidth
        }
        val barWidth = if (tabCount > 0) {
            if (availableWidthPx > 0) min(desiredWidth, maxBarWidth) else desiredWidth
        } else {
            0
        }
        val barLeft = if (availableWidthPx > 0) {
            max(0, (availableWidthPx - barWidth) / 2)
        } else {
            0
        }
        val slots = computeSlots(barWidth, tabCount, showPlus, den, rtl)
        val plusVisibleResult = showPlus && slots.gapIndex >= 0
        val plusLeft = if (plusVisibleResult) barLeft + slots.gapLeftPx else 0
        val plusWidth = if (plusVisibleResult) {
            slots.gapRightPx - slots.gapLeftPx
        } else {
            0
        }
        return Layout(
            barWidthPx = barWidth,
            barLeftPx = barLeft,
            barHeightPx = barHeight,
            leftTabWidthPx = slots.leftTabWidthPx,
            rightTabWidthPx = slots.rightTabWidthPx,
            plusVisible = plusVisibleResult,
            plusLeftPx = plusLeft,
            plusTopPx = 0,
            plusWidthPx = plusWidth,
            plusHeightPx = if (plusVisibleResult) barHeight else 0
        )
    }

    /**
     * 计算胶囊内部槽位：发布键可见时中槽固定在胶囊几何中心，左右两侧
     * 各占等宽的一半，并在各自侧内按项数均分（每侧内等宽）；窄屏按
     * 原 QWEA0 的权重规则等比例收缩，RTL 镜像标签槽与中槽。
     */
    @JvmStatic
    fun computeSlots(
        barWidthPx: Int,
        tabCount: Int,
        plusVisible: Boolean,
        density: Float,
        rtl: Boolean
    ): Slots {
        val den = max(density, 0.01f)
        val padding = (BAR_PADDING_DP * den).roundToInt()
        val showPlus = plusVisible && tabCount > 0
        val gapIndex = if (showPlus) (tabCount + 1) / 2 else -1
        if (tabCount <= 0) {
            return Slots(emptyArray(), 0, 0, 0f, 0f, 0f, gapIndex)
        }
        val contentWidth = max(0, barWidthPx - padding * 2)
        if (!showPlus) {
            val tabWidth = contentWidth.toFloat() / tabCount
            val tabBounds = Array(tabCount) { index ->
                val left = padding + (tabWidth * index).roundToInt()
                val right = padding + (tabWidth * (index + 1)).roundToInt()
                if (rtl) intArrayOf(barWidthPx - right, barWidthPx - left)
                else intArrayOf(left, right)
            }
            return Slots(tabBounds, 0, 0, tabWidth, tabWidth, 0f, -1)
        }
        val baseTab = (MIN_TAB_WIDTH_DP * den).roundToInt()
        val baseSlot = max(baseTab, (CENTER_SLOT_DP * den).roundToInt())
        val totalBase = tabCount * baseTab + baseSlot
        val scale = if (totalBase > 0) {
            contentWidth.toFloat() / totalBase.toFloat()
        } else {
            0f
        }
        val gapWidth = (baseSlot.toFloat() * scale).roundToInt()
                .coerceIn(0, contentWidth)
        val sideWidth = (contentWidth - gapWidth) / 2
        val leftCount = gapIndex
        val rightCount = tabCount - leftCount
        val gapLeftLtr = padding + sideWidth
        val gapRightLtr = barWidthPx - padding - sideWidth
        val leftTabWidth = if (leftCount > 0) {
            sideWidth.toFloat() / leftCount
        } else {
            0f
        }
        val rightTabWidth = if (rightCount > 0) {
            sideWidth.toFloat() / rightCount
        } else {
            0f
        }
        val tabBounds = Array(tabCount) { index ->
            val left: Int
            val right: Int
            if (index < leftCount) {
                left = padding + (sideWidth.toFloat() * index / leftCount).roundToInt()
                right = padding + (sideWidth.toFloat() * (index + 1) / leftCount).roundToInt()
            } else {
                val j = index - leftCount
                left = gapRightLtr + (sideWidth.toFloat() * j / rightCount).roundToInt()
                right = gapRightLtr + (sideWidth.toFloat() * (j + 1) / rightCount).roundToInt()
            }
            if (rtl) intArrayOf(barWidthPx - right, barWidthPx - left)
            else intArrayOf(left, right)
        }
        var gapLeft = gapLeftLtr
        var gapRight = gapRightLtr
        if (rtl) {
            gapLeft = barWidthPx - gapRightLtr
            gapRight = barWidthPx - gapLeftLtr
        }
        return Slots(
            tabBounds = tabBounds,
            gapLeftPx = gapLeft,
            gapRightPx = gapRight,
            leftTabWidthPx = leftTabWidth,
            rightTabWidthPx = rightTabWidth,
            gapWidthPx = (gapRight - gapLeft).toFloat(),
            gapIndex = gapIndex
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
