package com.better.heybox.liquidglass.os3

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * OS3 胶囊内真实页面取样与基础模糊的纯坐标/尺寸计算。
 *
 * 胶囊按未牵引的基础矩形取样，并向四周预留模糊余量与整栏牵引幅度（±4dp）；
 * 绘制时按当前 translationX/Y 平移取样位图，使拖动/回弹动画期间无需重复取样。
 */
internal object Os3BackdropGeometry {

    const val SAMPLE_SCALE = 0.4f
    const val BLUR_RADIUS_DP = 4f
    const val TINT_ALPHA = 0.4f

    @JvmStatic
    fun blurRadiusPx(density: Float): Int = blurRadiusPx(density, SAMPLE_SCALE)

    @JvmStatic
    fun blurRadiusPx(density: Float, scale: Float): Int {
        val den = max(density, 0.01f)
        val s = max(scale, 0.01f)
        return max(1, (BLUR_RADIUS_DP * den * s).roundToInt())
    }

    @JvmStatic
    fun padPx(density: Float): Int {
        val denominator = max(SAMPLE_SCALE, 0.01f)
        // StackBlur 为三遍盒式模糊，单侧核支撑约 3 * radius 采样像素；
        // 额外留 1 个采样像素，避免源边界/牵引极值处被裁切或边界钳制影响。
        val sampleSupport = 3 * max(1, blurRadiusPx(density)) + 1
        return max(1, ceil(sampleSupport / denominator.toDouble()).toInt())
    }

    @JvmStatic
    fun maxTranslationPx(density: Float): Int =
        max(0, ceil(max(density, 0.01f) * Os3Motion.RUBBER_BAND_DP).toInt())

    /** 取样矩形（root 坐标），覆盖胶囊基础矩形、模糊余量与整栏牵引范围。 */
    @JvmStatic
    fun captureRect(
        baseLeft: Float,
        baseTop: Float,
        width: Int,
        height: Int,
        density: Float
    ): IntArray {
        val pad = padPx(density)
        val slack = maxTranslationPx(density)
        val left = floor((baseLeft - pad - slack).toDouble()).toInt()
        val top = floor((baseTop - pad - slack).toDouble()).toInt()
        val right = ceil((baseLeft + width + pad + slack).toDouble()).toInt()
        val bottom = ceil((baseTop + height + pad + slack).toDouble()).toInt()
        return intArrayOf(left, top, right, bottom)
    }

    @JvmStatic
    fun sampleWidth(rectWidth: Int): Int =
        max(1, ceil(max(0, rectWidth) * SAMPLE_SCALE.toDouble()).toInt())

    @JvmStatic
    fun sampleHeight(rectHeight: Int): Int =
        max(1, ceil(max(0, rectHeight) * SAMPLE_SCALE.toDouble()).toInt())

    /** 绘制时位图映射到胶囊本地坐标的平移量（位图 -> root -> 胶囊本地）。 */
    @JvmStatic
    fun drawTranslateX(captureLeft: Int, baseLeft: Float, translationX: Float): Float =
        captureLeft.toFloat() - baseLeft - translationX

    @JvmStatic
    fun drawTranslateY(captureTop: Int, baseTop: Float, translationY: Float): Float =
        captureTop.toFloat() - baseTop - translationY

    @JvmStatic
    fun blurAllowed(translationX: Float, translationY: Float, density: Float): Boolean {
        val limit = maxTranslationPx(density) + 1f
        return kotlin.math.abs(translationX) <= limit
                && kotlin.math.abs(translationY) <= limit
    }
}
