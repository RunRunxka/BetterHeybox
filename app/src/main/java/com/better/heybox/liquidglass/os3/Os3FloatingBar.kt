package com.better.heybox.liquidglass.os3

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.better.heybox.liquidglass.LiquidGlassLog
import com.better.heybox.liquidglass.StackBlur
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** OS3 悬浮胶囊底栏。 */
internal class Os3FloatingBar(context: Context) : ViewGroup(context) {

    class TabItem(@JvmField val label: CharSequence?, @JvmField val icon: Drawable?)

    fun interface OnTabSelectedListener {
        fun onTabSelected(index: Int)
    }

    fun interface OnCapsuleOffsetListener {
        fun onCapsuleOffsetChanged(offset: Float)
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
    private var mRubberBandPx = 0f

    private val mHolders = ArrayList<TabHolder>()
    private val mBackground = GradientDrawable()
    private val mIndicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mIndicatorRect = RectF()

    private val mValueSpring = Os3Spring(
        Os3Motion.POSITION_STIFFNESS,
        Os3Motion.POSITION_DAMPING_RATIO,
        Os3Motion.POSITION_VISIBILITY_THRESHOLD
    )
    private val mVelocitySpring = Os3Spring(
        Os3Motion.VELOCITY_STIFFNESS,
        Os3Motion.VELOCITY_DAMPING_RATIO,
        Os3Motion.VELOCITY_VISIBILITY_THRESHOLD
    )
    private val mOffsetSpring = Os3Spring(
        Os3Motion.OFFSET_STIFFNESS,
        Os3Motion.OFFSET_DAMPING_RATIO,
        Os3Motion.OFFSET_VISIBILITY_THRESHOLD_PX
    )

    private var mColors = Os3FloatingColors.resolve(context)
    private var mSelected = 0
    private var mCenterGapVisible = false
    private var mSlots: Os3FloatingMetrics.Slots? = null
    private var mIndicatorBoundsReady = false
    private var mInteractionState = InteractionState.IDLE
    private var mActivePointerId = MotionEvent.INVALID_POINTER_ID
    private var mDownX = 0f
    private var mDownY = 0f
    private var mLastDragX = 0f
    private var mPressFraction = 0f
    private var mTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var mTouchSequenceActive = false
    private var mTargetValue = 0f
    private var mDragStretch = 0f
    private var mCapsuleOffsetPx = 0f
    private var mIndicatorAnimator: ValueAnimator? = null
    private var mTrackVelocity = true
    private var mInDragRelease = false
    private var mAnimationsEnabled = true

    private var mBackdropRoot: ViewGroup? = null
    private var mBackdropSource: View? = null
    private var mBackdropExcluded: View? = null
    private val mBackdropTracked = ArrayList<View>(3)
    private val mOffsetMethodCache = HashMap<Class<*>, Method>()
    private val mOffsetMethodMiss = HashSet<Class<*>>()
    private var mBackdropScrollHash = Int.MIN_VALUE
    private var mBackdropEnabled = false
    private var mBackdropDirty = false
    private var mBackdropFrameValid = false
    private var mBackdropBitmap: Bitmap? = null
    private var mBackdropCanvas: Os3BackdropCanvas? = null
    private val mBackdropPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val mBackdropTintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mCapsulePath = Path()
    private var mCapsulePathW = -1
    private var mCapsulePathH = -1
    private var mBackdropTintColor = 0
    private var mBlurPixels: IntArray? = null
    private var mBlurTemp: IntArray? = null
    private var mBackdropListenerSource: View? = null
    private var mBackdropListenerObserver: ViewTreeObserver? = null
    private var mBackdropSourceRevoked = false
    private var mBackdropObservedAlpha = 1f
    private var mBackdropContentSignature = 0
    private var mCaptureSourceAlpha = 1f
    private var mBackdropCaptureCount = 0
    private var mBackdropRequestCount = 0
    private val mBackdropPreDrawListener = object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            onBackdropPreDraw()
            return true
        }
    }
    private var mCaptureLeft = 0
    private var mCaptureTop = 0
    private var mCaptureScaleX = 1f
    private var mCaptureScaleY = 1f
    private var mCaptureWidth = 0
    private var mCaptureHeight = 0
    private var mCaptureBaseLeft = 0f
    private var mCaptureBaseTop = 0f

    var onTabSelectedListener: OnTabSelectedListener? = null

    /** 整栏牵引偏移变化时同步兄弟发布键视图。 */
    var onCapsuleOffsetChanged: OnCapsuleOffsetListener? = null

    init {
        updateMetrics()
        background = mBackground
        outlineProvider = ViewOutlineProvider.BACKGROUND
        setWillNotDraw(false)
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
        mRubberBandPx = Os3Motion.RUBBER_BAND_DP * density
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
        // PRESSED/DRAGGING 期间保留手势自己的目标基准，宿主异步改选只更新 mSelected。
        if (mInteractionState == InteractionState.PRESSED ||
            mInteractionState == InteractionState.DRAGGING
        ) {
            return
        }
        if (!mIndicatorBoundsReady || !isLaidOut) {
            snapIndicatorToIndex(clamped)
        } else {
            animateIndicatorTo(clamped, mInDragRelease)
        }
    }

    private fun resetGestureTracking() {
        mActivePointerId = MotionEvent.INVALID_POINTER_ID
        mInteractionState = InteractionState.IDLE
    }

    private fun cancelInteraction() {
        resetGestureTracking()
        mPressFraction = 0f
        mLastDragX = 0f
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
        mIndicatorBoundsReady = false
        mTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        resetMotion(false)
        invalidateBackdropFrame()
    }

    private fun cancelIndicatorAnimator() {
        stopTicker()
    }

    fun setTabs(items: List<TabItem>) {
        cancelInteraction()
        cancelIndicatorAnimator()
        removeAllViews()
        mHolders.clear()
        mSlots = null
        mIndicatorBoundsReady = false
        items.forEachIndexed { index, item ->
            val holder = createTab(index, item)
            mHolders.add(holder)
            addView(holder.view)
        }
        mSelected = if (mHolders.isEmpty()) 0 else mSelected.coerceIn(0, mHolders.size - 1)
        applyTabColors()
        resetMotion(false)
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
        mBackdropTintColor = backdropTintColor(mColors.containerColor)
        mBackdropTintPaint.color = mBackdropTintColor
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
            snapIndicatorToIndex(mSelected)
        }
        if (changed) {
            invalidateBackdropFrame()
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
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isInRoundedCapsule(event.x, event.y)) {
                    mTouchSequenceActive = false
                    resetGestureTracking()
                    return false
                }
                val handled = super.dispatchTouchEvent(event)
                mTouchSequenceActive = handled
                return handled
            }
            MotionEvent.ACTION_UP -> {
                val active = mTouchSequenceActive
                mTouchSequenceActive = false
                if (!isInRoundedCapsule(event.x, event.y)) {
                    if (!active) {
                        return false
                    }
                    // 已接管手势在透明圆角外抬起：按 CANCEL 派发，既不触发子项点击也不提交。
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    val handled = super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    return handled
                }
                return super.dispatchTouchEvent(event)
            }
            MotionEvent.ACTION_CANCEL -> {
                val handled = super.dispatchTouchEvent(event)
                mTouchSequenceActive = false
                return handled
            }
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
                    mDownX = event.x + translationX
                    mDownY = event.y
                    mLastDragX = mDownX
                    val slots = mSlots ?: slotsFor(width).also { mSlots = it }
                    mPressFraction = Os3Motion.slotCoordAt(slots, event.x, isRtl()) - index
                    // 按下有效标签立即向命中槽弹动，不等松手。
                    retargetValueSpring(index.toFloat(), true, SystemClock.uptimeMillis())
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
                        val x = event.getX(event.findPointerIndex(mActivePointerId)) +
                                translationX
                        applyDrag(x, SystemClock.uptimeMillis())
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
                    val pointerIndex = event.findPointerIndex(mActivePointerId)
                    // 松手命中按当前局部坐标判定；仅位移累计使用稳定坐标。
                    finishDrag(event.getX(pointerIndex), event.getY(pointerIndex))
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
        val x = event.getX(pointerIndex) + translationX
        val y = event.getY(pointerIndex)
        val dx = x - mDownX
        val dy = y - mDownY
        if (abs(dx) > mTouchSlop && abs(dx) >= abs(dy) * HORIZONTAL_DRAG_RATIO) {
            mInteractionState = InteractionState.DRAGGING
            mLastDragX = mDownX
            applyDrag(x, SystemClock.uptimeMillis())
            return true
        }
        if (abs(dy) > mTouchSlop) {
            mInteractionState = InteractionState.ABANDONED
            settleIndicatorToSelected()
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
        val now = SystemClock.uptimeMillis()
        releaseCapsuleOffset(now)
        if (!mIndicatorBoundsReady || !isLaidOut) {
            snapIndicatorToIndex(mSelected)
            return
        }
        retargetValueSpring(mSelected.toFloat(), true, now)
    }

    private fun releaseCapsuleOffset(now: Long) {
        mOffsetSpring.step(now)
        if (mOffsetSpring.position != 0f || mOffsetSpring.velocity != 0f) {
            mOffsetSpring.retarget(0f, now)
        }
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

    private fun applyDrag(x: Float, now: Long) {
        val slots = mSlots ?: slotsFor(width).also { mSlots = it }
        if (slots.tabBounds.isEmpty()) {
            mLastDragX = x
            updateMotion(now)
            return
        }
        val animated = refreshAnimationsEnabled()
        val previousX = mLastDragX
        if (x >= 0f && x <= width && previousX >= 0f && previousX <= width) {
            val rtl = isRtl()
            val deltaCoord = Os3Motion.slotCoordAt(slots, x, rtl) -
                    Os3Motion.slotCoordAt(slots, previousX, rtl)
            if (deltaCoord != 0f) {
                val lastIndex = (slots.tabBounds.size - 1).toFloat()
                mTargetValue = (mTargetValue + deltaCoord).coerceIn(0f, lastIndex)
                mTrackVelocity = true
                if (animated) {
                    mValueSpring.retarget(mTargetValue, now)
                } else {
                    mValueSpring.snapTo(mTargetValue, now)
                }
            }
            val deltaPx = x - previousX
            if (deltaPx != 0f && animated) {
                mOffsetSpring.step(now)
                mOffsetSpring.snapTo(mOffsetSpring.position + deltaPx, now)
            }
        }
        mLastDragX = x
        updateMotion(now)
    }

    private fun finishDrag(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        resetGestureTracking()
        releaseCapsuleOffset(now)
        if (releaseTabIndexAt(x, y) < 0) {
            animateIndicatorTo(mSelected, true)
            return
        }
        val snap = Os3Motion.snapIndex(mTargetValue, mHolders.size)
        // 先向取整目标收束并承接当前位移与速度，再提交宿主。
        retargetValueSpring(snap.toFloat(), true, now)
        if (snap != mSelected) {
            mInDragRelease = true
            try {
                onTabSelectedListener?.onTabSelected(snap)
            } finally {
                mInDragRelease = false
            }
        }
        // 宿主接受时 mSelected 已是 snap；拒绝、搜索或没有监听时回弹到当前选中。
        animateIndicatorTo(mSelected, true)
    }

    private fun snapIndicatorToIndex(index: Int) {
        val now = SystemClock.uptimeMillis()
        stopTicker()
        mTargetValue = index.toFloat()
        mValueSpring.snapTo(index.toFloat(), now)
        mOffsetSpring.snapTo(0f, now)
        mVelocitySpring.snapTo(0f, now)
        mTrackVelocity = true
        applyMotionSnapshot(true)
        invalidate()
    }

    private fun resetMotion(updateIndicator: Boolean) {
        val now = SystemClock.uptimeMillis()
        stopTicker()
        mTargetValue = mSelected.toFloat()
        mValueSpring.snapTo(mSelected.toFloat(), now)
        mOffsetSpring.snapTo(0f, now)
        mVelocitySpring.snapTo(0f, now)
        mTrackVelocity = true
        applyMotionSnapshot(updateIndicator)
    }

    private fun valueSpan(): Float =
        max((mHolders.size - 1).coerceAtLeast(0).toFloat(), 1e-6f)

    private fun applyIndicatorRectForValue(value: Float): Boolean {
        val slots = mSlots ?: slotsFor(width).also { mSlots = it }
        val bounds = slots.tabBounds
        if (bounds.isEmpty()) {
            return false
        }
        val last = bounds.size - 1
        val v = value.coerceIn(0f, last.toFloat())
        val top = indicatorTop()
        val bottom = indicatorBottom()
        if (last == 0 || v >= last.toFloat()) {
            val b = bounds[last]
            return setIndicatorRect(b[0].toFloat(), top, b[1].toFloat(), bottom)
        }
        val from = v.toInt()
        val fraction = v - from
        val a = bounds[from]
        if (fraction == 0f) {
            return setIndicatorRect(a[0].toFloat(), top, a[1].toFloat(), bottom)
        }
        val b = bounds[from + 1]
        return setIndicatorRect(
            a[0] + (b[0] - a[0]) * fraction,
            top,
            a[1] + (b[1] - a[1]) * fraction,
            bottom
        )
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

    private fun animateIndicatorTo(index: Int, trackVelocity: Boolean) {
        val now = SystemClock.uptimeMillis()
        val slots = mSlots ?: slotsFor(width).also { mSlots = it }
        if (index !in slots.tabBounds.indices || !mIndicatorBoundsReady) {
            snapIndicatorToIndex(index)
            return
        }
        retargetValueSpring(index.toFloat(), trackVelocity, now)
    }

    private fun retargetValueSpring(target: Float, trackVelocity: Boolean, now: Long) {
        mTargetValue = target
        if (!refreshAnimationsEnabled()) {
            settleMotionImmediately(now)
            return
        }
        if (trackVelocity) {
            mTrackVelocity = true
            mValueSpring.retarget(target, now)
            val normalized = if (mValueSpring.isActive) {
                mValueSpring.velocity / valueSpan()
            } else {
                0f
            }
            mVelocitySpring.snapTo(normalized, now)
        } else {
            if (mTrackVelocity) {
                mValueSpring.step(now)
                val normalized = if (mValueSpring.isActive) {
                    mValueSpring.velocity / valueSpan()
                } else {
                    0f
                }
                mVelocitySpring.snapTo(normalized, now)
            }
            mTrackVelocity = false
            mValueSpring.retarget(target, now)
            if (mVelocitySpring.position != 0f || mVelocitySpring.velocity != 0f) {
                mVelocitySpring.retarget(0f, now)
            }
        }
        updateMotion(now)
    }

    private fun applyMotionSnapshot(updateIndicator: Boolean): Boolean {
        val stretch = mVelocitySpring.position / Os3Motion.VELOCITY_STRETCH_DIVISOR
        var changed = false
        if (mDragStretch != stretch) {
            mDragStretch = stretch
            changed = true
        }
        if (updateIndicator && applyIndicatorRectForValue(mValueSpring.position)) {
            changed = true
        }
        val offset = Os3Motion.rubberBandOffsetPx(
            mOffsetSpring.position, width.toFloat(), mRubberBandPx)
        if (mCapsuleOffsetPx != offset || translationX != offset) {
            mCapsuleOffsetPx = offset
            translationX = offset
            onCapsuleOffsetChanged?.onCapsuleOffsetChanged(offset)
            changed = true
        }
        return changed
    }

    private fun hasActiveMotion(): Boolean =
        mValueSpring.isActive || mOffsetSpring.isActive ||
                (!mTrackVelocity && mVelocitySpring.isActive)

    private fun refreshAnimationsEnabled(): Boolean {
        mAnimationsEnabled = ValueAnimator.areAnimatorsEnabled() &&
                isAnimatorDurationScaleEnabled()
        return mAnimationsEnabled
    }

    private fun animationsEnabled(): Boolean =
        mAnimationsEnabled && ValueAnimator.areAnimatorsEnabled()

    private fun isAnimatorDurationScaleEnabled(): Boolean = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) != 0f
    } catch (ignored: RuntimeException) {
        true
    }

    private fun settleMotionImmediately(now: Long) {
        stopTicker()
        mValueSpring.snapTo(mTargetValue, now)
        mOffsetSpring.snapTo(0f, now)
        mVelocitySpring.snapTo(0f, now)
        mTrackVelocity = true
        val changed = applyMotionSnapshot(true)
        if (changed) {
            invalidate()
        }
    }

    private fun updateMotion(now: Long) {
        if (!animationsEnabled()) {
            settleMotionImmediately(now)
            return
        }
        mValueSpring.step(now)
        mOffsetSpring.step(now)
        if (mTrackVelocity) {
            val normalized = if (mValueSpring.isActive) {
                mValueSpring.velocity / valueSpan()
            } else {
                0f
            }
            mVelocitySpring.snapTo(normalized, now)
        } else {
            mVelocitySpring.step(now)
            if (!mVelocitySpring.isActive && mVelocitySpring.position != 0f) {
                mVelocitySpring.snapTo(0f, now)
            }
        }
        val changed = applyMotionSnapshot(true)
        if (hasActiveMotion()) {
            ensureTicker()
        } else {
            stopTicker()
        }
        if (changed) {
            invalidate()
        }
    }

    private fun ensureTicker() {
        if (mIndicatorAnimator != null) {
            return
        }
        if (!refreshAnimationsEnabled()) {
            settleMotionImmediately(SystemClock.uptimeMillis())
            return
        }
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = SPRING_DRIVER_MS
        animator.interpolator = LinearInterpolator()
        animator.addUpdateListener { onTickerFrame() }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (mIndicatorAnimator !== animation) {
                    return
                }
                mIndicatorAnimator = null
                if (!hasActiveMotion()) {
                    return
                }
                val now = SystemClock.uptimeMillis()
                if (!animationsEnabled()) {
                    settleMotionImmediately(now)
                } else {
                    // 10 秒驱动窗口结束但弹簧仍在运动：按统一时钟继续续帧。
                    updateMotion(now)
                }
            }
        })
        mIndicatorAnimator = animator
        animator.start()
    }

    private fun stopTicker() {
        val animator = mIndicatorAnimator ?: return
        mIndicatorAnimator = null
        animator.cancel()
    }

    private fun onTickerFrame() {
        updateMotion(SystemClock.uptimeMillis())
    }

    /** 仅由 OS3 安装器在安全穿底生效时绑定真实内容源。 */
    internal fun configureBackdrop(
        root: ViewGroup,
        source: View,
        excluded: View?,
        tracked: List<View>?
    ) {
        mBackdropRoot = root
        mBackdropSource = source
        mBackdropExcluded = excluded
        mBackdropTracked.clear()
        if (tracked != null && tracked.isNotEmpty()) {
            mBackdropTracked.addAll(tracked)
        }
        mBackdropScrollHash = Int.MIN_VALUE
        mBackdropEnabled = true
        mBackdropSourceRevoked = false
        mBackdropObservedAlpha = source.alpha
        mBackdropContentSignature = computeBackdropContentSignature()
        ensureBackdropDrawListener(source)
    }

    /** 内容滚动/布局或页面变化：立即撤销旧帧，下次绘制按当前内容重取样。 */
    internal fun invalidateBackdropFrame() {
        if (!mBackdropEnabled || mBackdropRoot == null || mBackdropSource == null) {
            mBackdropFrameValid = false
            mBackdropDirty = false
            mBackdropScrollHash = Int.MIN_VALUE
            mBackdropSourceRevoked = false
            return
        }
        mBackdropFrameValid = false
        mBackdropDirty = true
        mBackdropScrollHash = computeBackdropScrollHash()
        mBackdropSourceRevoked = false
        mBackdropObservedAlpha = mBackdropSource?.alpha ?: 1f
        mBackdropContentSignature = computeBackdropContentSignature()
        invalidate()
    }

    /** 仅当受跟踪的源内容/分页滚动位置或尺寸变化时消费并返回 true。 */
    internal fun consumeBackdropScrollChange(): Boolean {
        if (!mBackdropEnabled || mBackdropTracked.isEmpty()) {
            return false
        }
        val scrollHash = computeBackdropScrollHash()
        if (scrollHash == mBackdropScrollHash) {
            return false
        }
        mBackdropScrollHash = scrollHash
        return true
    }

    /** 安全穿底未生效/源失效：撤销模糊帧并安全退回实色底，保留位图以便复用。 */
    internal fun clearBackdrop() {
        val had = mBackdropEnabled || mBackdropFrameValid || mBackdropDirty
        mBackdropEnabled = false
        mBackdropDirty = false
        mBackdropFrameValid = false
        mBackdropSourceRevoked = false
        detachBackdropDrawListener()
        mBackdropRoot = null
        mBackdropSource = null
        mBackdropExcluded = null
        mBackdropTracked.clear()
        mBackdropScrollHash = Int.MIN_VALUE
        mBackdropObservedAlpha = 1f
        mBackdropContentSignature = 0
        mBackdropCanvas?.clearHardwareCopies()
        val bitmap = mBackdropBitmap
        if (bitmap != null && !bitmap.isRecycled) {
            bitmap.eraseColor(Color.TRANSPARENT)
        }
        if (had) {
            invalidate()
        }
    }

    /** 卸载/切换/销毁：撤销帧并释放取样位图、画布与路径缓存。 */
    internal fun releaseBackdrop() {
        clearBackdrop()
        mBackdropCanvas = null
        val bitmap = mBackdropBitmap
        mBackdropBitmap = null
        if (bitmap != null && !bitmap.isRecycled) {
            bitmap.recycle()
        }
        mBlurPixels = null
        mBlurTemp = null
        mBackdropCaptureCount = 0
        mBackdropRequestCount = 0
        mCaptureSourceAlpha = 1f
        mBackdropObservedAlpha = 1f
        mBackdropContentSignature = 0
        mBackdropSourceRevoked = false
        mOffsetMethodCache.clear()
        mOffsetMethodMiss.clear()
        mCapsulePath.reset()
        mCapsulePathW = -1
        mCapsulePathH = -1
        mCaptureLeft = 0
        mCaptureTop = 0
        mCaptureScaleX = 1f
        mCaptureScaleY = 1f
        mCaptureWidth = 0
        mCaptureHeight = 0
        mCaptureBaseLeft = 0f
        mCaptureBaseTop = 0f
    }

    private fun ensureBackdropDrawListener(source: View) {
        if (mBackdropListenerSource === source
            && mBackdropListenerObserver?.isAlive == true
        ) {
            return
        }
        detachBackdropDrawListener()
        if (!source.isAttachedToWindow) {
            return
        }
        try {
            val observer = source.viewTreeObserver
            if (observer.isAlive) {
                observer.addOnPreDrawListener(mBackdropPreDrawListener)
                mBackdropListenerSource = source
                mBackdropListenerObserver = observer
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("os3 backdrop pre-draw listener attach failed", t)
        }
    }

    private fun detachBackdropDrawListener() {
        val observer = mBackdropListenerObserver
        mBackdropListenerSource = null
        mBackdropListenerObserver = null
        if (observer == null) {
            return
        }
        try {
            if (observer.isAlive) {
                observer.removeOnPreDrawListener(mBackdropPreDrawListener)
            }
        } catch (ignored: Throwable) {
        }
    }

    private fun onBackdropPreDraw() {
        if (!mBackdropEnabled) {
            return
        }
        val source = mBackdropSource ?: return
        val root = mBackdropRoot ?: return
        if (!isBackdropSourceUsable(source, root)) {
            revokeBackdropForInvalidSource()
            return
        }
        if (mBackdropSourceRevoked) {
            mBackdropSourceRevoked = false
            markBackdropContentDirty()
            return
        }
        if (mBackdropDirty) {
            return
        }
        val alpha = source.alpha
        val signature = computeBackdropContentSignature()
        if (signature != mBackdropContentSignature
            || abs(alpha - mBackdropObservedAlpha) > 0.001f
            || source.isDirty()
        ) {
            mBackdropObservedAlpha = alpha
            markBackdropContentDirty()
        }
    }

    private fun revokeBackdropForInvalidSource() {
        val changed = !mBackdropSourceRevoked || mBackdropFrameValid || mBackdropDirty
        mBackdropSourceRevoked = true
        mBackdropFrameValid = false
        mBackdropDirty = false
        if (changed) {
            invalidate()
        }
    }

    private fun markBackdropContentDirty() {
        if (!mBackdropEnabled) {
            return
        }
        mBackdropFrameValid = false
        mBackdropDirty = true
        mBackdropScrollHash = computeBackdropScrollHash()
        mBackdropObservedAlpha = mBackdropSource?.alpha ?: 1f
        mBackdropContentSignature = computeBackdropContentSignature()
        mBackdropRequestCount += 1
        // 仅在预绘制阶段同步标脏栏的显示列表，使源变化在当帧生效而不延迟一帧。
        invalidate()
    }

    private fun isBackdropSourceUsable(view: View, root: ViewGroup): Boolean {
        return view.visibility == View.VISIBLE
                && view.alpha > 0f
                && view.width > 0
                && view.height > 0
                && view.parent === root
                && view.isAttachedToWindow
                && root.isAttachedToWindow
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!mBackdropEnabled) {
            mBackdropFrameValid = false
            return
        }
        val source = mBackdropSource
        val root = mBackdropRoot
        if (source == null || root == null
            || !isBackdropSourceUsable(source, root)
        ) {
            mBackdropFrameValid = false
            mBackdropDirty = false
            mBackdropSourceRevoked = true
            return
        }
        if (mBackdropSourceRevoked) {
            mBackdropSourceRevoked = false
            mBackdropFrameValid = false
            mBackdropDirty = true
            mBackdropScrollHash = computeBackdropScrollHash()
            mBackdropObservedAlpha = source.alpha
        }
        val signature = computeBackdropContentSignature()
        if (mBackdropFrameValid
            && (signature != mBackdropContentSignature
                || abs(source.alpha - mCaptureSourceAlpha) > 0.001f)
        ) {
            mBackdropFrameValid = false
            mBackdropDirty = true
            mBackdropScrollHash = computeBackdropScrollHash()
            mBackdropContentSignature = signature
        }
        if (mBackdropTracked.isNotEmpty()) {
            val scrollHash = computeBackdropScrollHash()
            if (scrollHash != mBackdropScrollHash) {
                mBackdropScrollHash = scrollHash
                mBackdropFrameValid = false
                mBackdropDirty = true
            }
        }
        if (mBackdropDirty) {
            mBackdropDirty = false
            mBackdropFrameValid = false
            val captured = try {
                captureBackdrop()
            } catch (t: Throwable) {
                LiquidGlassLog.logErr("os3 backdrop capture failed", t)
                false
            }
            if (!captured) {
                mBackdropFrameValid = false
                val failed = mBackdropBitmap
                if (failed != null && !failed.isRecycled) {
                    failed.eraseColor(Color.TRANSPARENT)
                }
            }
        }
        if (mBackdropFrameValid) {
            drawBackdrop(canvas)
        }
    }

    private fun captureBackdrop(): Boolean {
        val root = mBackdropRoot ?: return false
        val source = mBackdropSource ?: return false
        if (!mBackdropEnabled || source === root) {
            return false
        }
        if (source.parent !== root || isAncestorOf(source, this)) {
            return false
        }
        val density = resources.displayMetrics.density
        if (!Os3BackdropGeometry.blurAllowed(translationX, translationY, density)) {
            return false
        }
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || root.width <= 0 || root.height <= 0) {
            return false
        }
        if (!isBackdropSourceUsable(source, root)) {
            return false
        }
        val sourceAlpha = source.alpha
        val sourceOrigin = offsetInRoot(source, root) ?: return false
        val barOrigin = offsetInRoot(this, root) ?: return false
        val baseLeft = barOrigin[0] - translationX
        val baseTop = barOrigin[1] - translationY
        val rect = Os3BackdropGeometry.captureRect(
            baseLeft, baseTop, w, h, density)
        val left = rect[0]
        val top = rect[1]
        val right = rect[2]
        val bottom = rect[3]
        val rootWidth = right - left
        val rootHeight = bottom - top
        if (rootWidth <= 0 || rootHeight <= 0) {
            return false
        }
        val bw = Os3BackdropGeometry.sampleWidth(rootWidth)
        val bh = Os3BackdropGeometry.sampleHeight(rootHeight)
        val scaleX = bw.toFloat() / rootWidth.toFloat()
        val scaleY = bh.toFloat() / rootHeight.toFloat()
        if (scaleX <= 0f || scaleY <= 0f) {
            return false
        }
        val bitmap = ensureBackdropBitmap(bw, bh) ?: return false
        val bitmapCanvas = mBackdropCanvas ?: return false
        bitmap.eraseColor(Color.TRANSPARENT)
        val save = bitmapCanvas.save()
        var layerSave = -1
        val excluded = mBackdropExcluded
        val excludedRect = if (excluded != null && excluded !== source
            && excluded.visibility == View.VISIBLE
            && excluded.alpha > 0f
            && excluded.width > 0 && excluded.height > 0
            && isDescendantOf(excluded, source)
        ) {
            boundsInSource(excluded, source)
        } else {
            null
        }
        try {
            bitmapCanvas.clipRect(0, 0, bw, bh)
            if (sourceAlpha < 0.999f) {
                val alphaInt = (sourceAlpha.coerceIn(0f, 1f) * 255f).roundToInt()
                layerSave = bitmapCanvas.saveLayerAlpha(
                    0f, 0f, bw.toFloat(), bh.toFloat(), alphaInt)
            }
            bitmapCanvas.scale(scaleX, scaleY)
            bitmapCanvas.translate(
                sourceOrigin[0] - left, sourceOrigin[1] - top)
            if (excludedRect != null) {
                bitmapCanvas.clipOutRect(
                    excludedRect[0],
                    excludedRect[1],
                    excludedRect[2],
                    excludedRect[3]
                )
            }
            bitmapCanvas.beginFrame()
            source.draw(bitmapCanvas)
        } finally {
            if (layerSave >= 0) {
                bitmapCanvas.restoreToCount(layerSave)
            }
            bitmapCanvas.restoreToCount(save)
        }
        val radius = min(
            Os3BackdropGeometry.blurRadiusPx(density),
            max(1, min(bw, bh) / 2)
        )
        val pixelCount = bw * bh
        var pixels = mBlurPixels
        if (pixels == null || pixels.size < pixelCount) {
            pixels = IntArray(pixelCount)
            mBlurPixels = pixels
        }
        var temp = mBlurTemp
        if (temp == null || temp.size < pixelCount) {
            temp = IntArray(pixelCount)
            mBlurTemp = temp
        }
        if (excludedRect != null) {
            val bx0 = floor(
                (excludedRect[0] + sourceOrigin[0] - left) * scaleX
            ).toInt().coerceIn(0, bw)
            val by0 = floor(
                (excludedRect[1] + sourceOrigin[1] - top) * scaleY
            ).toInt().coerceIn(0, bh)
            val bx1 = ceil(
                (excludedRect[2] + sourceOrigin[0] - left) * scaleX
            ).toInt().coerceIn(bx0, bw)
            val by1 = ceil(
                (excludedRect[3] + sourceOrigin[1] - top) * scaleY
            ).toInt().coerceIn(by0, bh)
            fillExcludedRegion(bitmap, bw, bh, bx0, by0, bx1, by1, pixels)
        }
        StackBlur.blur(bitmap, radius, pixels, temp)
        mCaptureLeft = left
        mCaptureTop = top
        mCaptureScaleX = scaleX
        mCaptureScaleY = scaleY
        mCaptureWidth = w
        mCaptureHeight = h
        mCaptureBaseLeft = baseLeft
        mCaptureBaseTop = baseTop
        mCaptureSourceAlpha = sourceAlpha
        mBackdropObservedAlpha = sourceAlpha
        mBackdropSourceRevoked = false
        mBackdropScrollHash = computeBackdropScrollHash()
        mBackdropContentSignature = computeBackdropContentSignature()
        mBackdropCaptureCount += 1
        mBackdropFrameValid = true
        return true
    }

    /**
     * 视频等排除区域裁切后，用紧邻区域的页面像素做边缘延展替代，避免在胶囊内留下
     * 透明孔洞而把下方真实页面内容整块挖掉；无可用邻域时保留透明并回退底色。
     */
    private fun fillExcludedRegion(
        bitmap: Bitmap,
        width: Int,
        height: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        pixels: IntArray
    ) {
        if (left >= right || top >= bottom) {
            return
        }
        val hasLeft = left > 0
        val hasRight = right < width
        val hasTop = top > 0
        val hasBottom = bottom < height
        if (!hasLeft && !hasRight && !hasTop && !hasBottom) {
            return
        }
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val leftColumn = left - 1
        val rightColumn = right
        val topRow = (top - 1) * width
        val bottomRow = bottom * width
        for (y in top until bottom) {
            val row = y * width
            for (x in left until right) {
                pixels[row + x] = when {
                    hasLeft -> pixels[row + leftColumn]
                    hasRight -> pixels[row + rightColumn]
                    hasTop -> pixels[topRow + x]
                    else -> pixels[bottomRow + x]
                }
            }
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    private fun computeBackdropContentSignature(): Int {
        val source = mBackdropSource ?: return 0
        var hash = 17
        hash = hash * 31 + computeBackdropScrollHash()
        hash = hash * 31 + source.width
        hash = hash * 31 + source.height
        hash = hash * 31 + source.left
        hash = hash * 31 + source.top
        hash = hash * 31 + java.lang.Float.floatToIntBits(source.translationX)
        hash = hash * 31 + java.lang.Float.floatToIntBits(source.translationY)
        hash = hash * 31 + java.lang.Float.floatToIntBits(source.alpha)
        val excluded = mBackdropExcluded
        if (excluded != null && excluded !== source
            && isDescendantOf(excluded, source)
        ) {
            var node: View? = excluded
            while (node != null && node !== source) {
                hash = hash * 31 + node.left
                hash = hash * 31 + node.top
                hash = hash * 31 + node.width
                hash = hash * 31 + node.height
                hash = hash * 31
                        + java.lang.Float.floatToIntBits(node.translationX)
                hash = hash * 31
                        + java.lang.Float.floatToIntBits(node.translationY)
                hash = hash * 31 + java.lang.Float.floatToIntBits(node.scaleX)
                hash = hash * 31 + java.lang.Float.floatToIntBits(node.scaleY)
                hash = hash * 31 + java.lang.Float.floatToIntBits(node.rotation)
                hash = hash * 31 + java.lang.Float.floatToIntBits(node.pivotX)
                hash = hash * 31 + java.lang.Float.floatToIntBits(node.pivotY)
                hash = hash * 31 + node.visibility
                hash = hash * 31 + java.lang.Float.floatToIntBits(node.alpha)
                node = node.parent as? View
            }
        }
        return hash
    }

    private fun computeBackdropScrollHash(): Int {
        var hash = 17
        for (i in 0 until mBackdropTracked.size) {
            val view = mBackdropTracked[i]
            hash = hash * 31 + view.scrollX
            hash = hash * 31 + view.scrollY
            hash = hash * 31 + verticalScrollOffset(view)
            hash = hash * 31 + view.width
            hash = hash * 31 + view.height
        }
        return hash
    }

    /**
     * RecyclerView 等内容不依赖 View.scrollY，而是通过公开的
     * computeVerticalScrollOffset() 暴露滚动偏移；缓存方法查找避免每帧反射。
     */
    private fun verticalScrollOffset(view: View): Int {
        val type = view.javaClass
        if (mOffsetMethodMiss.contains(type)) {
            return 0
        }
        val cached = mOffsetMethodCache[type]
        val method = if (cached != null) {
            cached
        } else {
            val found = try {
                val candidate = type.getMethod("computeVerticalScrollOffset")
                if (candidate.parameterTypes.isEmpty()) {
                    candidate.isAccessible = true
                    candidate
                } else {
                    null
                }
            } catch (t: Throwable) {
                null
            }
            if (found == null) {
                mOffsetMethodMiss.add(type)
                return 0
            }
            mOffsetMethodCache[type] = found
            found
        }
        return try {
            (method.invoke(view) as? Int) ?: 0
        } catch (t: Throwable) {
            mOffsetMethodCache.remove(type)
            mOffsetMethodMiss.add(type)
            0
        }
    }

    private fun ensureBackdropBitmap(w: Int, h: Int): Bitmap? {
        val current = mBackdropBitmap
        if (current != null && !current.isRecycled
            && current.width == w && current.height == h
        ) {
            if (mBackdropCanvas == null) {
                mBackdropCanvas = Os3BackdropCanvas(current)
            }
            return current
        }
        val next = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("os3 backdrop bitmap create failed", t)
            return null
        }
        mBackdropBitmap = next
        mBackdropCanvas = Os3BackdropCanvas(next)
        if (current != null && !current.isRecycled) {
            current.recycle()
        }
        return next
    }

    private fun drawBackdrop(canvas: Canvas) {
        val bitmap = mBackdropBitmap
        if (bitmap == null || bitmap.isRecycled
            || width != mCaptureWidth || height != mCaptureHeight
        ) {
            mBackdropFrameValid = false
            return
        }
        val density = resources.displayMetrics.density
        if (!Os3BackdropGeometry.blurAllowed(translationX, translationY, density)) {
            mBackdropFrameValid = false
            return
        }
        val save = canvas.save()
        val path = capsulePath()
        canvas.clipPath(path)
        canvas.translate(
            Os3BackdropGeometry.drawTranslateX(
                mCaptureLeft, mCaptureBaseLeft, translationX),
            Os3BackdropGeometry.drawTranslateY(
                mCaptureTop, mCaptureBaseTop, translationY)
        )
        canvas.scale(1f / mCaptureScaleX, 1f / mCaptureScaleY)
        canvas.drawBitmap(bitmap, 0f, 0f, mBackdropPaint)
        canvas.restoreToCount(save)
        mBackdropTintPaint.color = mBackdropTintColor
        canvas.drawPath(path, mBackdropTintPaint)
    }

    private fun capsulePath(): Path {
        if (mCapsulePathW != width || mCapsulePathH != height) {
            mCapsulePath.reset()
            val r = min(width, height) / 2f
            mCapsulePath.addRoundRect(
                0f, 0f, width.toFloat(), height.toFloat(),
                r, r, Path.Direction.CW)
            mCapsulePathW = width
            mCapsulePathH = height
        }
        return mCapsulePath
    }

    /**
     * 沿完整祖先链把 view 的本地边界换算到 source 的本地坐标系（与 source.draw 软件
     * 绘制 Canvas 坐标一致），逐级应用每层祖先的 pivot/scale/rotation/translation
     * 与左右上偏移及父滚动。
     */
    private fun boundsInSource(view: View, source: View): FloatArray? {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f) {
            return null
        }
        val xs = floatArrayOf(0f, w, 0f, w)
        val ys = floatArrayOf(0f, 0f, h, h)
        var node: View = view
        while (true) {
            val parent = node.parent as? View ?: return null
            val px = node.pivotX
            val py = node.pivotY
            val sx = node.scaleX
            val sy = node.scaleY
            val rotation = node.rotation
            val rad = Math.toRadians(rotation.toDouble())
            val cosR = Math.cos(rad).toFloat()
            val sinR = Math.sin(rad).toFloat()
            val offsetX = node.left + node.translationX - parent.scrollX
            val offsetY = node.top + node.translationY - parent.scrollY
            for (i in 0..3) {
                val dx = (xs[i] - px) * sx
                val dy = (ys[i] - py) * sy
                val rx = if (rotation != 0f) dx * cosR - dy * sinR else dx
                val ry = if (rotation != 0f) dx * sinR + dy * cosR else dy
                xs[i] = px + rx + offsetX
                ys[i] = py + ry + offsetY
            }
            if (parent === source) {
                break
            }
            node = parent
        }
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0..3) {
            if (xs[i] < minX) minX = xs[i]
            if (xs[i] > maxX) maxX = xs[i]
            if (ys[i] < minY) minY = ys[i]
            if (ys[i] > maxY) maxY = ys[i]
        }
        return floatArrayOf(minX, minY, maxX, maxY)
    }

    private fun backdropTintColor(container: Int): Int {
        val alpha = ((container ushr 24) * Os3BackdropGeometry.TINT_ALPHA)
            .roundToInt().coerceIn(0, 255)
        return (container and 0x00FFFFFF) or (alpha shl 24)
    }

    private fun offsetInRoot(view: View, root: ViewGroup): FloatArray? {
        var x = 0f
        var y = 0f
        var cursor: View? = view
        while (true) {
            val node = cursor ?: return null
            if (node === root) {
                return floatArrayOf(x, y)
            }
            val parent = node.parent
            if (parent !is View) {
                return null
            }
            x += node.left + node.translationX - parent.scrollX
            y += node.top + node.translationY - parent.scrollY
            if (parent === root) {
                return floatArrayOf(x, y)
            }
            cursor = parent
        }
    }

    private fun isAncestorOf(ancestor: View, view: View): Boolean {
        var cursor: View? = view
        while (cursor != null) {
            val node = cursor
            if (node === ancestor) {
                return true
            }
            val parent = node.parent
            cursor = if (parent is View) parent else null
        }
        return false
    }

    private fun isDescendantOf(view: View, ancestor: View): Boolean =
        view !== ancestor && isAncestorOf(ancestor, view)

    override fun dispatchDraw(canvas: Canvas) {
        if (mHolders.isNotEmpty() && mIndicatorBoundsReady) {
            mIndicatorPaint.color = mColors.indicatorColor
            val save = canvas.save()
            val centerX = mIndicatorRect.centerX()
            val centerY = mIndicatorRect.centerY()
            canvas.scale(
                Os3Motion.stretchScaleX(mDragStretch),
                Os3Motion.stretchScaleY(mDragStretch),
                centerX,
                centerY
            )
            val radius = min(mIndicatorRect.width(), mIndicatorRect.height()) / 2f
            canvas.drawRoundRect(mIndicatorRect, radius, radius, mIndicatorPaint)
            canvas.restoreToCount(save)
        }
        super.dispatchDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        releaseBackdrop()
        cancelInteraction()
        mTouchSequenceActive = false
        mInDragRelease = false
        snapIndicatorToIndex(mSelected)
        for (holder in mHolders) {
            holder.view.animate().cancel()
            holder.view.scaleX = 1f
            holder.view.scaleY = 1f
        }
        super.onDetachedFromWindow()
    }

    private companion object {
        const val PRESSED_SCALE = 1.2f
        const val PRESS_DURATION_MS = 120L
        const val RELEASE_DURATION_MS = 180L
        const val HORIZONTAL_DRAG_RATIO = 1.2f
        const val SPRING_DRIVER_MS = 10_000L
    }
}
