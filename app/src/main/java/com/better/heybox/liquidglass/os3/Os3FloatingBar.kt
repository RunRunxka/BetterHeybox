package com.better.heybox.liquidglass.os3

import android.animation.ValueAnimator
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
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** OS3 悬浮胶囊底栏。 */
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

    private enum class InteractionState { IDLE, PRESSED, DRAGGING, ABANDONED }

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
    private var mSortedSlots: Os3FloatingMetrics.Slots? = null
    private var mSortedTabIndices: IntArray? = null
    private var mIndicatorBoundsReady = false
    private var mInteractionState = InteractionState.IDLE
    private var mActivePointerId = MotionEvent.INVALID_POINTER_ID
    private var mDownX = 0f
    private var mDownY = 0f
    private var mTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var mVelocityTracker: VelocityTracker? = null
    private var mDragStretch = 0f
    private var mIndicatorAnimator: ValueAnimator? = null
    private var mAnimationGeneration = 0
    private var mAnimationTargetIndex = -1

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
        if (mDensity >= 0f) {
            resetGeometryState()
        }
        mTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        mDensity = density
        mSlots = null
        mIndicatorBoundsReady = false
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
        resetGeometryState()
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
        val changed = clamped != mSelected
        mSelected = clamped
        if (changed) {
            applyTabColors()
        }
        if (mInteractionState == InteractionState.DRAGGING) {
            return
        }
        if (!mIndicatorBoundsReady || !isLaidOut) {
            cancelIndicatorAnimator()
            mDragStretch = 0f
            setIndicatorForIndex(clamped)
        } else {
            animateIndicatorTo(clamped)
        }
    }

    private fun resetGestureTracking() {
        mActivePointerId = MotionEvent.INVALID_POINTER_ID
        mInteractionState = InteractionState.IDLE
        mVelocityTracker?.clear()
    }

    private fun cancelInteraction() {
        resetGestureTracking()
        mDragStretch = 0f
    }

    private fun resetGeometryState() {
        val hadGesture = mInteractionState != InteractionState.IDLE
        cancelInteraction()
        if (hadGesture) {
            // 几何变化后拦截仍发给原触摸项的旧事件，避免误触发点击或选中。
            mInteractionState = InteractionState.ABANDONED
        }
        cancelIndicatorAnimator()
        mSlots = null
        mSortedSlots = null
        mSortedTabIndices = null
        mIndicatorBoundsReady = false
        mTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    }

    private fun cancelIndicatorAnimator() {
        mAnimationGeneration++
        mAnimationTargetIndex = -1
        val animator = mIndicatorAnimator
        mIndicatorAnimator = null
        animator?.cancel()
    }

    fun setTabs(items: List<TabItem>) {
        cancelInteraction()
        cancelIndicatorAnimator()
        removeAllViews()
        mHolders.clear()
        mSlots = null
        mSortedSlots = null
        mSortedTabIndices = null
        mIndicatorBoundsReady = false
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
        val column = object : LinearLayout(context) {
            override fun performLongClick(): Boolean =
                finishTabLongClick(this, super.performLongClick())
        }
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER
        column.isClickable = true
        column.isFocusable = true
        column.setOnClickListener {
            onTabSelectedListener?.onTabSelected(index)
        }
        column.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> animateTabScale(view, PRESSED_SCALE, PRESS_DURATION_MS)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    animateTabScale(view, 1f, RELEASE_DURATION_MS)
            }
            false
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

    private fun animateTabScale(view: View, scale: Float, duration: Long) {
        view.animate().cancel()
        view.animate()
            .scaleX(scale)
            .scaleY(scale)
            .setDuration(duration)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun onLongClickConsumed(view: View) {
        animateTabScale(view, 1f, RELEASE_DURATION_MS)
        if (mInteractionState != InteractionState.IDLE) {
            abortGestureAndSettle()
        }
    }

    private fun finishTabLongClick(view: View, handled: Boolean): Boolean {
        if (handled) {
            onLongClickConsumed(view)
        }
        return handled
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

    override fun onRtlPropertiesChanged(layoutDirection: Int) {
        super.onRtlPropertiesChanged(layoutDirection)
        resetGeometryState()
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
        val baseSlot = max(baseTab,
            (Os3FloatingMetrics.CENTER_SLOT_DP * mDensity).roundToInt())
        val showGap = mCenterGapVisible && count > 0
        val desiredWidth = count * baseTab +
                (if (showGap) baseSlot else 0) + paddingLeft + paddingRight
        val width = resolveSize(desiredWidth, widthMeasureSpec)
        val height = resolveSize(mBarHeightPx, heightMeasureSpec)
        if (width != measuredWidth || height != measuredHeight) {
            resetGeometryState()
        }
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
        if (!mIndicatorBoundsReady || changed) {
            cancelIndicatorAnimator()
            mDragStretch = 0f
            setIndicatorForIndex(mSelected)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        mBackground.setCornerRadius(h / 2f)
        resetGeometryState()
    }

    private fun isInRoundedCapsule(x: Float, y: Float): Boolean {
        if (width <= 0 || height <= 0) {
            return false
        }
        if (x < 0f || x >= width || y < 0f || y >= height) {
            return false
        }
        val radius = min(width, height) / 2f
        val cx = x.coerceIn(radius, width - radius)
        val cy = y.coerceIn(radius, height - radius)
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy <= radius * radius
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN
            && !isInRoundedCapsule(event.x, event.y)
        ) {
            resetGestureTracking()
            return false
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetGestureTracking()
                val index = tabIndexAt(event.x)
                if (index >= 0) {
                    mActivePointerId = event.getPointerId(0)
                    mInteractionState = InteractionState.PRESSED
                    mDownX = event.x
                    mDownY = event.y
                    val tracker = mVelocityTracker ?: VelocityTracker.obtain().also {
                        mVelocityTracker = it
                    }
                    tracker.clear()
                    tracker.addMovement(event)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                when (mInteractionState) {
                    InteractionState.DRAGGING, InteractionState.ABANDONED -> return true
                    InteractionState.PRESSED -> if (handlePressedMove(event)) {
                        return true
                    }
                    InteractionState.IDLE -> Unit
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                if (mInteractionState != InteractionState.IDLE) {
                    abortGestureAndSettle()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                when (mInteractionState) {
                    InteractionState.ABANDONED -> {
                        resetGestureTracking()
                        settleIndicatorToSelected()
                        return true
                    }
                    InteractionState.PRESSED -> {
                        resetGestureTracking()
                        settleIndicatorToSelected()
                    }
                    else -> Unit
                }
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                when (mInteractionState) {
                    InteractionState.DRAGGING -> {
                        if (event.pointerCount > 1
                            || event.findPointerIndex(mActivePointerId) < 0
                        ) {
                            abortGestureAndSettle()
                            return true
                        }
                        val x = event.getX(event.findPointerIndex(mActivePointerId))
                        mVelocityTracker?.addMovement(event)
                        updateDrag(x)
                    }
                    InteractionState.PRESSED -> handlePressedMove(event)
                    InteractionState.ABANDONED, InteractionState.IDLE -> Unit
                }
            }
            MotionEvent.ACTION_UP -> {
                if (mInteractionState == InteractionState.DRAGGING) {
                    if (event.pointerCount > 1
                        || event.findPointerIndex(mActivePointerId) < 0
                    ) {
                        abortGestureAndSettle()
                        resetGestureTracking()
                        return true
                    }
                    val x = event.getX(event.findPointerIndex(mActivePointerId))
                    val y = event.getY(event.findPointerIndex(mActivePointerId))
                    mVelocityTracker?.addMovement(event)
                    mVelocityTracker?.computeCurrentVelocity(1000)
                    val velocityX = mVelocityTracker?.xVelocity ?: 0f
                    finishDrag(x, y, velocityX)
                } else if (mInteractionState != InteractionState.IDLE) {
                    resetGestureTracking()
                    settleIndicatorToSelected()
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                if (mInteractionState != InteractionState.IDLE) {
                    abortGestureAndSettle()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (mInteractionState != InteractionState.IDLE) {
                    resetGestureTracking()
                    settleIndicatorToSelected()
                }
            }
        }
        return true
    }

    private fun handlePressedMove(event: MotionEvent): Boolean {
        if (event.pointerCount > 1 || event.findPointerIndex(mActivePointerId) < 0) {
            abortGestureAndSettle()
            return true
        }
        val pointerIndex = event.findPointerIndex(mActivePointerId)
        val dx = event.getX(pointerIndex) - mDownX
        val dy = event.getY(pointerIndex) - mDownY
        if (abs(dx) > mTouchSlop && abs(dx) >= abs(dy) * HORIZONTAL_DRAG_RATIO) {
            mInteractionState = InteractionState.DRAGGING
            cancelIndicatorAnimator()
            mDragStretch = 0f
            mVelocityTracker?.addMovement(event)
            updateDrag(event.getX(pointerIndex))
            return true
        }
        if (abs(dy) > mTouchSlop) {
            mInteractionState = InteractionState.ABANDONED
            mVelocityTracker?.clear()
            return true
        }
        return false
    }

    private fun abortGestureAndSettle() {
        resetGestureTracking()
        mInteractionState = InteractionState.ABANDONED
        settleIndicatorToSelected()
    }

    private fun settleIndicatorToSelected() {
        animateIndicatorTo(mSelected)
    }

    private fun tabIndexAt(x: Float): Int {
        val slots = mSlots ?: slotsFor(width).also { mSlots = it }
        for (i in slots.tabBounds.indices) {
            val bounds = slots.tabBounds[i]
            if (x >= bounds[0] && x < bounds[1]) {
                return i
            }
        }
        return -1
    }

    private fun isInCenterGap(x: Float): Boolean {
        if (!mCenterGapVisible) {
            return false
        }
        val slots = mSlots ?: slotsFor(width).also { mSlots = it }
        return slots.gapIndex >= 0 && x >= slots.gapLeftPx && x < slots.gapRightPx
    }

    private fun updateDrag(x: Float) {
        val slots = mSlots ?: slotsFor(width).also { mSlots = it }
        if (slots.tabBounds.isEmpty()) {
            return
        }
        val positionChanged = setIndicatorForPosition(x, slots)
        mVelocityTracker?.computeCurrentVelocity(1000)
        val velocity = mVelocityTracker?.xVelocity ?: 0f
        val stretch = (velocity / STRETCH_VELOCITY_PX_PER_SECOND)
            .coerceIn(-MAX_DRAG_STRETCH, MAX_DRAG_STRETCH)
        val stretchChanged = mDragStretch != stretch
        mDragStretch = stretch
        if (stretchChanged && !positionChanged) {
            invalidate()
        }
    }

    private fun releaseTabIndexAt(x: Float, y: Float): Int {
        if (x < 0f || x >= width || y < 0f || y >= height) {
            return -1
        }
        if (y < paddingTop || y >= height - paddingBottom) {
            return -1
        }
        if (isInCenterGap(x)) {
            return -1
        }
        val slots = mSlots ?: slotsFor(width).also { mSlots = it }
        for (i in slots.tabBounds.indices) {
            val bounds = slots.tabBounds[i]
            if (x >= bounds[0] && x < bounds[1]) {
                return i
            }
        }
        return -1
    }

    private fun finishDrag(x: Float, y: Float, velocityX: Float) {
        resetGestureTracking()
        mDragStretch = (velocityX / STRETCH_VELOCITY_PX_PER_SECOND)
            .coerceIn(-MAX_DRAG_STRETCH, MAX_DRAG_STRETCH)
        val target = releaseTabIndexAt(x, y)
        if (target < 0 || target == mSelected) {
            animateIndicatorTo(mSelected)
            return
        }
        onTabSelectedListener?.onTabSelected(target)
        // 宿主接受时 select() 已开始动画；拒绝、搜索或没有监听时从预览位置回弹。
        animateIndicatorTo(mSelected)
    }

    private fun orderedTabIndices(slots: Os3FloatingMetrics.Slots): IntArray {
        val cached = mSortedTabIndices
        if (cached != null && mSortedSlots === slots) {
            return cached
        }
        val ordered = slots.tabBounds.indices.sortedBy { index ->
            (slots.tabBounds[index][0] + slots.tabBounds[index][1]) / 2f
        }.toIntArray()
        mSortedSlots = slots
        mSortedTabIndices = ordered
        return ordered
    }

    private fun setIndicatorForPosition(
        x: Float,
        slots: Os3FloatingMetrics.Slots
    ): Boolean {
        val ordered = orderedTabIndices(slots)
        if (ordered.isEmpty()) {
            return false
        }
        val first = slots.tabBounds[ordered.first()]
        if (x <= (first[0] + first[1]) / 2f) {
            return setIndicatorForIndex(ordered.first())
        }
        val last = slots.tabBounds[ordered.last()]
        if (x >= (last[0] + last[1]) / 2f) {
            return setIndicatorForIndex(ordered.last())
        }
        for (i in 0 until ordered.lastIndex) {
            val from = slots.tabBounds[ordered[i]]
            val to = slots.tabBounds[ordered[i + 1]]
            val fromCenter = (from[0] + from[1]) / 2f
            val toCenter = (to[0] + to[1]) / 2f
            if (x <= toCenter) {
                val fraction = ((x - fromCenter) / (toCenter - fromCenter)).coerceIn(0f, 1f)
                return setIndicatorRect(
                    from[0] + (to[0] - from[0]) * fraction,
                    indicatorTop(),
                    from[1] + (to[1] - from[1]) * fraction,
                    indicatorBottom()
                )
            }
        }
        return false
    }

    private fun setIndicatorForIndex(index: Int): Boolean {
        val slots = mSlots ?: slotsFor(width).also { mSlots = it }
        val bounds = slots.tabBounds.getOrNull(index) ?: return false
        return setIndicatorRect(
            bounds[0].toFloat(), indicatorTop(), bounds[1].toFloat(), indicatorBottom())
    }

    private fun indicatorTop(): Float = paddingTop.toFloat()

    private fun indicatorBottom(): Float = min(
        (paddingTop + mIndicatorHeightPx).toFloat(), (height - paddingBottom).toFloat())

    private fun setIndicatorRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): Boolean {
        if (mIndicatorBoundsReady
            && mIndicatorRect.left == left
            && mIndicatorRect.top == top
            && mIndicatorRect.right == right
            && mIndicatorRect.bottom == bottom
        ) {
            return false
        }
        mIndicatorRect.set(left, top, right, bottom)
        mIndicatorBoundsReady = true
        invalidate()
        return true
    }

    private fun animateIndicatorTo(index: Int) {
        if (mIndicatorAnimator != null && mAnimationTargetIndex == index) {
            // 同一目标的过渡仍在进行时继续，不打断；其余路径先取消旧动画。
            return
        }
        cancelIndicatorAnimator()
        val slots = mSlots ?: slotsFor(width).also { mSlots = it }
        val bounds = slots.tabBounds.getOrNull(index)
        if (bounds == null || !mIndicatorBoundsReady) {
            mDragStretch = 0f
            if (bounds != null) {
                setIndicatorForIndex(index)
            } else {
                invalidate()
            }
            return
        }
        val targetLeft = bounds[0].toFloat()
        val targetRight = bounds[1].toFloat()
        val targetTop = indicatorTop()
        val targetBottom = indicatorBottom()
        if (abs(mIndicatorRect.left - targetLeft) < 0.5f
            && abs(mIndicatorRect.right - targetRight) < 0.5f
            && mDragStretch == 0f
        ) {
            mIndicatorRect.set(targetLeft, targetTop, targetRight, targetBottom)
            mDragStretch = 0f
            invalidate()
            return
        }
        val start = RectF(mIndicatorRect)
        val startStretch = mDragStretch
        val generation = mAnimationGeneration
        mAnimationTargetIndex = index
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = INDICATOR_ANIMATION_MS
        animator.interpolator = CriticallyDampedInterpolator()
        animator.addUpdateListener { valueAnimator ->
            val fraction = valueAnimator.animatedValue as Float
            val stretch = startStretch * (1f - fraction)
            val stretchChanged = mDragStretch != stretch
            mDragStretch = stretch
            val rectChanged = setIndicatorRect(
                start.left + (targetLeft - start.left) * fraction,
                start.top + (targetTop - start.top) * fraction,
                start.right + (targetRight - start.right) * fraction,
                start.bottom + (targetBottom - start.bottom) * fraction
            )
            if (stretchChanged && !rectChanged) {
                invalidate()
            }
        }
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (generation == mAnimationGeneration) {
                    val stretchChanged = mDragStretch != 0f
                    mDragStretch = 0f
                    val rectChanged = setIndicatorRect(
                        targetLeft, targetTop, targetRight, targetBottom)
                    mIndicatorAnimator = null
                    mAnimationTargetIndex = -1
                    if (stretchChanged && !rectChanged) {
                        invalidate()
                    }
                }
            }
        })
        mIndicatorAnimator = animator
        animator.start()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (mHolders.isNotEmpty() && mIndicatorBoundsReady) {
            mIndicatorPaint.color = mColors.indicatorColor
            val save = canvas.save()
            val centerX = mIndicatorRect.centerX()
            val centerY = mIndicatorRect.centerY()
            val velocityX = (mDragStretch * 0.75f).coerceIn(-0.2f, 0.2f)
            val velocityY = (mDragStretch * 0.25f).coerceIn(-0.2f, 0.2f)
            canvas.scale(1f / (1f - velocityX), 1f - velocityY, centerX, centerY)
            val radius = min(mIndicatorRect.width(), mIndicatorRect.height()) / 2f
            canvas.drawRoundRect(mIndicatorRect, radius, radius, mIndicatorPaint)
            canvas.restoreToCount(save)
        }
        super.dispatchDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        cancelInteraction()
        cancelIndicatorAnimator()
        mVelocityTracker?.recycle()
        mVelocityTracker = null
        mDragStretch = 0f
        setIndicatorForIndex(mSelected)
        for (holder in mHolders) {
            holder.view.animate().cancel()
            holder.view.scaleX = 1f
            holder.view.scaleY = 1f
        }
        super.onDetachedFromWindow()
    }

    private class CriticallyDampedInterpolator : Interpolator {
        private val endValue = 1f - 9f * exp(-8f)

        override fun getInterpolation(input: Float): Float {
            val t = input.coerceIn(0f, 1f)
            return ((1f - (1f + 8f * t) * exp(-8f * t)) / endValue)
                .coerceIn(0f, 1f)
        }
    }

    private companion object {
        const val PRESSED_SCALE = 1.2f
        const val PRESS_DURATION_MS = 120L
        const val RELEASE_DURATION_MS = 180L
        const val INDICATOR_ANIMATION_MS = 240L
        const val HORIZONTAL_DRAG_RATIO = 1.2f
        const val STRETCH_VELOCITY_PX_PER_SECOND = 5000f
        const val MAX_DRAG_STRETCH = 0.2f
    }
}
