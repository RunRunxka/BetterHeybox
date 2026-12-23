package com.better.heybox.liquidglass.os3

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * OS3 悬浮胶囊底栏（静态外观版）。
 * 本版只负责布局、静态选中指示器与点击回调，按压/拖动/弹簧动画留给后续 PR。
 */
internal class Os3FloatingBar(context: Context) : ViewGroup(context) {

    class TabItem(@JvmField val label: CharSequence?, @JvmField val icon: Drawable?)

    fun interface OnTabSelectedListener {
        fun onTabSelected(index: Int)
    }

    private class TabHolder(
        val view: View,
        val icon: ImageView,
        val label: TextView
    )

    private var mDensity = -1f
    private var mBarHeightPx = 0
    private var mBarPaddingPx = 0
    private var mIndicatorHeightPx = 0
    private var mIconSizePx = 0
    private var mLabelGapPx = 0

    private val mHolders = ArrayList<TabHolder>()
    private val mBackground = GradientDrawable()
    private val mIndicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mIndicatorRect = RectF()

    private var mColors = Os3FloatingColors.resolve(context)
    private var mSelected = 0
    private var mCenterGapVisible = false
    private var mSlots: Os3FloatingMetrics.Slots? = null

    var onTabSelectedListener: OnTabSelectedListener? = null

    init {
        updateMetrics()
        background = mBackground
        outlineProvider = ViewOutlineProvider.BACKGROUND
        applyTheme()
    }

    private fun updateMetrics() {
        val density = context.resources.displayMetrics.density
        if (density == mDensity) {
            return
        }
        mDensity = density
        mSlots = null
        mBarHeightPx = (Os3FloatingMetrics.BAR_HEIGHT_DP * density).roundToInt()
        mBarPaddingPx = (Os3FloatingMetrics.BAR_PADDING_DP * density).roundToInt()
        mIndicatorHeightPx = (Os3FloatingMetrics.INDICATOR_HEIGHT_DP * density).roundToInt()
        mIconSizePx = (Os3FloatingMetrics.ICON_SIZE_DP * density).roundToInt()
        mLabelGapPx = (Os3FloatingMetrics.ICON_LABEL_GAP_DP * density).roundToInt()
        setPadding(mBarPaddingPx, mBarPaddingPx, mBarPaddingPx, mBarPaddingPx)
        elevation = Os3FloatingMetrics.SHADOW_RADIUS_DP * density
        for (holder in mHolders) {
            val iconLp = holder.icon.layoutParams as? LinearLayout.LayoutParams
            if (iconLp != null) {
                iconLp.width = mIconSizePx
                iconLp.height = mIconSizePx
                holder.icon.layoutParams = iconLp
            }
            val labelLp = holder.label.layoutParams as? LinearLayout.LayoutParams
            if (labelLp != null) {
                labelLp.topMargin = mLabelGapPx
                holder.label.layoutParams = labelLp
            }
            holder.label.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                Os3FloatingMetrics.LABEL_SIZE_SP)
        }
        mBackground.setCornerRadius(mBarHeightPx / 2f)
    }

    val tabCount: Int
        get() = mHolders.size

    val centerGapVisible: Boolean
        get() = mCenterGapVisible

    fun setCenterGapVisible(visible: Boolean): Boolean {
        if (mCenterGapVisible == visible) {
            return false
        }
        mCenterGapVisible = visible
        mSlots = null
        requestLayout()
        invalidate()
        return true
    }

    var selectedIndex: Int
        get() = mSelected
        set(value) {
            select(value)
        }

    private fun select(index: Int) {
        val clamped = if (mHolders.isEmpty()) 0 else index.coerceIn(0, mHolders.size - 1)
        if (clamped == mSelected) {
            return
        }
        mSelected = clamped
        applyTabColors()
        invalidate()
    }

    fun setTabs(items: List<TabItem>) {
        removeAllViews()
        mHolders.clear()
        mSlots = null
        items.forEachIndexed { index, item ->
            val holder = createTab(index, item)
            mHolders.add(holder)
            addView(holder.view)
        }
        mSelected = if (mHolders.isEmpty()) 0 else mSelected.coerceIn(0, mHolders.size - 1)
        applyTabColors()
        requestLayout()
        invalidate()
    }

    fun tabViewAt(index: Int): View? = mHolders.getOrNull(index)?.view

    fun refreshTheme() {
        mColors = Os3FloatingColors.resolve(context)
        applyTheme()
    }

    private fun applyTheme() {
        val radius = mBarHeightPx / 2f
        mBackground.setShape(GradientDrawable.RECTANGLE)
        mBackground.setCornerRadius(radius)
        mBackground.setColor(mColors.containerColor)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outlineAmbientShadowColor = mColors.shadowColor
            outlineSpotShadowColor = mColors.shadowColor
        }
        applyTabColors()
        invalidate()
    }

    private fun createTab(index: Int, item: TabItem): TabHolder {
        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER
        column.isClickable = true
        column.isFocusable = true
        column.setOnClickListener {
            onTabSelectedListener?.onTabSelected(index)
        }
        val icon = ImageView(context)
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        icon.setImageDrawable(item.icon)
        icon.visibility = if (item.icon == null) GONE else VISIBLE
        column.addView(icon, LinearLayout.LayoutParams(mIconSizePx, mIconSizePx))
        val label = TextView(context)
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, Os3FloatingMetrics.LABEL_SIZE_SP)
        label.setTextColor(mColors.contentColor)
        label.maxLines = 1
        label.setIncludeFontPadding(false)
        label.gravity = Gravity.CENTER
        label.text = item.label
        val labelLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        labelLp.topMargin = mLabelGapPx
        column.addView(label, labelLp)
        return TabHolder(column, icon, label)
    }

    private fun applyTabColors() {
        for (i in mHolders.indices) {
            val holder = mHolders[i]
            val active = i == mSelected
            val color = if (active) mColors.activeContentColor else mColors.contentColor
            holder.icon.setImageTintList(ColorStateList.valueOf(color))
            holder.label.setTextColor(color)
            holder.view.isSelected = active
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateMetrics()
        refreshTheme()
        requestLayout()
    }

    private fun isRtl(): Boolean = layoutDirection == View.LAYOUT_DIRECTION_RTL

    private fun slotsFor(widthPx: Int): Os3FloatingMetrics.Slots =
        Os3FloatingMetrics.computeSlots(
            widthPx, mHolders.size, mCenterGapVisible, mDensity, isRtl())

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (mDensity != context.resources.displayMetrics.density) {
            updateMetrics()
        }
        val count = mHolders.size
        val baseTab = (Os3FloatingMetrics.MIN_TAB_WIDTH_DP * mDensity).roundToInt()
        val baseSlot = maxOf(baseTab,
            (Os3FloatingMetrics.CENTER_SLOT_DP * mDensity).roundToInt())
        val showGap = mCenterGapVisible && count > 0
        val desiredWidth = count * baseTab +
                (if (showGap) baseSlot else 0) + paddingLeft + paddingRight
        val width = resolveSize(desiredWidth, widthMeasureSpec)
        val height = resolveSize(mBarHeightPx, heightMeasureSpec)
        setMeasuredDimension(width, height)
        val slots = slotsFor(width)
        mSlots = slots
        if (count <= 0) {
            return
        }
        val innerHeight = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        for (i in 0 until count) {
            val bounds = slots.tabBounds[i]
            val tabWidth = (bounds[1] - bounds[0]).coerceAtLeast(0)
            mHolders[i].view.measure(
                MeasureSpec.makeMeasureSpec(tabWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(innerHeight, MeasureSpec.EXACTLY)
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val count = mHolders.size
        if (count <= 0) {
            return
        }
        val slots = slotsFor(width)
        mSlots = slots
        val innerHeight = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        for (i in 0 until count) {
            val bounds = slots.tabBounds[i]
            mHolders[i].view.layout(
                bounds[0], paddingTop, bounds[1], paddingTop + innerHeight)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        mBackground.setCornerRadius(h / 2f)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val count = mHolders.size
        if (count > 0) {
            val slots = mSlots ?: slotsFor(width).also { mSlots = it }
            val bounds = slots.tabBounds.getOrNull(mSelected)
            if (bounds != null) {
                val left = bounds[0].toFloat()
                val right = bounds[1].toFloat()
                val top = paddingTop.toFloat()
                val bottom = top + mIndicatorHeightPx.toFloat()
                val radius = min(right - left, bottom - top) / 2f
                mIndicatorRect.set(left, top, right, bottom)
                mIndicatorPaint.color = mColors.indicatorColor
                canvas.drawRoundRect(mIndicatorRect, radius, radius, mIndicatorPaint)
            }
        }
        super.dispatchDraw(canvas)
    }
}
