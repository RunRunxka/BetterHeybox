package com.better.heybox.liquidglass.os3

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * OS3 悬浮底栏运动层参数与纯计算，对齐 InstallerX Revived
 * FloatingBottomBar / DampedDragAnimation（Miuix OS3 悬浮模式）：
 * - 位置：spring(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = 0.001f)
 * - 速度显示：spring(dampingRatio = 0.5f, stiffness = 300f, visibilityThreshold = 0.01f)
 * - 整栏牵引：上限 4dp，fraction = offset / width 夹在 [-1, 1]，
 *   panelOffset = 4dp * sign(fraction) * EaseOut(|fraction|)
 * - 整栏回弹：spring(dampingRatio = 1f, stiffness = 300f, visibilityThreshold = 0.5px)
 *
 * 弹簧按单位质量阻尼弹簧 x'' + 2ζωx' + ω²(x - target) = 0 解析积分，
 * stiffness 对应 ω²，dampingRatio 对应 ζ。
 */
internal object Os3Motion {

    const val POSITION_STIFFNESS = 1000f
    const val POSITION_DAMPING_RATIO = 1f
    const val POSITION_VISIBILITY_THRESHOLD = 0.001f

    const val VELOCITY_STIFFNESS = 300f
    const val VELOCITY_DAMPING_RATIO = 0.5f
    const val VELOCITY_VISIBILITY_THRESHOLD = POSITION_VISIBILITY_THRESHOLD * 10f

    const val OFFSET_STIFFNESS = 300f
    const val OFFSET_DAMPING_RATIO = 1f
    const val OFFSET_VISIBILITY_THRESHOLD_PX = 0.5f

    const val RUBBER_BAND_DP = 4f

    const val VELOCITY_STRETCH_DIVISOR = 10f
    const val VELOCITY_STRETCH_X = 0.75f
    const val VELOCITY_STRETCH_Y = 0.25f
    const val VELOCITY_STRETCH_CLAMP = 0.2f

    // Compose EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    private const val EASE_OUT_X2 = 0.58f

    /** Compose EaseOut 缓动曲线。 */
    @JvmStatic
    fun easeOut(input: Float): Float {
        val x = input.coerceIn(0f, 1f)
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        var u = x
        repeat(6) {
            val u2 = u * u
            val bx = 3f * EASE_OUT_X2 * u2 * (1f - u) + u2 * u
            val dbx = 6f * EASE_OUT_X2 * u * (1f - u) -
                    3f * EASE_OUT_X2 * u2 + 3f * u2
            if (dbx > 1e-6f) {
                u = (u - (bx - x) / dbx).coerceIn(0f, 1f)
            }
        }
        return (3f - 2f * u) * u * u
    }

    /** 整栏牵引视觉偏移：来源 panelOffset，最大 ±rubberBandPx。 */
    @JvmStatic
    fun rubberBandOffsetPx(
        rawOffsetPx: Float,
        barWidthPx: Float,
        rubberBandPx: Float
    ): Float {
        if (barWidthPx <= 0f || rubberBandPx <= 0f || rawOffsetPx == 0f) {
            return 0f
        }
        val fraction = (rawOffsetPx / barWidthPx).coerceIn(-1f, 1f)
        if (fraction == 0f) return 0f
        val sign = if (fraction < 0f) -1f else 1f
        return rubberBandPx * sign * easeOut(abs(fraction))
    }

    /** 来源 fastRoundToInt（0 起四舍五入，半值远离 0）后夹到有效标签范围。 */
    @JvmStatic
    fun snapIndex(targetValue: Float, tabCount: Int): Int {
        if (tabCount <= 0) return 0
        val rounded = if (targetValue >= 0f) {
            floor(targetValue + 0.5f).toInt()
        } else {
            -floor(-targetValue + 0.5f).toInt()
        }
        return rounded.coerceIn(0, tabCount - 1)
    }

    /**
     * 槽位进度坐标：槽 i 覆盖 [i, i+1]，在槽内按真实槽宽线性映射；
     * 发布中槽映射为 gapIndex，两侧不等宽、排序与 RTL 均以实际 bounds 为准。
     */
    @JvmStatic
    fun slotCoordAt(
        slots: Os3FloatingMetrics.Slots,
        x: Float,
        rtl: Boolean
    ): Float {
        val bounds = slots.tabBounds
        if (bounds.isEmpty()) return 0f
        if (slots.gapIndex >= 0 && x >= slots.gapLeftPx && x < slots.gapRightPx) {
            return slots.gapIndex.toFloat()
        }
        var leftmost = 0
        var rightmost = 0
        for (i in bounds.indices) {
            val b = bounds[i]
            if (b[0] < bounds[leftmost][0]) leftmost = i
            if (b[1] > bounds[rightmost][1]) rightmost = i
            if (x >= b[0] && x < b[1]) {
                val width = (b[1] - b[0]).coerceAtLeast(1)
                val progress = (x - b[0]) / width
                return i + if (rtl) 1f - progress else progress
            }
        }
        return if (x < bounds[leftmost][0]) {
            if (rtl) leftmost + 1f else leftmost.toFloat()
        } else {
            if (rtl) rightmost.toFloat() else rightmost + 1f
        }
    }

    /**
     * 指示器速度形变系数：对应来源 velocity / 10f，
     * 其中 velocity 为位置动画速度按跨度归一化后的值。
     */
    @JvmStatic
    fun stretchFromVelocity(valueVelocityPerSecond: Float, tabCount: Int): Float {
        val span = (tabCount - 1).coerceAtLeast(0).toFloat().coerceAtLeast(1e-6f)
        return (valueVelocityPerSecond / span) / VELOCITY_STRETCH_DIVISOR
    }

    @JvmStatic
    fun stretchScaleX(stretch: Float): Float {
        val velocity = (stretch * VELOCITY_STRETCH_X)
            .coerceIn(-VELOCITY_STRETCH_CLAMP, VELOCITY_STRETCH_CLAMP)
        return 1f / (1f - velocity)
    }

    @JvmStatic
    fun stretchScaleY(stretch: Float): Float {
        val velocity = (stretch * VELOCITY_STRETCH_Y)
            .coerceIn(-VELOCITY_STRETCH_CLAMP, VELOCITY_STRETCH_CLAMP)
        return 1f - velocity
    }
}

/**
 * 解析式阻尼弹簧（单位质量）。支持临界阻尼与欠/过阻尼，
 * 重定向目标时保留当前位置与速度，无每帧分配。
 */
internal class Os3Spring(
    stiffness: Float,
    private val dampingRatio: Float,
    private val visibilityThreshold: Float
) {
    private val mOmega = sqrt(stiffness)
    private var mPosition = 0f
    private var mVelocity = 0f
    private var mTarget = 0f
    private var mLastTimeMs = 0L
    private var mActive = false

    val position: Float
        get() = mPosition

    val velocity: Float
        get() = mVelocity

    val target: Float
        get() = mTarget

    val isActive: Boolean
        get() = mActive

    fun snapTo(value: Float, timeMs: Long) {
        mPosition = value
        mVelocity = 0f
        mTarget = value
        mLastTimeMs = timeMs
        mActive = false
    }

    fun retarget(target: Float, timeMs: Long) {
        if (mActive && mTarget == target) {
            step(timeMs)
            return
        }
        step(timeMs)
        mTarget = target
        mLastTimeMs = timeMs
        if (isAtEquilibrium()) {
            mPosition = target
            mVelocity = 0f
            mActive = false
        } else {
            mActive = true
        }
    }

    /** 推进到 timeMs，返回是否仍在运动。 */
    fun step(timeMs: Long): Boolean {
        if (!mActive) {
            mLastTimeMs = timeMs
            return false
        }
        val dt = (timeMs - mLastTimeMs) / 1000f
        if (dt <= 0f) {
            return true
        }
        mLastTimeMs = timeMs
        advance(dt)
        if (isAtEquilibrium()) {
            mPosition = mTarget
            mVelocity = 0f
            mActive = false
        }
        return mActive
    }

    private fun advance(dt: Float) {
        val x0 = mPosition - mTarget
        val v0 = mVelocity
        val w = mOmega
        val z = dampingRatio
        if (abs(z - 1f) < 1e-3f) {
            val decay = exp(-w * dt)
            val c = v0 + w * x0
            mPosition = mTarget + (x0 + c * dt) * decay
            mVelocity = (v0 - w * c * dt) * decay
        } else if (z < 1f) {
            val wd = w * sqrt(1f - z * z)
            val decay = exp(-z * w * dt)
            val cs = cos(wd * dt)
            val sn = sin(wd * dt)
            val b = (v0 + z * w * x0) / wd
            mPosition = mTarget + decay * (x0 * cs + b * sn)
            mVelocity = decay * (v0 * cs - ((z * w * v0 + w * w * x0) / wd) * sn)
        } else {
            val root = sqrt(z * z - 1f)
            val r1 = w * (-z + root)
            val r2 = w * (-z - root)
            val c1 = (v0 - r2 * x0) / (r1 - r2)
            val c2 = x0 - c1
            val e1 = exp(r1 * dt)
            val e2 = exp(r2 * dt)
            mPosition = mTarget + c1 * e1 + c2 * e2
            mVelocity = c1 * r1 * e1 + c2 * r2 * e2
        }
    }

    private fun isAtEquilibrium(): Boolean {
        val velocityThreshold = mOmega * visibilityThreshold
        return abs(mPosition - mTarget) < visibilityThreshold &&
                abs(mVelocity) < velocityThreshold
    }
}
