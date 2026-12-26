@file:Suppress("INVISIBLE_MEMBER", "DEPRECATION")

package com.better.heybox.liquidglass

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.min
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.RelativeLayout
import android.widget.Space
import android.widget.TextView
import com.better.heybox.App
import com.better.heybox.GlassProvider
import com.better.heybox.HeyboxPrefs
import com.better.heybox.ThemeUtils
import com.better.heybox.hooks.BottomTabHook
import com.better.heybox.liquidglass.os3.Os3FloatingBar
import com.better.heybox.liquidglass.os3.Os3FloatingMetrics
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassTabBar
import com.example.liquidglass.LiquidGlassView
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

object LiquidGlassInstaller {

    private const val ID_ROOT = "vg_main_root"
    private const val ID_BAR = "rg_main"
    private const val ID_TIPS = "vg_tips"
    private const val ID_MID_TAB = "vg_mid_tab"
    private const val ID_CONTENT = "fl_container"
    private const val ID_VIDEO_FULL = "vg_fullscreen_video_container"

    private fun currentBottomBarMode(context: Context): BottomBarMode =
        GlassConfig.resolveBottomBarMode(context)

    @JvmStatic
    fun isGlassEnabled(activity: Activity): Boolean =
        currentBottomBarMode(activity) != BottomBarMode.CLASSIC

    @JvmStatic
    fun isLiquidGlassEnabled(context: Context): Boolean =
        currentBottomBarMode(context) == BottomBarMode.LIQUID_GLASS

    @JvmStatic
    fun isMiuixEnabled(context: Context): Boolean =
        currentBottomBarMode(context).isMiuix

    private fun prefersExternalLiquidGlass(context: Context): Boolean {
        return !isMiuixEnabled(context)
                && GlassProvider.prefersHbmod(context)
    }

    private fun yieldToExternalProvider(activity: Activity): Boolean {
        val restored = uninstallGlass(activity, allowSnapshotRoot = true)
        if (!restored) {
            LiquidGlassLog.log(Log.WARN,
                "restore own glass failed before yielding to external provider")
        }
        WindowImmersiveController.restore(activity)
        return restored
    }

    private fun yieldIfExternalProvider(
        activity: Activity,
        requestId: Long? = null,
        previousMain: Activity? = null
    ): Boolean {
        if (!prefersExternalLiquidGlass(activity)) {
            return false
        }
        if (yieldToExternalProvider(activity)) {
            if (requestId != null) {
                commitMainHandoff(activity, requestId, previousMain)
            }
        } else if (requestId != null) {
            cancelCandidateHandoff(activity, requestId)
        }
        return true
    }

    @JvmStatic
    fun applyGlassStyle(activity: Activity) {
        try {
            val main = mainActivity() ?: activity
            GlassConfig.load(main)
            if (yieldIfExternalProvider(main)) {
                return
            }
            if (!isGlassEnabled(main)) {
                return
            }
            if (!uninstallGlass(main)) {
                return
            }
            scheduleInstall(main)
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("apply glass style failed", t)
        }
    }

    @JvmStatic
    fun isGlassBarActive(): Boolean {
        try {
            val bar: View? = sTabBarRef.get()
            return bar != null && bar.isAttachedToWindow()
        } catch (t: Throwable) {
            return false
        }
    }

    private fun readPublishHidden(context: Context): Boolean {
        try {
            HeyboxPrefs.init(context)
            return HeyboxPrefs.getBoolean(
                App.KEY_HIDE_ADD, false)
        } catch (ignored: Throwable) {
            return false
        }
    }

    @JvmStatic
    fun applyImmersive(activity: Activity) {
        try {
            GlassConfig.load(activity)
            WindowImmersiveController.apply(activity)
        } catch (ignored: Throwable) {
        }
    }

    @Volatile
    private var sMainRef: WeakReference<Activity>? = null

    @Volatile
    private var sCandidateMainRef: WeakReference<Activity>? = null

    @Volatile
    private var sCandidateRequestId: Long = 0L

    @Volatile
    private var sRequestSeq: Long = 0L

    private fun mainActivity(): Activity? {
        val ref = sMainRef
        val main = ref?.get()
        return if (main != null && !main.isFinishing() && !main.isDestroyed()) main else null
    }

    @JvmStatic
    fun applyGlassEnabled(activity: Activity) {
        try {
            if (yieldIfExternalProvider(mainActivity() ?: activity)) {
                return
            }
            val main = mainActivity()
            if (main == null) {
                return
            }
            val root = findViewByName<ViewGroup>(main, ID_ROOT)
            if (root != null && !prepareGlassRoot(root)) {
                LiquidGlassLog.log(Log.WARN,
                    "pending glass restore failed, skip mode switch")
                return
            }
            if (isGlassEnabled(activity)) {
                scheduleInstall(main)
            } else {
                if (!uninstallGlass(main)) {
                    LiquidGlassLog.log(Log.WARN,
                        "uninstall glass failed, skip classic immersive")
                    return
                }
                applyImmersive(main)
                applyClassicImmersive(main)
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("apply glass enabled failed", t)
        }
    }

    private fun isForeignGlassRoot(root: ViewGroup): Boolean {
        return root.findViewWithTag<View>(LiquidGlassHostLayout.GLASS_TAG) != null
                && sSnapshot?.root !== root
    }

    private fun isCrossRootSnapshot(root: ViewGroup): Boolean {
        val snap = sSnapshot
        return snap != null && snap.root !== root
    }

    private fun isTargetBarInRoot(activity: Activity, root: ViewGroup): Boolean {
        val bar = findViewByName<ViewGroup>(activity, ID_BAR)
        return bar != null && bar.getParent() === root
    }

    private fun isGlassCrossRootTarget(activity: Activity, root: ViewGroup): Boolean {
        if (root !is RelativeLayout) {
            return false
        }
        val bar = findViewByName<ViewGroup>(activity, ID_BAR)
        return bar != null && bar.getParent() === root
                && bar.getLayoutParams() is RelativeLayout.LayoutParams
    }

    private fun isCurrentCandidate(activity: Activity, requestId: Long): Boolean {
        return sCandidateRequestId == requestId
                && sCandidateMainRef?.get() === activity
    }

    private fun cancelCandidateHandoff(activity: Activity, requestId: Long) {
        if (!isCurrentCandidate(activity, requestId)) {
            return
        }
        sCandidateMainRef = null
        sCandidateRequestId = 0L
        if (sMainRef?.get() !== activity) {
            WindowImmersiveController.restore(activity)
        }
    }

    private fun commitMainHandoff(
        activity: Activity,
        requestId: Long,
        previousMain: Activity?
    ) {
        if (!isCurrentCandidate(activity, requestId)) {
            return
        }
        sMainRef = WeakReference(activity)
        sCandidateMainRef = null
        sCandidateRequestId = 0L
        releaseUnmanagedPreviousWindow(previousMain, activity)
    }

    private fun releaseUnmanagedPreviousWindow(previous: Activity?, activity: Activity) {
        if (previous == null || previous === activity) {
            return
        }
        if (sSnapshot?.activity === previous) {
            return
        }
        val classicOwner = sClassicOwnerRef?.get()
        if (sClassicImmersive && classicOwner === previous) {
            return
        }
        if (previous.isDestroyed) {
            WindowImmersiveController.forget(previous)
        } else {
            WindowImmersiveController.restore(previous)
        }
    }

    @JvmStatic
    fun scheduleInstall(activity: Activity) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return
        }
        val initialRoot = findViewByName<ViewGroup>(activity, ID_ROOT)
        if (initialRoot != null && isForeignGlassRoot(initialRoot)) {
            LiquidGlassLog.log(Log.WARN, "scheduleInstall skipped: foreign glass root")
            return
        }
        val previousMain = sMainRef?.get()
        val previousCandidate = sCandidateMainRef?.get()
        if (previousCandidate != null && previousCandidate !== previousMain) {
            WindowImmersiveController.restore(previousCandidate)
        }
        sRequestSeq += 1L
        val requestId = sRequestSeq
        sCandidateMainRef = WeakReference(activity)
        sCandidateRequestId = requestId
        discardDestroyedSnapshot()
        if (yieldIfExternalProvider(activity, requestId, previousMain)) {
            return
        }
        val decor = activity.getWindow().getDecorView()
        decor.post {
            try {
                if (!isCurrentCandidate(activity, requestId)) {
                    return@post
                }
                if (activity.isFinishing() || activity.isDestroyed()) {
                    cancelCandidateHandoff(activity, requestId)
                    return@post
                }
                if (yieldIfExternalProvider(activity, requestId, previousMain)) {
                    return@post
                }
                val root = findViewByName<ViewGroup>(activity, ID_ROOT)
                if (root != null && isForeignGlassRoot(root)) {
                    LiquidGlassLog.log(Log.WARN,
                        "scheduleInstall skipped: foreign glass root")
                    cancelCandidateHandoff(activity, requestId)
                    return@post
                }
                if (!isGlassEnabled(activity)) {
                    if (root != null && isCrossRootSnapshot(root)
                        && !isTargetBarInRoot(activity, root)
                    ) {
                        LiquidGlassLog.log(Log.WARN,
                            "cross-root classic skipped: target bar unavailable for root")
                        cancelCandidateHandoff(activity, requestId)
                        return@post
                    }
                    if (root != null && !prepareGlassRoot(root)) {
                        LiquidGlassLog.log(Log.WARN,
                            "pending glass restore failed, skip classic immersive")
                        cancelCandidateHandoff(activity, requestId)
                        return@post
                    }
                    applyImmersive(activity)
                    applyClassicImmersive(activity,
                        HandoffContext(previousMain, requestId))
                    return@post
                }
                applyImmersive(activity)
                if (root == null) {
                    LiquidGlassLog.log(Log.WARN,
                        "root view " + ID_ROOT + " not found, retry in 200ms")
                    val gen = sSyncGen
                    decor.postDelayed({
                        if (!isCurrentCandidate(activity, requestId)) {
                            return@postDelayed
                        }
                        if (activity.isFinishing() || activity.isDestroyed()) {
                            cancelCandidateHandoff(activity, requestId)
                            return@postDelayed
                        }
                        if (yieldIfExternalProvider(activity, requestId, previousMain)) {
                            return@postDelayed
                        }
                        if (gen == sSyncGen && isGlassEnabled(activity)) {
                            val r = findViewByName<ViewGroup>(activity, ID_ROOT)
                            if (r != null && !isForeignGlassRoot(r)) {
                                if (install(activity, r)) {
                                    commitMainHandoff(activity, requestId, previousMain)
                                } else {
                                    cancelCandidateHandoff(activity, requestId)
                                }
                            } else {
                                cancelCandidateHandoff(activity, requestId)
                            }
                        } else {
                            cancelCandidateHandoff(activity, requestId)
                        }
                    }, 200L)
                    return@post
                }
                if (install(activity, root)) {
                    commitMainHandoff(activity, requestId, previousMain)
                } else {
                    cancelCandidateHandoff(activity, requestId)
                }
            } catch (t: Throwable) {
                LiquidGlassLog.logErr("scheduleInstall failed", t)
                cancelCandidateHandoff(activity, requestId)
            }
        }
    }

    private class ControlSnapshot(
        val view: View,
        val parent: ViewGroup,
        val index: Int,
        val lp: ViewGroup.LayoutParams?
    ) {
        val visibility = view.getVisibility()
        val translationX = view.getTranslationX()
        val translationY = view.getTranslationY()
        var modified = false

        fun restoreViewState() {
            view.setVisibility(visibility)
            view.setTranslationX(translationX)
            view.setTranslationY(translationY)
        }

        fun detachFrom(root: ViewGroup) {
            try {
                root.removeView(view)
            } finally {
                if (view.getParent() !== root) {
                    modified = true
                }
            }
        }
    }

    private class ContentSnapshot(
        val view: View,
        val aboveRule: Int
    ) {
        var ruleModified = false
        val insetStates: MutableMap<View, InsetState> = WeakHashMap()
    }

    private class InsetState(
        var hostBaselinePaddingBottom: Int,
        val originalClipToPadding: Boolean
    ) {
        var ownsPadding = false
        var lastWrittenPaddingBottom = -1
        var clipApplied = false
        var lastWrittenClipToPadding = originalClipToPadding
        var detachListener: View.OnAttachStateChangeListener? = null
    }

    private class BarSnapshot(
        val root: ViewGroup,
        val activity: Activity,
        val bar: ControlSnapshot,
        val tips: ControlSnapshot?,
        val midTab: ControlSnapshot?,
        val midChildVisibility: IntArray?
    ) {
        var barBackground: Drawable? = null
        var barPadLeft = 0
        var barPadTop = 0
        var barPadRight = 0
        var barPadBottom = 0

        var content: ContentSnapshot? = null

        var legacyShadow: View? = null
        var legacyShadowVisibility = View.VISIBLE

        var host: ViewGroup? = null
        var restoreFailed = false
        var videoFull: View? = null
    }

    private class RestoreTarget(
        val state: ControlSnapshot,
        val applyState: () -> Unit
    )

    @Volatile
    private var sSnapshot: BarSnapshot? = null

    @Volatile
    private var sSyncGen = 0

    private fun uninstallGlass(
        activity: Activity,
        allowSnapshotRoot: Boolean = false
    ): Boolean {
        try {
            discardDestroyedSnapshot()
            val root = findViewByName<ViewGroup>(activity, ID_ROOT)
            val snap = sSnapshot
            if (snap != null && (root === snap.root || allowSnapshotRoot)) {
                if (allowSnapshotRoot && root != null && root !== snap.root
                    && root.findViewWithTag<View>(LiquidGlassHostLayout.GLASS_TAG) != null
                ) {
                    LiquidGlassLog.log(Log.WARN,
                        "uninstall glass skipped: snapshot root mismatch")
                    return false
                }
                val pending = snap.restoreFailed
                if (!restoreOriginalLayout(snap)) {
                    LiquidGlassLog.log(Log.WARN,
                        "uninstall glass incomplete, restore snapshot retained")
                    return false
                }
                snap.root.requestLayout()
                restoreClassicImmersiveForUninstall(activity, allowSnapshotRoot)
                LiquidGlassLog.log(Log.INFO,
                    if (pending) "pending glass restore completed"
                    else "liquid glass uninstalled")
                return true
            }
            if (root == null) {
                restoreClassicImmersiveForUninstall(activity, allowSnapshotRoot)
                return true
            }
            if (root.findViewWithTag<View>(LiquidGlassHostLayout.GLASS_TAG) != null) {
                LiquidGlassLog.log(Log.WARN,
                    "uninstall glass skipped: snapshot root mismatch")
                return false
            }
            restoreClassicImmersiveForUninstall(activity, allowSnapshotRoot)
            return true
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("uninstall glass failed", t)
            return false
        }
    }

    /**
     * 进入某个根布局前统一处理已有快照：同根未完成恢复先补齐，
     * 切换根布局时先恢复旧根并作废旧监听/回调代次，失败则保留记录禁止覆盖。
     */
    private fun prepareGlassRoot(root: ViewGroup): Boolean {
        val snap = sSnapshot ?: return true
        if (snap.activity.isDestroyed) {
            discardDestroyedSnapshot()
            return true
        }
        if (snap.root === root && !snap.restoreFailed
            && snap.host?.getParent() === root
        ) {
            return true
        }
        return restoreOriginalLayout(snap)
    }

    /**
     * 旧 Activity 销毁后不再恢复其布局，只释放其监听与全局快照引用。
     * 在现有生命周期入口（onCreate/onResume/卸载）进入时确认并清理。
     */
    private fun discardDestroyedSnapshot() {
        val snap = sSnapshot
        if (snap != null && snap.activity.isDestroyed) {
            sSyncGen++
            cancelGlassAnimators()
            releaseGlassListeners(snap)
            discardContentInsets(snap.content)
            clearSnapshotGlobalRefs(snap)
            WindowImmersiveController.forget(snap.activity)
            InWindowTipWatcher.stop()
            resetGlassState()
            sSnapshot = null
            LiquidGlassLog.log(Log.INFO, "discarded glass snapshot of destroyed activity")
        }
        forgetDestroyedReferences()
    }

    private fun forgetDestroyedReferences() {
        val main = sMainRef?.get()
        if (main != null && main.isDestroyed) {
            WindowImmersiveController.forget(main)
            if (sMainRef?.get() === main) {
                sMainRef = null
            }
        }
        val candidate = sCandidateMainRef?.get()
        if (candidate != null && candidate.isDestroyed) {
            WindowImmersiveController.forget(candidate)
            if (sCandidateMainRef?.get() === candidate) {
                sCandidateMainRef = null
                sCandidateRequestId = 0L
            }
        }
        val classicOwner = sClassicOwnerRef?.get()
        if (classicOwner != null && classicOwner.isDestroyed) {
            WindowImmersiveController.forget(classicOwner)
            sClassicImmersive = false
            sClassicBarRef = null
            sClassicMidRef = null
            sClassicOwnerRef = null
        }
    }

    /**
     * 销毁的 Activity 无法再重试移除监听，清空与该快照对应的全局引用，
     * 避免释放失败后旧监听/包装器残留到下一次安装。
     */
    private fun clearSnapshotGlobalRefs(snap: BarSnapshot) {
        sWrappedListener = null
        sOriginalCheckedListener = null
        sMidPreDraw = null
        val searchRoot = sSearchVisibilityRoot.get()
        val decor = snap.activity.window?.decorView
        if (searchRoot == null || decor == null || searchRoot === decor) {
            sSearchVisibilityRoot.clear()
            sSearchVisibilityListener = null
        }
        if (sMainRef?.get() === snap.activity) {
            sMainRef = null
        }
    }

    private fun releaseGlassListeners(snap: BarSnapshot): Boolean {
        var ok = true
        try {
            if (!unwrapCheckedListener(snap.bar.view as ViewGroup)) {
                ok = false
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("release checked listener failed", t)
            ok = false
        }
        try {
            if (!removeMidPreDraw(snap.midTab?.view)) {
                ok = false
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("release mid tab listener failed", t)
            ok = false
        }
        try {
            removeSearchVisibilityListener()
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("release search listener failed", t)
            ok = false
        }
        return ok
    }

    /**
     * 仅还原本次安装确实改动过的控件：按原父容器与原索引重新挂载，并恢复原始
     * 可见性与位移。全部成功后清理快照；任一挂载/还原失败则保留快照并返回 false。
     */
    private fun restoreOriginalLayout(snap: BarSnapshot): Boolean {
        sSyncGen++
        cancelGlassAnimators()
        val barSnap = snap.bar
        val tipsSnap = snap.tips
        val midSnap = snap.midTab
        var ok = releaseGlassListeners(snap)
        val contentSnap = snap.content
        if (contentSnap != null) {
            if (contentSnap.ruleModified) {
                try {
                    val clp = contentSnap.view.getLayoutParams() as RelativeLayout.LayoutParams
                    if (clp.getRules()[RelativeLayout.ABOVE] != contentSnap.aboveRule) {
                        clp.getRules()[RelativeLayout.ABOVE] = contentSnap.aboveRule
                        contentSnap.view.setLayoutParams(clp)
                    }
                    contentSnap.ruleModified = false
                } catch (t: Throwable) {
                    LiquidGlassLog.logErr("restore content rule failed", t)
                    ok = false
                }
            }
            if (!restoreContentInsets(contentSnap)) {
                ok = false
            }
        }
        val legacyShadow = snap.legacyShadow
        if (legacyShadow != null) {
            try {
                legacyShadow.setVisibility(snap.legacyShadowVisibility)
                snap.legacyShadow = null
            } catch (t: Throwable) {
                LiquidGlassLog.logErr("restore legacy shadow failed", t)
                ok = false
            }
        }
        if (!removeFromParent(snap.host)) {
            ok = false
        } else {
            snap.host = null
        }
        val targets = ArrayList<RestoreTarget>(3)
        if (barSnap.modified) {
            targets.add(RestoreTarget(barSnap) {
                val bar = barSnap.view as ViewGroup
                bar.setBackground(snap.barBackground)
                bar.setPadding(snap.barPadLeft, snap.barPadTop,
                    snap.barPadRight, snap.barPadBottom)
                barSnap.restoreViewState()
            })
        }
        if (tipsSnap != null && tipsSnap.modified) {
            val state = tipsSnap
            targets.add(RestoreTarget(state) {
                state.restoreViewState()
            })
        }
        if (midSnap != null && midSnap.modified) {
            val state = midSnap
            targets.add(RestoreTarget(state) {
                val mid = state.view
                state.restoreViewState()
                val childVis = snap.midChildVisibility
                if (mid is ViewGroup && childVis != null) {
                    val count = Math.min(mid.getChildCount(), childVis.size)
                    for (i in 0 until count) {
                        mid.getChildAt(i).setVisibility(childVis[i])
                    }
                }
            })
        }
        targets.sortBy { it.state.index }
        var missingBefore = 0
        for (target in targets) {
            val state = target.state
            val index = state.index - missingBefore
            if (!restoreTarget(target, index)) {
                ok = false
                if (state.modified) {
                    missingBefore++
                }
            }
        }
        resetGlassState()
        if (!ok) {
            snap.restoreFailed = true
            return false
        }
        WindowImmersiveController.restore(snap.activity)
        sSnapshot = null
        return true
    }

    private fun restoreTarget(target: RestoreTarget, index: Int): Boolean {
        val state = target.state
        if (!removeFromParent(state.view)) {
            return false
        }
        return try {
            target.applyState()
            state.parent.addView(
                state.view, readdIndex(index, state.parent), state.lp)
            true
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("restore glass view failed", t)
            false
        } finally {
            if (state.view.getParent() === state.parent) {
                state.modified = false
            }
        }
    }

    private fun readdIndex(originalIndex: Int, root: ViewGroup): Int {
        return Math.max(0, Math.min(originalIndex, root.getChildCount()))
    }

    private fun removeFromParent(v: View?): Boolean {
        if (v == null) {
            return true
        }
        return try {
            val parent = v.getParent()
            if (parent is ViewGroup) {
                parent.removeView(v)
            }
            true
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("removeFromParent failed", t)
            false
        }
    }

    private fun cancelGlassAnimators() {
        sTabShiftAnimator?.cancel()
        sBarWidthAnimator?.cancel()
        sDropletSizeAnimator?.cancel()
        sCenterAnimator?.cancel()
    }

    private fun resetGlassState() {
        removeOs3InsetsSync()
        sTabBarActive = false
        sTabBarRef = EMPTY_BAR_REF
        sRadioBarRef = EMPTY_RADIO_REF
        sGlassCircleRef = null
        sContentViewRef = null
        sHostRef = null
        sCenterRefStatic?.translationX = 0f
        sCenterRefStatic = null
        sMidTabRef = EMPTY_MID_REF
        sPlusHidden = false
        sCircleMode = false
        sLastTabs = -1
        sStableTabs = -1
        sBuildSig = ""
        sAppliedOrder.clear()
        sOs3RecyclerGetManagerMethod.clear()
        sOs3RecyclerCanScrollMethod.clear()
        restoreHiddenSearchIcons()
        invalidateSearchIconCache()
        sSearchTabIndex = -1
        sSyncing = false
        sVisibleButtons.clear()
        sBasePadBottom = 0
        sInstallPadBottom = 0
        sNavPad = 0
        resetWidthAnimState()
    }

    private var sClassicBarHeight = -1
    private var sClassicBarPadBottom = -1
    private var sClassicMidMargin = -1
    private var sClassicBarRef: WeakReference<ViewGroup>? = null
    private var sClassicMidRef: WeakReference<View>? = null
    private var sClassicOwnerRef: WeakReference<Activity>? = null

    @Volatile
    private var sClassicImmersive = false

    private fun restoreActiveClassicImmersive() {
        if (!sClassicImmersive) {
            return
        }
        restoreClassicImmersive(sClassicBarRef?.get(), sClassicMidRef?.get())
    }

    private fun restoreClassicImmersiveForUninstall(
        activity: Activity,
        explicitHandoff: Boolean
    ): Boolean {
        if (!sClassicImmersive) {
            return false
        }
        val owner = sClassicOwnerRef?.get()
        val bar = sClassicBarRef?.get()
        if (!explicitHandoff) {
            val currentBar = findViewByName<ViewGroup>(activity, ID_BAR)
            if (owner !== activity || bar == null || currentBar !== bar) {
                return false
            }
            restoreClassicImmersive(bar, sClassicMidRef?.get())
            return true
        }
        restoreClassicImmersive(bar, sClassicMidRef?.get())
        if (owner != null && !owner.isDestroyed) {
            WindowImmersiveController.restore(owner)
        }
        return true
    }

    private fun restoreClassicImmersiveForInstall(
        activity: Activity,
        bar: ViewGroup,
        midTab: View?
    ) {
        if (!sClassicImmersive || sClassicOwnerRef?.get() !== activity) {
            return
        }
        if (sClassicBarRef?.get() === bar) {
            restoreClassicImmersive(bar, midTab)
        } else {
            restoreActiveClassicImmersive()
        }
    }

    private class HandoffContext(val previous: Activity?, val requestId: Long)

    private fun applyClassicImmersive(activity: Activity) {
        applyClassicImmersive(activity, null)
    }

    private fun applyClassicImmersive(activity: Activity, handoff: HandoffContext?) {
        try {
            if (yieldIfExternalProvider(activity, handoff?.requestId, handoff?.previous)) {
                return
            }
            val root = findViewByName<ViewGroup>(activity, ID_ROOT)
            val bar = findViewByName<ViewGroup>(activity, ID_BAR)
            if (root == null || bar == null || bar.getParent() !== root) {
                activity.getWindow().getDecorView().postDelayed({
                    if (handoff != null) {
                        if (!isCurrentCandidate(activity, handoff.requestId)) {
                            return@postDelayed
                        }
                    } else if (sMainRef?.get() !== activity) {
                        return@postDelayed
                    }
                    if (activity.isFinishing() || activity.isDestroyed()) {
                        if (handoff != null) {
                            cancelCandidateHandoff(activity, handoff.requestId)
                        }
                        return@postDelayed
                    }
                    if (yieldIfExternalProvider(activity, handoff?.requestId,
                            handoff?.previous)) {
                        return@postDelayed
                    }
                    if (handoff != null) {
                        val r = findViewByName<ViewGroup>(activity, ID_ROOT)
                        val b = findViewByName<ViewGroup>(activity, ID_BAR)
                        if (r == null || b == null || b.getParent() !== r
                            || isForeignGlassRoot(r)
                        ) {
                            if (r != null && isForeignGlassRoot(r)) {
                                LiquidGlassLog.log(Log.WARN,
                                    "classic retry skipped: foreign glass root")
                            }
                            cancelCandidateHandoff(activity, handoff.requestId)
                            return@postDelayed
                        }
                        applyClassicImmersive(activity, handoff)
                    } else if (sHostRef == null) {
                        applyClassicImmersive(activity)
                    }
                }, 200L)
                return
            }
            if (handoff != null && isForeignGlassRoot(root)) {
                LiquidGlassLog.log(Log.WARN,
                    "classic handoff skipped: foreign glass root")
                cancelCandidateHandoff(activity, handoff.requestId)
                return
            }
            val midTab = findViewByName<View>(activity, ID_MID_TAB)
            if (handoff != null && !prepareGlassRoot(root)) {
                LiquidGlassLog.log(Log.WARN,
                    "pending glass restore failed, skip classic handoff")
                cancelCandidateHandoff(activity, handoff.requestId)
                return
            }
            val currentOwner = sClassicOwnerRef?.get()
            if (sClassicImmersive && currentOwner !== activity) {
                restoreActiveClassicImmersive()
                if (currentOwner != null && !currentOwner.isDestroyed) {
                    WindowImmersiveController.restore(currentOwner)
                }
            }
            if (sClassicImmersive && sClassicBarRef?.get() !== bar) {
                restoreActiveClassicImmersive()
            }
            if (!GlassConfig.immersiveGestureNavigation) {
                restoreClassicImmersive(bar, midTab)
                if (handoff != null) {
                    commitMainHandoff(activity, handoff.requestId, handoff.previous)
                }
                return
            }
            val navPad = computeClassicNavPad(root)
            if (navPad <= 0) {
                restoreClassicImmersive(bar, midTab)
                if (handoff != null) {
                    commitMainHandoff(activity, handoff.requestId, handoff.previous)
                }
                return
            }
            if (!sClassicImmersive) {
                sClassicBarHeight = bar.getLayoutParams().height
                sClassicBarPadBottom = bar.getPaddingBottom()
                if (midTab != null) {
                    val mlp0 = midTab.getLayoutParams()
                    if (mlp0 is RelativeLayout.LayoutParams) {
                        sClassicMidMargin = mlp0.bottomMargin
                    }
                }
                sClassicBarRef = WeakReference(bar)
                sClassicMidRef = WeakReference<View>(midTab)
                sClassicOwnerRef = WeakReference(activity)
                sClassicImmersive = true
            }
            val lp = bar.getLayoutParams()
            if (sClassicBarHeight > 0) {
                lp.height = sClassicBarHeight + navPad
                bar.setLayoutParams(lp)
            }
            bar.setPadding(bar.getPaddingLeft(), bar.getPaddingTop(),
                bar.getPaddingRight(), sClassicBarPadBottom + navPad)
            if (midTab != null && sClassicMidMargin >= 0) {
                val mlp = midTab.getLayoutParams()
                if (mlp is RelativeLayout.LayoutParams) {
                    mlp.bottomMargin = sClassicMidMargin + navPad
                    midTab.setLayoutParams(mlp)
                }
            }
            bar.requestLayout()
            if (handoff != null) {
                commitMainHandoff(activity, handoff.requestId, handoff.previous)
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("classic immersive failed", t)
        }
    }

    private fun restoreClassicImmersive(bar: ViewGroup?, midTab: View?) {
        if (!sClassicImmersive) {
            return
        }
        try {
            if (bar != null) {
                if (sClassicBarHeight > 0) {
                    bar.getLayoutParams().height = sClassicBarHeight
                    bar.setLayoutParams(bar.getLayoutParams())
                }
                bar.setPadding(bar.getPaddingLeft(), bar.getPaddingTop(),
                    bar.getPaddingRight(), Math.max(sClassicBarPadBottom, 0))
            }
            if (midTab != null && sClassicMidMargin >= 0) {
                val mlp = midTab.getLayoutParams()
                if (mlp is RelativeLayout.LayoutParams) {
                    mlp.bottomMargin = sClassicMidMargin
                    midTab.setLayoutParams(mlp)
                }
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("restore classic immersive failed", t)
        }
        sClassicImmersive = false
        sClassicBarRef = null
        sClassicMidRef = null
        sClassicOwnerRef = null
    }

    private fun computeClassicNavPad(root: ViewGroup): Int {
        try {
            val wi = root.getRootWindowInsets()
            if (wi == null) {
                return 0
            }
            val nav = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                wi.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                wi.getSystemWindowInsetBottom()
            }
            if (nav <= 0) {
                return 0
            }
            val density = root.getResources().getDisplayMetrics().density
            return Math.min(nav.toFloat(), density * 56f).toInt()
        } catch (t: Throwable) {
            return 0
        }
    }

    private fun install(activity: Activity, root: ViewGroup): Boolean {
        if (isCrossRootSnapshot(root) && !isGlassCrossRootTarget(activity, root)) {
            LiquidGlassLog.log(Log.WARN,
                "cross-root install skipped: target bar/layout unavailable for root")
            return false
        }
        if (!prepareGlassRoot(root)) {
            LiquidGlassLog.log(Log.WARN,
                "pending glass restore failed, skip install")
            return false
        }
        if (root.findViewWithTag<View>(LiquidGlassHostLayout.GLASS_TAG) != null) {
            return true
        }
        val gen = sSyncGen
        val bar = findViewByName<ViewGroup>(activity, ID_BAR)
        if (bar == null || bar.getParent() !== root) {
            LiquidGlassLog.log(Log.WARN,
                "nav bar " + ID_BAR + " not found (bar=" + (bar != null) +
                        ", parentMatch=" +
                        (bar != null && bar.getParent() === root) + ")")
            return false
        }
        val rawTips = findViewByName<ViewGroup>(activity, ID_TIPS)
        val rawMidTab = findViewByName<View>(activity, ID_MID_TAB)
        val content = findViewByName<ViewGroup>(activity, ID_CONTENT)
        val videoFull = findViewByName<View>(activity, ID_VIDEO_FULL)

        restoreClassicImmersiveForInstall(activity, bar, rawMidTab)

        // 只接管直接位于根布局下的控件；嵌套在其它容器中的控件保持原位不动。
        val tips = if (rawTips != null && rawTips.getParent() === root) rawTips else null
        val midTab = if (rawMidTab != null && rawMidTab.getParent() === root) rawMidTab else null

        val tipsSnap = tips?.let {
            ControlSnapshot(it, root, root.indexOfChild(it), it.getLayoutParams())
        }
        val midSnap = midTab?.let {
            ControlSnapshot(it, root, root.indexOfChild(it), it.getLayoutParams())
        }
        var midChildVisibility: IntArray? = null
        if (midTab is ViewGroup) {
            val count = midTab.getChildCount()
            val vis = IntArray(count)
            for (i in 0 until count) {
                vis[i] = midTab.getChildAt(i).getVisibility()
            }
            midChildVisibility = vis
        }
        val snap = BarSnapshot(
            root,
            activity,
            ControlSnapshot(bar, root, root.indexOfChild(bar), bar.getLayoutParams()),
            tipsSnap,
            midSnap,
            midChildVisibility
        )
        snap.barBackground = bar.getBackground()
        snap.barPadLeft = bar.getPaddingLeft()
        snap.barPadTop = bar.getPaddingTop()
        snap.barPadRight = bar.getPaddingRight()
        snap.barPadBottom = bar.getPaddingBottom()
        val contentSnap = if (content != null && content.getParent() === root) {
            val clp = content.getLayoutParams()
            if (clp is RelativeLayout.LayoutParams) {
                ContentSnapshot(content, clp.getRules()[RelativeLayout.ABOVE])
            } else {
                null
            }
        } else {
            null
        }
        snap.content = contentSnap
        snap.videoFull = videoFull
        sSnapshot = snap

        try {
            val ctx = root.getContext()
            val density = ctx.getResources().getDisplayMetrics().density
            val sideMargin = Math.round(density * 10f)

            val barLp = bar.getLayoutParams() as RelativeLayout.LayoutParams
            val hostLp = RelativeLayout.LayoutParams(
                barLp.width, RelativeLayout.LayoutParams.WRAP_CONTENT)
            copyMargins(barLp, hostLp)
            hostLp.leftMargin += sideMargin
            hostLp.rightMargin += sideMargin
            hostLp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
            val hostRules = hostLp.getRules()
            for (i in hostRules.indices) {
                if (i != RelativeLayout.ALIGN_PARENT_BOTTOM) {
                    hostRules[i] = 0
                }
            }

            hideLegacyShadow(root, bar.getId(), snap)

            val barHeightSpec = bar.getLayoutParams().height
            val navPad = computeNavInsetPadding(activity, root, bar)
            val origBarPadBottom = bar.getPaddingBottom()
            sNavPad = navPad
            sInstallPadBottom = origBarPadBottom + navPad
            val miuixDocked = isMiuixEnabled(activity)
            val host = LiquidGlassHostLayout(ctx, root, bar)
            if (miuixDocked) {
                host.setId(View.generateViewId())
            }

            snap.bar.detachFrom(root)
            if (tipsSnap != null) {
                tipsSnap.detachFrom(root)
            }
            if (midSnap != null) {
                midSnap.detachFrom(root)
            }

            val insertAt = if (videoFull != null && videoFull.getParent() === root) {
                root.indexOfChild(videoFull)
            } else {
                root.getChildCount()
            }
            snap.host = host
            root.addView(host, insertAt, hostLp)
            sHostRef = host
            applyBarSideMargins(host)

            val barFlp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (barHeightSpec > 0) barHeightSpec else ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.FILL_HORIZONTAL)
            bar.setBackground(null)
            bar.setPadding(
                bar.getPaddingLeft(), bar.getPaddingTop(),
                bar.getPaddingRight(), 0)
            host.addView(bar, 0, barFlp)

            if (tips != null) {
                val tipsFlp = FrameLayout.LayoutParams(
                    tips.getLayoutParams().width,
                    tips.getLayoutParams().height,
                    Gravity.TOP or Gravity.FILL_HORIZONTAL)
                host.addView(tips, 1, tipsFlp)
            }
            if (midTab != null) {
                val midLp = midTab.getLayoutParams() as RelativeLayout.LayoutParams
                val midFlp = FrameLayout.LayoutParams(
                    midLp.width, midLp.height,
                    Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM)
                midFlp.leftMargin = midLp.leftMargin
                midFlp.topMargin = midLp.topMargin
                midFlp.rightMargin = midLp.rightMargin
                midFlp.bottomMargin = midLp.bottomMargin
                host.addView(midTab, host.getChildCount(), midFlp)
            }

            host.setPadding(host.getPaddingLeft(), host.getPaddingTop(),
                host.getPaddingRight(), origBarPadBottom + navPad)

            val rendererOk = attachGlassRenderer(
                activity, host, bar, tips, midTab, content, barHeightSpec, navPad)
            if (!rendererOk) {
                LiquidGlassLog.log(Log.WARN,
                    "glass renderer failed, restoring original bar layout")
                restoreOriginalLayout(snap)
                return false
            }

            if (contentSnap != null && contentSnap.view.getParent() === root) {
                val clp = contentSnap.view.getLayoutParams()
                if (clp is RelativeLayout.LayoutParams) {
                    if (sTabBarActive && sTabBarRef.get() is Os3FloatingBar) {
                        applyOs3ContentInset(host, contentSnap)
                    } else {
                        setContentAboveRule(contentSnap,
                            if (miuixDocked) host.getId() else 0)
                    }
                }
            }

            root.requestLayout()
            root.invalidate()

            root.getViewTreeObserver().addOnGlobalLayoutListener(
                object : ViewTreeObserver.OnGlobalLayoutListener {
                    private var attached = false

                    override fun onGlobalLayout() {
                        if (attached) {
                            return
                        }
                        attached = true
                        root.getViewTreeObserver()
                            .removeOnGlobalLayoutListener(this)
                        if (gen != sSyncGen || sHostRef !== host
                            || sMainRef?.get() !== activity
                            || activity.isFinishing() || activity.isDestroyed()
                        ) {
                            return
                        }
                        try {
                            host.attach()
                            applyImmersive(activity)
                            if (!sTabBarActive) {
                                setupTabPopAnimation(bar)
                            }
                            InWindowTipWatcher.start(activity)
                            LiquidGlassLog.log(Log.INFO,
                                "liquid glass installed: hostW=" + host.getWidth() +
                                        " hostH=" + host.getHeight() +
                                        " navPad=" + navPad +
                                        " barH=" + bar.getHeight() +
                                        " children=" + host.getChildCount())
                        } catch (t: Throwable) {
                            LiquidGlassLog.logErr(
                                "deferred glass attach failed, restoring original bar layout", t)
                            if (!restoreOriginalLayout(snap)) {
                                LiquidGlassLog.log(Log.WARN,
                                    "deferred attach rollback incomplete, restore snapshot retained")
                            }
                        }
                    }
                })
            return true
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("install glass failed, restoring original bar layout", t)
            if (!restoreOriginalLayout(snap)) {
                LiquidGlassLog.log(Log.WARN,
                    "install rollback incomplete, restore snapshot retained")
            }
            return false
        }
    }

    private const val CENTER_GAP_WEIGHT = 1.0f
    private const val FIT_TAB_MAX_WIDTH_DP = 96f
    private const val SELECTED_TAB_WEIGHT = 1.4f
    private const val OTHER_TAB_WEIGHT = 0.9f

    private const val MIN_TAB_WIDTH_DP = 52f

    private const val TAB_CONTENT_PAD_DP = 18f

    private const val FALLBACK_TAB_WIDTH_DP = 54f

    private const val MIN_PLUS_GAP_DP = 64f

    private const val MAX_SIDE_MARGIN_DP = 40
    private const val FIT_ANIM_MS = 380L
    private const val FIT_ANIM_TENSION = 1.1f

    @Volatile
    private var sTabBarActive = false

    private var sInstallPadBottom = 0
    private var sNavPad = 0

    private fun applyNavPadState(host: ViewGroup?) {
        if (host == null) {
            return
        }
        if (currentBottomBarMode(host.getContext()) == BottomBarMode.MIUIX_OS3) {
            applyOs3HostPadding(host)
            return
        }
        if (sInstallPadBottom <= 0) {
            return
        }
        val target = if (GlassConfig.immersiveGestureNavigation) {
            Math.max(sInstallPadBottom - sNavPad, 0)
        } else {
            sInstallPadBottom
        }
        host.setPadding(host.getPaddingLeft(), host.getPaddingTop(),
            host.getPaddingRight(), target)
        sBasePadBottom = target
    }

    private fun attachGlassRenderer(activity: Activity, host: ViewGroup,
                                    bar: ViewGroup, tips: ViewGroup?, midTab: View?,
                                    content: ViewGroup?, barHeightSpec: Int, navPad: Int): Boolean {
        GlassConfig.load(activity)
        applyNavPadState(host)
        if (Build.VERSION.SDK_INT < 33 || content == null) {
            return true
        }
        if (bar is RadioGroup) {
            return attachQwea0TabBar(activity, host,
                bar, tips, midTab,
                content, barHeightSpec, navPad)
        }
        LiquidGlassLog.log(Log.WARN,
            "nav bar is not a RadioGroup, QWEA0 tab bar unavailable")
        return true
    }

    @JvmStatic
    fun refreshGlassWith(activity: Activity) {
        GlassConfig.load(activity)
        refreshGlass()
        if (activeGlassHost() == null) {
            val main = mainActivity()
            if (main != null) {
                applyClassicImmersive(main)
            }
        }
    }

    @JvmStatic
    fun refreshGlass() {
        try {
            WindowImmersiveController.refresh()
            applyNavPadState(sHostRef)
            applyBarGeometry()
            val bar = sTabBarRef.get()
            if (bar is Os3FloatingBar) {
                bar.refreshTheme()
                bar.invalidate()
            } else if (bar is ViewGroup) {
                bar.invalidate()
                val droplet = findDroplet(bar)
                if (droplet != null) {
                    droplet.invalidate()
                }
            }
        } catch (ignored: Throwable) {
        }
    }

    private fun findDroplet(tabBar: ViewGroup): View? {
        for (i in 0 until tabBar.getChildCount()) {
            val c = tabBar.getChildAt(i)
            if (c is LiquidGlassView
                && c !is LiquidGlassTabBar
            ) {
                return c
            }
        }
        return null
    }

    private fun applyQwea0Params(glass: LiquidGlassView,
                                 content: ViewGroup, density: Float, adaptiveTint: Boolean) {
        glass.cornerRadius = 999f
        glass.enableDynamicBackground = true
        glass.backdropSource = content
        glass.material = GlassMaterial.REGULAR
        glass.refractionHeight = 60f * density
        glass.bevelWidth = 16f * density
        glass.dispersionStrength = 0.12f
        glass.enableSensorHighlight = true
        glass.enableAdaptiveTint = adaptiveTint
    }

    private fun attachQwea0TabBar(activity: Activity, host: ViewGroup,
                                  bar: RadioGroup,
                                  tips: ViewGroup?, midTab: View?,
                                  content: ViewGroup, barHeightSpec: Int,
                                  navPad: Int): Boolean {
        try {
            sHostRef = host
            sDensity = host.getResources().getDisplayMetrics().density
            sRadioBarRef = WeakReference(bar)
            sContentViewRef = WeakReference(content)
            sCenterRefStatic = null
            val isOs3 = currentBottomBarMode(activity) == BottomBarMode.MIUIX_OS3
            val tabBar: View = when {
                isOs3 -> Os3FloatingBar(activity)
                isMiuixEnabled(activity) -> MiuixGlassTabBar(activity)
                else -> ThemeAwareGlassTabBar(activity)
            }
            sTabBarRef = WeakReference(tabBar)
            resetWidthAnimState()
            sBuildSig = ""
            sLastTabs = -1
            sStableTabs = -1
            val density = host.getResources().getDisplayMetrics().density

            var anyVisible = false
            for (i in 0 until bar.getChildCount()) {
                val c = bar.getChildAt(i)
                if (c is RadioButton
                    && c.getVisibility() == View.VISIBLE
                ) {
                    anyVisible = true
                    break
                }
            }
            if (!anyVisible) {
                LiquidGlassLog.log(Log.WARN,
                    "tabbar: no radio buttons found")
                return true
            }
            if (tabBar is MiuixGlassTabBar) {
                tabBar.setPadding(tabBar.getPaddingLeft(), tabBar.getPaddingTop(),
                    tabBar.getPaddingRight(), Math.max(0, navPad))
            } else if (tabBar is LiquidGlassTabBar) {
                applyQwea0Params(tabBar, content, density, false)
            } else if (tabBar is Os3FloatingBar) {
                val barLp = bar.getLayoutParams()
                if (barLp is FrameLayout.LayoutParams) {
                    barLp.height = 0
                    bar.setLayoutParams(barLp)
                }
            }
            if (tabBar is LiquidGlassTabBar) {
                installTintOverride()
            }

            val tabBarLp = if (tabBar is Os3FloatingBar) {
                host.clipChildren = false
                host.clipToPadding = false
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            } else {
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.FILL_HORIZONTAL)
            }
            host.addView(tabBar, host.getChildCount(), tabBarLp)
            if (tabBar is Os3FloatingBar) {
                installOs3InsetsSync(host)
                installOs3BackdropAttachSync(host, tabBar)
            }

            when (tabBar) {
                is Os3FloatingBar -> {
                    tabBar.onTabSelectedListener =
                        object : Os3FloatingBar.OnTabSelectedListener {
                            override fun onTabSelected(index: Int) {
                                handleTabSelected(tabBar, index)
                            }
                        }
                    // 整栏牵引时发布键随胶囊同步位移，保持相对几何居中。
                    tabBar.onCapsuleOffsetChanged =
                        Os3FloatingBar.OnCapsuleOffsetListener { offset ->
                            sCenterRefStatic?.translationX = offset
                        }
                }
                is LiquidGlassTabBar -> {
                    tabBar.onTabSelected = { index ->
                        handleTabSelected(tabBar, index)
                    }
                    installRepeatClickRefresh(tabBar)
                }
            }

            val darkSeed = isAppNight(activity)
            sChromeLight = !darkSeed
            if (tabBar is LiquidGlassTabBar) {
                applyTabBarOverLight(tabBar, darkSeed)
            } else if (tabBar is Os3FloatingBar) {
                tabBar.refreshTheme()
            }

            mountCenterButton(activity, host, midTab, tips)
            if (tabBar is Os3FloatingBar) {
                (host as LiquidGlassHostLayout).setOs3TipsView(tips)
            }
            if (!rebuildTabBar(tabBar)) {
                LiquidGlassLog.log(Log.WARN, "tabbar: initial build failed")
                return false
            }

            if (tabBar is Os3FloatingBar) {
                layoutOs3Bar(host, tabBar, sCenterRefStatic)
            } else if (tabBar is ViewGroup) {
                placeCenterNow(host, tabBar, sCenterRefStatic, 0)
            }
            applyBarGeometry()

            if (tabBar is LiquidGlassTabBar && tabBar !is MiuixGlassTabBar) {
                startBackdropMeter(tabBar)
            }

            bar.setVisibility(View.INVISIBLE)

            setupTabSelectionSync(bar, tabBar)
            installSearchVisibilityListener(activity)
            startTabVisibilitySync(bar, tabBar)

            (host as LiquidGlassHostLayout).setExternalRendererActive(true)

            LiquidGlassLog.log(Log.INFO,
                when {
                    tabBar is Os3FloatingBar -> "renderer=MIUIX OS3 floating capsule"
                    tabBar is MiuixGlassTabBar -> "renderer=MIUIX docked NavigationBar"
                    else -> "renderer=QWEA0 LiquidGlassTabBar (glass droplet selection)"
                })
            sTabBarActive = true
            return true
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("qwea0 tabbar unavailable", t)
            return false
        }
    }

    private fun handleTabSelected(tabBar: View, index: Int) {
        try {
            if (sSearchTabIndex >= 0 && index == sSearchTabIndex) {
                restoreTabSelection(tabBar)
                if (!openSearchPage(tabBar.context)) {
                    LiquidGlassLog.log(Log.WARN,
                        "search-tab: openSearchPage failed, stay on current tab")
                }
                return
            }
            if (sSyncing || index < 0 || index >= sVisibleButtons.size) {
                return
            }
            val rb = sVisibleButtons[index]
            if (tabBar is Os3FloatingBar) {
                if (rb != null) {
                    rb.performClick()
                }
                val radio = sRadioBarRef.get()
                if (radio != null) {
                    syncTabBarSelection(tabBar, radio.getCheckedRadioButtonId())
                }
                return
            }
            val legacy = tabBar as? LiquidGlassTabBar ?: return
            if (applyTabWidths(legacy.selectedIndex)) {
                reanimateDroplet(legacy)
            }
            if (rb != null && !rb.isChecked()) {
                rb.performClick()
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("tabbar->app failed", t)
        }
    }

    private fun mountCenterButton(activity: Activity, host: ViewGroup,
                                  midTab: View?, tips: ViewGroup?) {
        var centerHost: View? = null
        if (midTab != null && midTab.getParent() === host) {
            host.removeView(midTab)
            midTab.setVisibility(View.VISIBLE)

            val center = FrameLayout(activity)
            center.setClickable(true)
            center.setTranslationX(0f)
            center.addView(midTab, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER))
            center.setOnClickListener {
                if (host is LiquidGlassHostLayout) {
                    host.popChild(midTab)
                }
                midTab.performClick()
            }
            host.addView(center, host.getChildCount())
            centerHost = center
        }
        if (tips != null && tips.getParent() === host) {
            host.removeView(tips)
            host.addView(tips, host.getChildCount())
        }
        sCenterRefStatic = centerHost
        sMidTabRef = WeakReference<View>(midTab ?: centerHost)
        if (midTab != null) {
            sMidPreDraw = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    try {
                        if (sPlusHidden) {
                            if (midTab.getVisibility() != View.GONE) {
                                midTab.setVisibility(View.GONE)
                            }
                        } else {
                            if (midTab.getVisibility() != View.VISIBLE) {
                                midTab.setVisibility(View.VISIBLE)
                            }
                            restoreChildren(midTab)
                        }
                    } catch (ignored: Throwable) {
                    }
                    return true
                }
            }
            midTab.getViewTreeObserver().addOnPreDrawListener(sMidPreDraw)
        }
    }

    private fun startBackdropMeter(tabBar: LiquidGlassTabBar) {
        val meter = BackdropMeterBridge(tabBar,
            meter@{ _ ->
                try {
                    val act = tabBar.context as? Activity ?: return@meter
                    val appDark = isAppNight(act)
                    if (sChromeLight != !appDark) {
                        sChromeLight = !appDark
                        tabBar.post {
                            applyTabBarOverLight(tabBar, appDark)
                        }
                    }
                } catch (ignored: Throwable) {
                }
            })
        tabBar.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    try {
                        meter.start()
                    } catch (ignored: Throwable) {
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    try {
                        meter.stop()
                    } catch (ignored: Throwable) {
                    }
                }
            })
        if (tabBar.isAttachedToWindow()) {
            try {
                meter.start()
                LiquidGlassLog.log(Log.INFO,
                    "backdrop meter started (already attached)")
            } catch (ignored: Throwable) {
            }
        }
    }

    private fun rebuildTabBar(tabBar: LiquidGlassTabBar): Boolean =
        rebuildTabBarInternal(tabBar)

    private fun rebuildTabBar(tabBar: View): Boolean = when (tabBar) {
        is Os3FloatingBar -> rebuildTabBarInternal(tabBar)
        is LiquidGlassTabBar -> rebuildTabBarInternal(tabBar)
        else -> false
    }

    private fun rebuildTabBarInternal(tabBar: View): Boolean {
        try {
            val bar = sRadioBarRef.get()
            val host = sHostRef
            if (bar == null || host == null) {
                return false
            }
            val context = tabBar.getContext()
            GlassConfig.load(context)
            val publishHidden = readPublishHidden(context)

            val hostOrder = collectVisibleButtons(bar)
            if (hostOrder.isEmpty()) {
                LiquidGlassLog.log(Log.WARN, "tabbar: no radio buttons found")
                return false
            }
            val searchInBar = isSearchInBar(context)
            val searchDrawable = if (searchInBar) moduleSearchDrawable(context) else null

            val searchUsable = searchDrawable != null
            if (searchInBar && !searchUsable) {
                LiquidGlassLog.log(Log.WARN, "search-tab: drawable unavailable, skip")
            }

            val tokens = applyOrderTokens(hostOrder, GlassConfig.tabOrder, searchUsable)
            if (tokens.isEmpty()) {
                return false
            }

            val sig = StringBuilder()
            for (i in tokens.indices) {
                sig.append(tokens[i]).append(',')
            }
            sig.append(if (GlassConfig.fitTabs) 'F' else 'f')
                .append(if (publishHidden) 'P' else 'p')
                .append(if (searchDrawable != null) 'S' else 's')
            val nextSig = sig.toString()
            if (nextSig == sBuildSig) {
                val appliedCount = sVisibleButtons.size
                val expectedSearchIndex = sAppliedOrder.indexOf(TOKEN_SEARCH)
                var aligned = sVisibleButtons.size == sAppliedOrder.size
                if (aligned) {
                    for (i in sAppliedOrder.indices) {
                        val token = sAppliedOrder[i]
                        val rb = sVisibleButtons[i]
                        if (token == TOKEN_SEARCH) {
                            if (rb != null) {
                                aligned = false
                                break
                            }
                        } else if (rb == null || rb.getId() != token) {
                            aligned = false
                            break
                        }
                    }
                }
                if (!aligned || sSearchTabIndex != expectedSearchIndex) {
                    LiquidGlassLog.log(Log.WARN,
                        "search-tab: index mismatch, forcing rebuild (applied="
                                + sAppliedOrder
                                + ", buttons=" + sVisibleButtons.size
                                + ", index=" + sSearchTabIndex
                                + ", expected=" + expectedSearchIndex + ")")
                    sBuildSig = ""
                    restoreHiddenSearchIcons()
                    return false
                }
                val searchApplied = sSearchTabIndex >= 0
                        && hasTabRow(tabBar, appliedCount)
                syncTopSearchIconVisibility(context, searchApplied)
                return true
            }

            val legacyItems: MutableList<LiquidGlassTabBar.TabItem>? =
                if (tabBar is LiquidGlassTabBar) ArrayList(tokens.size) else null
            val os3Items: MutableList<Os3FloatingBar.TabItem>? =
                if (tabBar is Os3FloatingBar) ArrayList(tokens.size) else null
            val buttons = ArrayList<RadioButton?>(tokens.size)
            var nextSearchIndex = -1
            for (i in tokens.indices) {
                val token = tokens[i]
                if (token == TOKEN_SEARCH) {
                    if (searchDrawable == null) {
                        continue
                    }
                    legacyItems?.add(LiquidGlassTabBar.TabItem("搜索", searchDrawable))
                    os3Items?.add(Os3FloatingBar.TabItem("搜索", searchDrawable))
                    buttons.add(null)
                    nextSearchIndex = buttons.size - 1
                    continue
                }
                val rb = findButtonById(bar, token)
                if (rb == null) {
                    continue
                }
                val icon = copyTabIcon(rb.getCompoundDrawables()[1])
                legacyItems?.add(LiquidGlassTabBar.TabItem(rb.getText(), icon))
                os3Items?.add(Os3FloatingBar.TabItem(rb.getText(), icon))
                buttons.add(rb)
            }
            if (buttons.isEmpty()) {
                LiquidGlassLog.log(Log.WARN, "tabbar: no items built, skip")
                return false
            }
            if (nextSearchIndex >= 0) {
                LiquidGlassLog.log(Log.INFO,
                    "search-tab: appended index=" + nextSearchIndex
                            + " (token order=" + tokens + ")")
            }

            sBuildSig = ""
            sSyncing = true
            try {
                if (tabBar is Os3FloatingBar) {
                    tabBar.setTabs(os3Items ?: emptyList())
                } else {
                    (tabBar as LiquidGlassTabBar).setTabs(legacyItems ?: emptyList())
                }
                sVisibleButtons.clear()
                sVisibleButtons.addAll(buttons)
                sAppliedOrder.clear()
                sAppliedOrder.addAll(tokens)
                sSearchTabIndex = nextSearchIndex
                applyBarMode(bar, tabBar)
                val checked = bar.getCheckedRadioButtonId()
                var selected = 0
                for (i in sVisibleButtons.indices) {
                    val rb = sVisibleButtons[i]
                    if (rb != null && rb.getId() == checked) {
                        selected = i
                        break
                    }
                }
                if (tabBar is Os3FloatingBar) {
                    tabBar.selectedIndex = selected
                    tabBar.refreshTheme()
                } else {
                    val legacy = tabBar as LiquidGlassTabBar
                    applyTabWidths(selected)
                    legacy.selectedIndex = selected
                    applyTabBarOverLight(legacy, !sChromeLight)
                }
                tabBar.requestLayout()

                val appliedCount = sVisibleButtons.size
                val searchApplied = sSearchTabIndex >= 0
                        && hasTabRow(tabBar, appliedCount)
                syncTopSearchIconVisibility(context, searchApplied)
                if (searchApplied) {
                    attachPanelEntryToSearchTab(tabBar, buttons.size)
                    if (context is Activity) {
                        attachTitleBarPanelEntry(context)
                    }
                }
            } finally {
                sSyncing = false
            }
            sBuildSig = nextSig
            val h2 = host
            if (tabBar is Os3FloatingBar) {
                host.post { layoutOs3Bar(h2, tabBar, sCenterRefStatic) }
            } else {
                val t2 = tabBar as LiquidGlassTabBar
                host.post { placeCenterNow(h2, t2, sCenterRefStatic, 0) }
            }
            LiquidGlassLog.log(Log.INFO,
                "glass tab bar rebuilt: tabs=" + buttons.size
                        + " order=" + sAppliedOrder
                        + " publishHidden=" + publishHidden
                        + " searchInBar=" + (sSearchTabIndex >= 0))
            return true
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("glass tab bar rebuild failed", t)
            return false
        }
    }

    private fun collectVisibleButtons(bar: RadioGroup): List<RadioButton?> {
        val out = ArrayList<RadioButton?>()
        for (i in 0 until bar.getChildCount()) {
            val child = bar.getChildAt(i)
            if (child is RadioButton && child.getVisibility() == View.VISIBLE) {
                out.add(child)
            }
        }
        return out
    }

    private fun applyOrderTokens(
        hostOrder: List<RadioButton?>, rawOrder: String?,
        searchInBar: Boolean
    ): List<Int> {
        val out = ArrayList<Int>(hostOrder.size + 1)
        val prefer = parseTabOrder(rawOrder)
        val hostIds = HashSet<Int>()
        for (i in hostOrder.indices) {
            hostIds.add(hostOrder[i]!!.getId())
        }
        for (k in prefer.indices) {
            val token = prefer[k]
            if (token == TOKEN_SEARCH) {
                if (searchInBar && !out.contains(TOKEN_SEARCH)) {
                    out.add(TOKEN_SEARCH)
                }
            } else if (hostIds.contains(token) && !out.contains(token)) {
                out.add(token)
            }
        }
        for (i in hostOrder.indices) {
            val id = hostOrder[i]!!.getId()
            if (!out.contains(id)) {
                out.add(id)
            }
        }
        if (searchInBar && !out.contains(TOKEN_SEARCH)) {
            out.add(TOKEN_SEARCH)
        }
        return out
    }

    private fun parseTabOrder(raw: String?): List<Int> {
        val ids = ArrayList<Int>()
        if (raw.isNullOrEmpty()) {
            return ids
        }
        for (part in raw.split(",".toRegex())) {
            val s = part.trim()
            if (s.isEmpty()) {
                continue
            }
            try {
                val id = s.toInt()
                if (id != 0 && !ids.contains(id)) {
                    ids.add(id)
                }
            } catch (ignored: Throwable) {
            }
        }
        return ids
    }

    fun appliedOrderTokens(bar: RadioGroup?, searchInBar: Boolean): List<Int> {
        val tokens = ArrayList<Int>()
        try {
            if (bar == null) {
                return tokens
            }
            GlassConfig.load(bar.getContext())
            tokens.addAll(applyOrderTokens(
                collectVisibleButtons(bar), GlassConfig.tabOrder, searchInBar))
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("appliedOrderTokens failed", t)
        }
        return tokens
    }

    private fun findButtonById(bar: RadioGroup?, id: Int): RadioButton? {
        if (bar == null || id == 0) {
            return null
        }
        return try {
            val v = bar.findViewById<View>(id)
            if (v is RadioButton) v else null
        } catch (t: Throwable) {
            null
        }
    }

    private fun moduleSearchDrawable(context: Context): Drawable? {
        try {
            val d = SearchGlyphDrawable.create(context)
            return d
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("search-tab: SearchGlyphDrawable failed", t)
        }
        return try {
            val d = context.getDrawable(android.R.drawable.ic_menu_search)
            d?.mutate()
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("search-tab: framework search icon failed", t)
            null
        }
    }

    fun barCornerRadiusPx(heightPx: Int, den: Float): Float =
        min(heightPx * 0.46f, 30f * den)

    private const val TOKEN_SEARCH = -1

    private fun configContext(): Context? {
        val main = mainActivity()
        if (main != null) {
            return main
        }
        val bar = sTabBarRef.get()
        if (bar != null) {
            return bar.getContext()
        }
        val host = sHostRef
        return host?.getContext()
    }

    private fun currentOrderedTokens(): List<Int> {
        if (sAppliedOrder.isNotEmpty()) {
            return ArrayList(sAppliedOrder)
        }
        val bar = sRadioBarRef.get() ?: return ArrayList()
        GlassConfig.load(bar.getContext())
        val ctx = configContext()
        val searchInBar = ctx != null && isSearchInBar(ctx)
        return applyOrderTokens(
            collectVisibleButtons(bar), GlassConfig.tabOrder, searchInBar)
    }

    private fun hasGlassBar(): Boolean {
        val bar = sTabBarRef.get()
        return bar is LiquidGlassTabBar || bar is Os3FloatingBar
    }

    private fun hasTabRow(bar: View, tabCount: Int): Boolean {
        if (tabCount <= 0) {
            return false
        }
        if (bar is Os3FloatingBar) {
            return bar.tabCount == tabCount
        }
        return bar is ViewGroup && findTabsRow(bar, tabCount) != null
    }

    private fun copyTabIcon(source: Drawable?): Drawable? {
        if (source == null) {
            return null
        }
        val state = source.constantState
        if (state != null) {
            state.newDrawable()?.mutate()?.let { return it }
        }
        return IsolatedDrawable(source)
    }

    private class IsolatedDrawable(private val source: Drawable) : Drawable() {
        private var mAlpha = 255
        private var mTintList: ColorStateList? = null
        private var mColorFilter: ColorFilter? = null
        private val mPaint = Paint()
        private val mSourceBounds = Rect()

        override fun draw(canvas: Canvas) {
            val b = bounds ?: return
            source.copyBounds(mSourceBounds)
            val filter = mColorFilter ?: mTintList?.let { list ->
                PorterDuffColorFilter(
                    list.getColorForState(state, Color.TRANSPARENT),
                    PorterDuff.Mode.SRC_IN
                )
            }
            val save = if (filter != null || mAlpha != 255) {
                mPaint.colorFilter = filter
                mPaint.alpha = mAlpha
                canvas.saveLayer(
                    b.left.toFloat(), b.top.toFloat(),
                    b.right.toFloat(), b.bottom.toFloat(), mPaint)
            } else {
                canvas.save()
            }
            try {
                canvas.translate(b.left.toFloat(), b.top.toFloat())
                if (mSourceBounds.width() > 0 && mSourceBounds.height() > 0) {
                    canvas.scale(
                        b.width().toFloat() / mSourceBounds.width(),
                        b.height().toFloat() / mSourceBounds.height()
                    )
                }
                canvas.translate(-mSourceBounds.left.toFloat(),
                    -mSourceBounds.top.toFloat())
                source.draw(canvas)
            } finally {
                canvas.restoreToCount(save)
            }
        }

        override fun setAlpha(alpha: Int) {
            mAlpha = alpha
            invalidateSelf()
        }

        override fun getAlpha(): Int = mAlpha

        override fun setColorFilter(colorFilter: ColorFilter?) {
            mColorFilter = colorFilter
            invalidateSelf()
        }

        override fun getColorFilter(): ColorFilter? = mColorFilter

        override fun setTintList(tint: ColorStateList?) {
            mTintList = tint
            invalidateSelf()
        }

        override fun getOpacity(): Int = source.opacity

        override fun getIntrinsicWidth(): Int = source.intrinsicWidth

        override fun getIntrinsicHeight(): Int = source.intrinsicHeight
    }

    fun visibleTabLabels(): List<String> {
        val labels = ArrayList<String>()
        try {
            if (!hasGlassBar()) {
                return labels
            }
            val tokens = ArrayList(currentOrderedTokens())
            val bar = sRadioBarRef.get()
            for (i in tokens.indices) {
                val token = tokens[i]
                if (token == TOKEN_SEARCH) {
                    labels.add("搜索")
                    continue
                }
                val rb = if (bar == null) null else findButtonById(bar, token)
                val title: CharSequence? = rb?.getText()
                labels.add(title?.toString() ?: "")
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("visibleTabLabels failed", t)
        }
        return labels
    }

    fun moveTabOrder(from: Int, to: Int) {
        try {
            val tokens = ArrayList(currentOrderedTokens())
            val count = tokens.size
            if (count <= 1) {
                return
            }
            val f = if (from < 0) 0 else (if (from >= count) count - 1 else from)
            val target = if (to < 0) 0 else (if (to >= count) count - 1 else to)
            if (f == target) {
                return
            }
            val moved = tokens.removeAt(f)
            tokens.add(target, moved)
            val idList = StringBuilder()
            for (i in tokens.indices) {
                val token = tokens[i]
                if (token == 0) {
                    continue
                }
                if (idList.isNotEmpty()) {
                    idList.append(',')
                }
                idList.append(token)
            }
            GlassConfig.tabOrder = idList.toString()
            val ctx = configContext()
            if (ctx != null) {
                try {
                    GlassConfig.save(ctx)
                } catch (saveError: Throwable) {
                    LiquidGlassLog.logErr("tab order save failed", saveError)
                }
            }
            val main = mainActivity()
            if (main != null && main.getWindow() != null) {
                main.getWindow().getDecorView().post { refreshGlassWith(main) }
            }
            LiquidGlassLog.log(Log.INFO,
                "tab order moved: " + f + " -> " + target
                        + " order=" + GlassConfig.tabOrder)
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("moveTabOrder failed", t)
        }
    }

    fun resetTabOrder() {
        try {
            GlassConfig.tabOrder = ""
            val ctx = configContext()
            if (ctx != null) {
                try {
                    GlassConfig.save(ctx)
                } catch (t: Throwable) {
                    LiquidGlassLog.logErr("tab order save failed", t)
                }
            }
            val main = mainActivity()
            if (main != null && main.getWindow() != null) {
                main.getWindow().getDecorView().post { refreshGlassWith(main) }
            }
            LiquidGlassLog.log(Log.INFO, "tab order reset to host order")
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("resetTabOrder failed", t)
        }
    }

    private fun attachTitleBarPanelEntry(activity: Activity?) {
        try {
            if (activity == null || prefersExternalLiquidGlass(activity)) {
                return
            }
            if (activity.getWindow() == null) {
                return
            }
            val titleBar = findTitleBarInTree(activity, false, true)
            if (titleBar == null) {
                LiquidGlassLog.log(Log.DEBUG,
                    "title bar panel entry: no visible HomeTitleBar found")
                return
            }
            titleBar.setOnLongClickListener {
                GlassSettingsSheet.show(activity)
                true
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("title bar panel entry failed", t)
        }
    }

    private fun attachPanelEntryToSearchTab(
        tabBar: View, tabCount: Int
    ) {
        if (tabBar.getContext() !is Activity || tabCount <= 1) {
            return
        }
        val activity = tabBar.getContext() as Activity
        if (prefersExternalLiquidGlass(activity)) {
            return
        }
        tabBar.post {
            try {
                val last: View? = when (tabBar) {
                    is Os3FloatingBar -> tabBar.tabViewAt(sSearchTabIndex)
                    is LiquidGlassTabBar -> {
                        val row = findTabsRow(tabBar, tabCount)
                        if (row == null || row.getChildCount() == 0) {
                            null
                        } else {
                            tabViewInRow(row, sSearchTabIndex)
                        }
                    }
                    else -> null
                }
                if (last == null || java.lang.Boolean.TRUE == sGlassEntries[last]) {
                    return@post
                }
                sGlassEntries[last] = java.lang.Boolean.TRUE
                last.setOnLongClickListener {
                    GlassSettingsSheet.show(activity)
                    true
                }
            } catch (t: Throwable) {
                LiquidGlassLog.logErr("search tab panel entry failed", t)
            }
        }
    }

    private fun tabViewInRow(row: ViewGroup, tabIndex: Int): View? {
        if (tabIndex < 0) {
            return null
        }
        var index = 0
        for (i in 0 until row.getChildCount()) {
            val child = row.getChildAt(i)
            if (child !is LinearLayout) {
                continue
            }
            if (index == tabIndex) {
                return child
            }
            index++
        }
        return null
    }

    private fun findTabsRow(bar: ViewGroup, tabCount: Int): ViewGroup? {
        val queue = java.util.ArrayDeque<ViewGroup>()
        queue.add(bar)
        while (queue.isNotEmpty()) {
            val group = queue.poll() ?: break
            if (group !== bar && group.getChildCount() == tabCount) {
                return group
            }
            for (i in 0 until group.getChildCount()) {
                val child = group.getChildAt(i)
                if (child is ViewGroup && child !== bar) {
                    queue.add(child)
                }
            }
        }
        return null
    }

    private const val HOST_TITLE_BAR_CLASS =
        "com.max.hbcommon.component.HomeTitleBar"
    private const val HOST_SEARCH_ICON_ID = "iv_home_search"

    private const val HOST_HOME_TAB_ID = "rb_1"

    private const val HOST_SEARCH_ACTIVITY_CLASS =
        "com.max.hbsearch.SearchNewActivity"

    private const val HOST_SEARCH_COMPANION_CLASS =
        "com.max.hbsearch.SearchNewActivity\$a"

    private const val HOST_SEARCH_SRC = "main"

    private const val HOST_SEARCH_PAGE_TYPE = 37

    private fun findSearchIcon(context: Context): View? {
        return try {
            val titleBar = sSearchTitleBarRef.get()
            val icon = sSearchIconRef.get()
            if (icon != null && titleBar != null && isValidSearchIcon(icon, titleBar)) {
                return icon
            }
            if (icon != null || titleBar != null) {
                LiquidGlassLog.log(Log.DEBUG,
                    "search-tab: cached icon rejected (icon=" + (icon != null)
                            + " titleBar=" + (titleBar != null) + "), re-resolving")
                invalidateSearchIconCache()
            }
            val activity = activityOf(context)
            if (activity == null || activity.getWindow() == null) {
                return null
            }
            val found = findTitleBarInTree(activity, true, false) ?: return null
            val foundIcon = searchIconIn(found)
            if (foundIcon == null || !isValidSearchIcon(foundIcon, found)) {
                return null
            }
            sSearchTitleBarRef = WeakReference(found)
            sSearchIconRef = WeakReference(foundIcon)
            LiquidGlassLog.log(Log.INFO,
                "search-tab: resolved title icon inside "
                        + found.javaClass.getName())
            foundIcon
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("search-tab: resolve title icon failed", t)
            null
        }
    }

    private fun activityOf(context: Context): Activity? {
        var ctx: Context = context
        var i = 0
        while (i < 6 && ctx is android.content.ContextWrapper
            && ctx !is Activity
        ) {
            ctx = ctx.baseContext
            i++
        }
        if (ctx is Activity) {
            val a = ctx
            if (!a.isFinishing && !a.isDestroyed) {
                return a
            }
            return null
        }
        return mainActivity()
    }

    private fun isValidSearchIcon(icon: View, titleBar: View?): Boolean {
        return try {
            if (icon !is android.widget.ImageView || titleBar == null) {
                return false
            }
            if (!icon.isAttachedToWindow || !titleBar.isAttachedToWindow) {
                return false
            }
            if (icon.getDrawable() == null) {
                return false
            }
            if (isRepurposedTitleBar(titleBar)) {
                return false
            }
            if (!titleBar.isShown || titleBar.getHeight() <= 0) {
                return false
            }
            if (!icon.isShown && !sHiddenSearchIcons.containsKey(icon)) {
                return false
            }
            titleBarOf(icon) === titleBar
        } catch (t: Throwable) {
            false
        }
    }

    private fun titleBarOf(view: View): View? {
        var depth = 0
        var v: View? = view
        while (v != null && depth < 24) {
            if (isTitleBarClass(v.javaClass)) {
                return v
            }
            v = if (v.getParent() is View) v.getParent() as View else null
            depth++
        }
        return null
    }

    private fun isTitleBarClass(type: Class<*>): Boolean {
        var c: Class<*>? = type
        while (c != null && c != Any::class.java) {
            if (HOST_TITLE_BAR_CLASS == c.getName()) {
                return true
            }
            c = c.getSuperclass()
        }
        return false
    }

    private fun isRepurposedTitleBar(titleBar: View?): Boolean =
        titleBar != null && sRepurposedTitleBars.containsKey(titleBar)

    private fun searchIconIn(titleBar: View?): View? {
        return try {
            if (titleBar == null) {
                return null
            }
            val context = titleBar.getContext()
            val id = context.getResources().getIdentifier(
                HOST_SEARCH_ICON_ID, "id", context.getPackageName())
            if (id == 0) {
                return null
            }
            val v = titleBar.findViewById<View>(id)
            if (v is android.widget.ImageView) v else null
        } catch (t: Throwable) {
            null
        }
    }

    private fun findTitleBarInTree(
        activity: Activity, requireSearchIcon: Boolean,
        allowRepurposed: Boolean
    ): View? {
        val root: View = activity.getWindow().getDecorView()
        val queue = java.util.ArrayDeque<View>()
        queue.add(root)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 4096) {
            val v = queue.poll() ?: continue
            if (isTitleBarClass(v.javaClass) && v.isAttachedToWindow
                && v.isShown && v.getHeight() > 0
                && (allowRepurposed || !isRepurposedTitleBar(v))
            ) {
                if (!requireSearchIcon) {
                    return v
                }
                val icon = searchIconIn(v)
                if (icon != null && isValidSearchIcon(icon, v)) {
                    return v
                }
            }
            if (v is ViewGroup) {
                val group = v
                for (i in 0 until group.getChildCount()) {
                    val child = group.getChildAt(i)
                    if (child != null) {
                        queue.add(child)
                    }
                }
            }
        }
        return null
    }

    private fun invalidateSearchIconCache() {
        sSearchIconRef = WeakReference(null)
        sSearchTitleBarRef = WeakReference(null)
    }

    private fun invalidateSearchIconFor(titleBar: View?) {
        if (titleBar == null) {
            return
        }
        val cachedBar = sSearchTitleBarRef.get()
        val cachedIcon = sSearchIconRef.get()
        if (cachedBar === titleBar
            || (cachedIcon != null && titleBarOf(cachedIcon) === titleBar)
        ) {
            invalidateSearchIconCache()
        }
    }

    private fun markRepurposedTitleBar(titleBar: View?) {
        if (titleBar == null) {
            return
        }
        sRepurposedTitleBars[titleBar] = java.lang.Boolean.TRUE
        invalidateSearchIconFor(titleBar)
        LiquidGlassLog.log(Log.INFO,
            "search-tab: title bar marked repurposed (iv_home_search = 设置)")
    }

    private fun isHomeTabSelected(context: Context?): Boolean {
        return try {
            val bar = sRadioBarRef.get()
            if (bar == null || context == null) {
                return false
            }
            val homeId = context.getResources().getIdentifier(
                HOST_HOME_TAB_ID, "id", context.getPackageName())
            if (homeId == 0) {
                return false
            }
            bar.getCheckedRadioButtonId() == homeId
        } catch (t: Throwable) {
            false
        }
    }

    private var sSearchVisibilityRoot: WeakReference<View> = WeakReference(null)
    private var sSearchVisibilityListener: ViewTreeObserver.OnGlobalLayoutListener? = null

    private fun installSearchVisibilityListener(activity: Activity) {
        removeSearchVisibilityListener()
        val root = activity.window.decorView
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            val tabBar = sTabBarRef.get()
            val searchApplied = sTabBarActive && tabBar != null && sSearchTabIndex >= 0
                    && hasTabRow(tabBar, sVisibleButtons.size)
            syncTopSearchIconVisibility(activity, searchApplied)
        }
        sSearchVisibilityRoot = WeakReference(root)
        sSearchVisibilityListener = listener
        root.viewTreeObserver.addOnGlobalLayoutListener(listener)
    }

    private fun removeSearchVisibilityListener() {
        val root = sSearchVisibilityRoot.get()
        val listener = sSearchVisibilityListener
        if (root != null && listener != null && root.viewTreeObserver.isAlive) {
            root.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        }
        sSearchVisibilityRoot.clear()
        sSearchVisibilityListener = null
    }

    private fun syncTopSearchIconVisibility(context: Context, searchApplied: Boolean) {
        try {
            if (!searchApplied || !isHomeTabSelected(context)) {
                restoreHiddenSearchIcons()
                invalidateSearchIconCache()
                return
            }
            val icon = findSearchIcon(context) ?: return
            val alreadyHidden = icon.getVisibility() != View.VISIBLE
            sHiddenSearchIcons[icon] = java.lang.Boolean.TRUE
            if (!alreadyHidden) {
                icon.setVisibility(View.INVISIBLE)
                LiquidGlassLog.log(Log.INFO,
                    "search-tab: top title icon hidden"
                            + " (search item lives in glass bar)")
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("search-tab: sync top icon visibility failed", t)
        }
    }

    private fun restoreHiddenSearchIcons() {
        if (sHiddenSearchIcons.isEmpty()) {
            return
        }
        for (v in ArrayList(sHiddenSearchIcons.keys)) {
            try {
                if (v != null && v.getVisibility() != View.VISIBLE) {
                    v.setVisibility(View.VISIBLE)
                }
            } catch (ignored: Throwable) {
            }
        }
        sHiddenSearchIcons.clear()
        LiquidGlassLog.log(Log.DEBUG, "search-tab: hidden top icons restored")
    }

    private fun isSearchInBar(context: Context): Boolean {
        return try {
            com.better.heybox.HeyboxPrefs.getBoolean(
                com.better.heybox.App.KEY_GLASS_SEARCH_IN_BAR, false)
        } catch (t: Throwable) {
            false
        }
    }

    private fun restoreTabSelection(tabBar: View) {
        try {
            var selected = 0
            val bar = sRadioBarRef.get()
            if (bar != null) {
                val checked = bar.getCheckedRadioButtonId()
                for (i in sVisibleButtons.indices) {
                    val rb = sVisibleButtons[i]
                    if (rb != null && rb.getId() == checked) {
                        selected = i
                        break
                    }
                }
            }
            sSyncing = true
            try {
                when (tabBar) {
                    is Os3FloatingBar -> tabBar.selectedIndex = selected
                    is LiquidGlassTabBar -> tabBar.selectedIndex = selected
                }
            } finally {
                sSyncing = false
            }
            if (tabBar is LiquidGlassTabBar) {
                applyTabWidths(selected)
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("restore tab selection failed", t)
        }
    }

    fun openSearchPage(context: Context?): Boolean {
        if (context == null) {
            return false
        }

        try {
            val intent = android.content.Intent()
            intent.setClassName(context, HOST_SEARCH_ACTIVITY_CLASS)
            intent.putExtra("src", HOST_SEARCH_SRC)
            intent.putExtra("page_type", HOST_SEARCH_PAGE_TYPE)
            if (context !is Activity) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            LiquidGlassLog.log(Log.DEBUG,
                "search-tab: opened search page (direct intent)"
                        + " src=" + HOST_SEARCH_SRC
                        + " page_type=" + HOST_SEARCH_PAGE_TYPE
                        + " pick_only=<absent>")
            return true
        } catch (t: Throwable) {
            LiquidGlassLog.log(Log.WARN,
                "search-tab: direct search intent failed, trying companion: $t")
        }

        try {
            val cl = context.getClassLoader()
            val outer = Class.forName(HOST_SEARCH_ACTIVITY_CLASS, false, cl)
            val companion = Class.forName(HOST_SEARCH_COMPANION_CLASS, false, cl)
            val instance = sequenceOf("a", "Y").mapNotNull { name ->
                try {
                    val field = outer.getField(name)
                    if (field.type == companion && java.lang.reflect.Modifier.isStatic(field.modifiers)) {
                        field.get(null)
                    } else null
                } catch (ignored: ReflectiveOperationException) {
                    null
                }
            }.firstOrNull()
            if (instance != null) {
                for (m in companion.getDeclaredMethods()) {
                    val types = m.getParameterTypes()
                    if (types.size != 1 || types[0] != Context::class.java
                        || m.getReturnType() != android.content.Intent::class.java
                    ) {
                        continue
                    }
                    try {
                        m.isAccessible = true
                    } catch (ignored: Throwable) {
                    }
                    val intent = m.invoke(instance, context)
                    if (intent is android.content.Intent) {
                        val it = intent
                        it.removeExtra("pick_only")
                        it.removeExtra("page_extras")
                        it.putExtra("src", HOST_SEARCH_SRC)
                        it.putExtra("page_type", HOST_SEARCH_PAGE_TYPE)
                        if (context !is Activity) {
                            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(it)
                        LiquidGlassLog.log(Log.WARN,
                            "search-tab: opened search page (companion fallback,"
                                    + " rewritten to src=" + HOST_SEARCH_SRC
                                    + " page_type=" + HOST_SEARCH_PAGE_TYPE + ")")
                        return true
                    }
                }
            } else {
                LiquidGlassLog.log(Log.WARN,
                    "search page launcher: no compatible companion instance found")
            }
        } catch (t: Throwable) {
            LiquidGlassLog.log(Log.WARN, "search page launcher failed: $t")
        }
        LiquidGlassLog.log(Log.WARN,
            "search-tab: cannot open search page; caller may only click a verified"
                    + " title icon (never performClick blindly)")
        return false
    }

    private fun startTabVisibilitySync(bar: RadioGroup,
                                       tabBar: View) {
        val gen = sSyncGen
        bar.postDelayed(object : Runnable {
            override fun run() {
                if (gen != sSyncGen) {
                    return
                }
                try {
                    if (!sTabBarActive) {
                        return@run
                    }
                    rebuildTabBar(tabBar)
                    syncPlusButton(bar, tabBar)
                } catch (t: Throwable) {
                    LiquidGlassLog.logErr("tab visibility sync failed", t)
                }
                if (bar.isAttachedToWindow()) {
                    bar.postDelayed(this, 2000L)
                }
            }
        }, 2000L)
    }

    private fun syncPlusButton(bar: RadioGroup,
                               tabBar: View): Boolean {
        return applyBarMode(bar, tabBar)
    }

    private fun applyBarMode(bar: RadioGroup,
                             tabBar: View): Boolean {
        if (tabBar is Os3FloatingBar) {
            return applyOs3BarMode(bar, tabBar)
        }
        val legacy = tabBar as? LiquidGlassTabBar ?: return false
        val barV = sTabBarRef.get()
        val host = sHostRef
        val center = sCenterRefStatic
        val mid = sMidTabRef.get()
        if (barV == null || host == null || center == null) {
            return false
        }
        var visibleTabs = 0
        for (i in 0 until bar.getChildCount()) {
            val c = bar.getChildAt(i)
            if (c is RadioButton
                && c.getVisibility() == View.VISIBLE
            ) {
                visibleTabs++
            }
        }

        if (visibleTabs == sLastTabs) {
            sStableTabs = visibleTabs
        }
        sLastTabs = visibleTabs
        val stableTabs = if (sStableTabs >= 0) sStableTabs else visibleTabs
        val miuixDocked = legacy is MiuixGlassTabBar
        val publishHidden = readPublishHidden(legacy.getContext())
        val circle: Boolean
        val wantHidden: Boolean
        if (miuixDocked) {
            circle = false
            wantHidden = publishHidden || stableTabs % 2 == 1 || stableTabs == 0
        } else if (publishHidden) {
            circle = false
            wantHidden = true
        } else if (BottomTabHook.isAnyTabHidden()
            && GlassConfig.barLayoutMode == 0
        ) {
            circle = false
            wantHidden = false
        } else {
            var mode = GlassConfig.barLayoutMode
            if (mode == 0) {
                mode = if (stableTabs % 2 == 1) 2 else 1
            }
            circle = mode == 2
            wantHidden = !circle && (stableTabs % 2 == 1 || stableTabs == 0)
        }
        sCircleMode = circle
        var changed = setMidTabHidden(mid, !circle && wantHidden)
        sPlusHidden = wantHidden
        applyBarSideMargins(host)
        if (legacy.getChildCount() == 0
            || legacy.getChildAt(0) !is ViewGroup
        ) {
            return true
        }
        val row = legacy.getChildAt(0) as ViewGroup
        var hasGap = false
        for (i in 0 until row.getChildCount()) {
            if (row.getChildAt(i) is Space) {
                hasGap = true
                break
            }
        }
        val wantGap = !circle && !wantHidden
        if (wantGap && !hasGap) {
            insertCenterGap(legacy.getContext(), legacy)
            changed = true
        } else if (!wantGap && hasGap) {
            for (i in row.getChildCount() - 1 downTo 0) {
                if (row.getChildAt(i) is Space) {
                    row.removeViewAt(i)
                }
            }
            changed = true
        }
        val den = if (sDensity > 0) sDensity else 3f
        val barH = barV.getHeight()
        val circleSize = if (barH > 0) barH else Math.round(56 * den)
        val circleGap = Math.round(8 * den)
        if (barV.getLayoutParams() is FrameLayout.LayoutParams) {
            val blp = barV.getLayoutParams() as FrameLayout.LayoutParams
            val wantMargin = if (circle) circleSize + circleGap else 0
            if (blp.rightMargin != wantMargin) {
                blp.rightMargin = wantMargin
                barV.setLayoutParams(blp)
                changed = true
            }
        }
        val tabLayoutChanged = applyTabWidths()
        changed = changed or tabLayoutChanged
        if (tabLayoutChanged) {
            reanimateDroplet(legacy)
        }
        if (circle) {
            var glass = sGlassCircleRef?.get()
            if (glass != null && glass.getParent() !== center) {
                glass = null
            }
            if (glass == null && center is ViewGroup) {
                glass = buildGlassCircle(legacy.getContext())
                if (glass != null) {
                    sGlassCircleRef = WeakReference(glass)
                    center.addView(glass, 0,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT))
                    changed = true
                }
            }
            if (glass != null && glass.getVisibility() != View.VISIBLE) {
                glass.setVisibility(View.VISIBLE)
                changed = true
            }
            if (center.getLayoutParams() is FrameLayout.LayoutParams) {
                val clp = center.getLayoutParams() as FrameLayout.LayoutParams
                val wantGravity = Gravity.END or
                        Gravity.CENTER_VERTICAL
                if (clp.width != circleSize || clp.height != circleSize
                    || clp.gravity != wantGravity || clp.leftMargin != 0
                    || clp.topMargin != 0 || clp.rightMargin != 0
                    || clp.bottomMargin != 0
                ) {
                    clp.width = circleSize
                    clp.height = circleSize
                    clp.gravity = wantGravity
                    clp.leftMargin = 0
                    clp.topMargin = 0
                    clp.rightMargin = 0
                    clp.bottomMargin = 0
                    center.setLayoutParams(clp)
                    changed = true
                }
            }
            if (center.getVisibility() != View.VISIBLE) {
                center.setVisibility(View.VISIBLE)
                changed = true
            }
        } else {
            val glass = sGlassCircleRef?.get()
            if (glass != null && glass.getVisibility() != View.GONE) {
                glass.setVisibility(View.GONE)
                changed = true
            }
            val wantVis = if (wantHidden) View.GONE else View.VISIBLE
            if (center.getVisibility() != wantVis) {
                center.setVisibility(wantVis)
                changed = true
            }
        }
        if (changed) {
            row.requestLayout()
            host.requestLayout()
        }
        if (!circle) {
            host.post {
                placeCenterNow(host, legacy, center, 0)
            }
        }
        return changed
    }

    private fun applyOs3BarMode(bar: RadioGroup,
                                tabBar: Os3FloatingBar): Boolean {
        try {
            val host = sHostRef ?: return false
            val center = sCenterRefStatic
            var visibleTabs = 0
            for (i in 0 until bar.getChildCount()) {
                val c = bar.getChildAt(i)
                if (c is RadioButton && c.getVisibility() == View.VISIBLE) {
                    visibleTabs++
                }
            }
            if (visibleTabs == sLastTabs) {
                sStableTabs = visibleTabs
            }
            sLastTabs = visibleTabs
            val stableTabs = if (sStableTabs >= 0) sStableTabs else visibleTabs
            val publishHidden = readPublishHidden(tabBar.getContext())
            val wantHidden = publishHidden || stableTabs % 2 == 1 || stableTabs == 0
            sCircleMode = false
            var changed = setMidTabHidden(sMidTabRef.get(), wantHidden)
            sPlusHidden = wantHidden
            applyBarSideMargins(host)
            if (center != null) {
                val wantVis = if (wantHidden) View.GONE else View.VISIBLE
                if (center.getVisibility() != wantVis) {
                    center.setVisibility(wantVis)
                    changed = true
                }
            }
            changed = layoutOs3Bar(host, tabBar, center) or changed
            if (changed) {
                host.requestLayout()
            }
            return changed
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("os3 bar mode failed", t)
            return false
        }
    }

    private fun setMidTabHidden(mid: View?, hide: Boolean): Boolean {
        if (mid == null) {
            return false
        }
        val hiddenNow = mid.getVisibility() == View.GONE || allChildrenGone(mid)
        if (!hide) {
            if (hiddenNow) {
                mid.setVisibility(View.VISIBLE)
                restoreChildren(mid)
                return true
            }
            return false
        }
        if (!hiddenNow) {
            mid.setVisibility(View.GONE)
            return true
        }
        return false
    }

    private fun layoutOs3Bar(host: ViewGroup, bar: Os3FloatingBar,
                             center: View?): Boolean {
        try {
            val den = host.getResources().getDisplayMetrics().density
            sDensity = den
            var available = host.getWidth()
            if (available <= 0) {
                val parent = host.getParent() as? View
                available = if (parent != null && parent.getWidth() > 0) {
                    parent.getWidth()
                } else {
                    host.getResources().getDisplayMetrics().widthPixels
                }
            }
            val showPlus = center != null && !sPlusHidden
                    && center.getVisibility() != View.GONE
            val rtl = host.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
            val layout = Os3FloatingMetrics.computeLayout(
                available, bar.tabCount, showPlus, den, rtl)
            val barLp = bar.getLayoutParams() as? FrameLayout.LayoutParams
                ?: FrameLayout.LayoutParams(0, 0)
            var changed = bar.setCenterGapVisible(showPlus)
            val barGravity = Gravity.TOP or Gravity.LEFT
            if (barLp.width != layout.barWidthPx
                || barLp.height != layout.barHeightPx
                || barLp.leftMargin != layout.barLeftPx
                || barLp.topMargin != 0
                || barLp.gravity != barGravity
            ) {
                barLp.width = layout.barWidthPx
                barLp.height = layout.barHeightPx
                barLp.leftMargin = layout.barLeftPx
                barLp.topMargin = 0
                barLp.gravity = barGravity
                bar.setLayoutParams(barLp)
                changed = true
            }
            if (center != null) {
                if (center.getElevation() != bar.getElevation()
                    || center.getTranslationZ() != bar.getTranslationZ()
                ) {
                    center.setElevation(bar.getElevation())
                    center.setTranslationZ(bar.getTranslationZ())
                    changed = true
                }
                if (showPlus) {
                    val centerLp = center.getLayoutParams() as? FrameLayout.LayoutParams
                        ?: FrameLayout.LayoutParams(0, 0)
                    if (centerLp.width != layout.plusWidthPx
                        || centerLp.height != layout.plusHeightPx
                        || centerLp.leftMargin != layout.plusLeftPx
                        || centerLp.topMargin != layout.plusTopPx
                        || centerLp.gravity != barGravity
                    ) {
                        centerLp.width = layout.plusWidthPx
                        centerLp.height = layout.plusHeightPx
                        centerLp.leftMargin = layout.plusLeftPx
                        centerLp.topMargin = layout.plusTopPx
                        centerLp.gravity = barGravity
                        center.setLayoutParams(centerLp)
                        changed = true
                    }
                }
            }
            return changed
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("os3 bar layout failed", t)
            return false
        }
    }

    private fun applyOs3HostPadding(host: ViewGroup) {
        val target = computeOs3BottomPadding(host)
        if (host.getPaddingBottom() != target) {
            host.setPadding(host.getPaddingLeft(), host.getPaddingTop(),
                host.getPaddingRight(), target)
        }
        sBasePadBottom = target
        val snap = sSnapshot
        if (snap != null) {
            val contentSnap = snap.content
            if (contentSnap != null && snap.host === host) {
                applyOs3ContentInset(host, contentSnap)
            }
        }
    }

    /**
     * OS3 下每次布局按稳定边界与当前可见主纵向视口更新内容 ABOVE 与滚动补偿：
     * 仅当视口完整可见、占据稳定区域、具伸展能力、与胶囊水平有交集且展开后完整覆盖胶囊时，
     * 才解除 ABOVE 并按展开后视口底边与胶囊顶边的实际重叠计算补偿；否则恢复占位 ABOVE=host.id。
     * 规则仅在值实际变化时写入；padding 按模块/宿主归属与相对基线更新。
     */
    private fun applyOs3ContentInset(host: ViewGroup, contentSnap: ContentSnapshot): Boolean {
        try {
            return applyOs3ContentInsetInternal(host, contentSnap)
        } finally {
            os3SyncBackdrop(host)
        }
    }

    private fun applyOs3ContentInsetInternal(host: ViewGroup, contentSnap: ContentSnapshot): Boolean {
        if (!sTabBarActive || sTabBarRef.get() !is Os3FloatingBar) {
            return false
        }
        val snap = sSnapshot ?: return false
        if (snap.content !== contentSnap || snap.host !== host) {
            return false
        }
        val content = contentSnap.view as? ViewGroup ?: return false
        if (content.getParent() !== snap.root) {
            return false
        }
        if (content.getVisibility() != View.VISIBLE || content.getAlpha() <= 0f) {
            // 内容暂时不可见/透明时保留既有穿底状态，由胶囊取样侧当帧撤帧，
            // 待恢复可见或 alpha 后无需新布局即可继续取样。
            return os3ContentAboveRule(contentSnap) == 0
        }
        val candidates = findOs3MainVerticalViewports(content)
        for (v in candidates) {
            os3TrackHorizontalPager(v, content)
        }
        val capsuleRect = os3CapsuleRectInContent(host, content)
        val stableBottom = os3StableContentBottom(content)
        val density = host.getResources().getDisplayMetrics().density
        val capsuleHeight = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density)
        val hostMargin = (host.getLayoutParams() as? ViewGroup.MarginLayoutParams)
            ?.bottomMargin ?: 0
        val fallbackInset = Math.max(0, capsuleHeight + host.getPaddingBottom()
                + Math.max(0, hostMargin) - content.getPaddingBottom())
        val selected = ArrayList<View>(candidates.size)
        val insets = ArrayList<Int>(candidates.size)
        var fixedInteractionBlocked = false
        if (capsuleRect == null) {
            for (v in candidates) {
                selected.add(v)
                insets.add(fallbackInset)
            }
        } else {
            val capsuleLeft = capsuleRect[0]
            val capsuleTop = capsuleRect[1]
            val capsuleRight = capsuleRect[2]
            val capsuleBottom = capsuleRect[3]
            for (v in candidates) {
                val rect = os3VisibleRectInContent(v, content) ?: continue
                if (rect[2] <= capsuleLeft || rect[0] >= capsuleRight) {
                    continue
                }
                val expanded = os3ExpandedRectInContent(
                    v, content, rect, stableBottom)
                val expandedBottom = expanded[3]
                if (expandedBottom < capsuleBottom) {
                    continue
                }
                val overlap = expandedBottom - capsuleTop
                if (overlap <= 0f) {
                    continue
                }
                selected.add(v)
                insets.add(Math.ceil(overlap.toDouble()).toInt())
            }
            if (selected.isNotEmpty()
                && hasOs3BlockingFixedInteraction(
                    content, capsuleRect, stableBottom, selected)
            ) {
                fixedInteractionBlocked = true
                selected.clear()
                insets.clear()
            }
        }
        if (selected.size > 1) {
            for (i in selected.size - 1 downTo 0) {
                if (os3IsDescendantOfAny(selected[i], selected)) {
                    selected.removeAt(i)
                    insets.removeAt(i)
                }
            }
        }
        if (selected.isEmpty() && !fixedInteractionBlocked
            && os3ShouldHoldStableInset(content, contentSnap)
        ) {
            var holdBlocked = false
            if (capsuleRect != null) {
                val skipTargets = os3ActiveInsetTargets(contentSnap)
                holdBlocked = hasOs3BlockingFixedInteraction(
                    content, capsuleRect, stableBottom, skipTargets)
            }
            if (holdBlocked) {
                fixedInteractionBlocked = true
                os3ClearStableHold()
            } else if (os3BeginStableHold(host)) {
                return true
            }
        }
        os3ClearStableHold()
        val targetSet = HashSet<View>(selected)
        for (v in ArrayList<View>(contentSnap.insetStates.keys)) {
            if (!targetSet.contains(v)) {
                val state = contentSnap.insetStates[v] ?: continue
                restoreInsetValues(v, state)
            }
        }
        if (selected.isEmpty()) {
            setContentAboveRule(contentSnap, host.getId())
            return false
        }
        for (i in selected.indices) {
            val v = selected[i]
            val inset = insets[i]
            if (inset <= 0) {
                val state = contentSnap.insetStates[v]
                if (state != null) {
                    restoreInsetValues(v, state)
                }
            } else {
                applyInsetToTarget(contentSnap, v, inset)
            }
        }
        setContentAboveRule(contentSnap, 0)
        return true
    }

    /**
     * 仅在 OS3 安全穿底生效（内容 ABOVE=0、源可见且有尺寸）时启用胶囊内真实取样；
     * 其余情况立即撤销模糊帧并退回实色 container，避免保留陈旧帧。
     */
    private fun os3SyncBackdrop(host: ViewGroup) {
        val bar = sTabBarRef.get() as? Os3FloatingBar ?: return
        try {
            val snap = sSnapshot
            val contentSnap = snap?.content
            val root = snap?.root
            val content = contentSnap?.view
            if (!sTabBarActive || snap == null || snap.host !== host
                || root == null || contentSnap == null || content == null
                || !bar.isAttachedToWindow || !host.isAttachedToWindow
                || bar.parent !== host
                || content.parent !== root
                || os3ContentAboveRule(contentSnap) != 0
            ) {
                bar.clearBackdrop()
                return
            }
            val tracked = os3ActiveInsetTargets(contentSnap)
            val pager = sOs3HorizontalPagerRef?.get()
            if (pager != null && !tracked.contains(pager)) {
                tracked.add(pager)
            }
            if (!tracked.contains(content)) {
                tracked.add(content)
            }
            bar.configureBackdrop(root, content, snap.videoFull, tracked)
            bar.invalidateBackdropFrame()
        } catch (t: Throwable) {
            try {
                bar.clearBackdrop()
            } catch (ignored: Throwable) {
            }
            LiquidGlassLog.logErr("os3 backdrop sync failed", t)
        }
    }

    private fun setContentAboveRule(contentSnap: ContentSnapshot, above: Int): Boolean {
        val clp = contentSnap.view.getLayoutParams() as? RelativeLayout.LayoutParams
            ?: return false
        if (clp.getRules()[RelativeLayout.ABOVE] == above) {
            return false
        }
        clp.getRules()[RelativeLayout.ABOVE] = above
        contentSnap.ruleModified = true
        contentSnap.view.setLayoutParams(clp)
        return true
    }

    private fun findOs3MainVerticalViewports(content: ViewGroup): List<View> {
        val targets = ArrayList<View>()
        val stack = java.util.ArrayDeque<View>()
        stack.add(content)
        while (stack.isNotEmpty()) {
            val v = stack.removeLast()
            if (v !== content) {
                val known = isOs3KnownVerticalScrollableContent(v)
                val custom = !known && isOs3FallbackVerticalScrollableContent(v)
                if (known || custom) {
                    val useCandidate = known
                            || os3IsViewportClippedBelowHeader(v, content)
                            || !os3CustomHasSingleDirectScrollChild(v)
                    if (useCandidate && isOs3VisibleMainViewport(v, content)) {
                        targets.add(v)
                    }
                    if (!custom) {
                        // 纵向滚动容器：不再深入其内部列表项，避免误改嵌套滚动容器。
                        continue
                    }
                    // 自定义滚动容器：继续向下查找内部标准滚动容器作为后备，
                    // 由最终展开覆盖条件决定使用外层容器还是内部视口。
                }
            }
            if (v is ViewGroup) {
                for (i in v.getChildCount() - 1 downTo 0) {
                    val child = v.getChildAt(i)
                    if (child != null) {
                        stack.add(child)
                    }
                }
            }
        }
        return targets
    }

    private fun isOs3VisibleMainViewport(view: View, content: ViewGroup): Boolean {
        val rect = os3VisibleRectInContent(view, content) ?: return false
        val width = view.getWidth()
        val height = view.getHeight()
        if (width <= 0 || height <= 0) {
            return false
        }
        val visibleWidth = rect[2] - rect[0]
        val visibleHeight = rect[3] - rect[1]
        val horizontalPageClipped = visibleWidth + 1f < width
                && os3IsHorizontallyClippedPage(view, content)
        if (visibleWidth + 1f < width && !horizontalPageClipped) {
            return false
        }
        if (visibleHeight + 1f < height
            && !os3IsViewportClippedBelowHeader(view, content)
        ) {
            return false
        }
        // 稳定区域取 content 父容器（root）的可用区域，不随 ABOVE 导致的 content 高度变化。
        val stableArea = os3StableContentArea(content)
        val effectiveVisibleWidth =
                if (horizontalPageClipped) width.toFloat() else visibleWidth
        val visibleArea = effectiveVisibleWidth * visibleHeight
        if (stableArea > 0f && visibleArea * 4f < stableArea) {
            return false
        }
        return isOs3StretchableViewport(view)
    }

    /**
     * 仅对与主视口/内容同宽的水平分页页面放宽横向裁剪判定：
     * 候选页面自身与横向裁剪祖先都必须具有内容级完整宽度，且祖先可横向滚动
     * 或已有水平滚动偏移；窄横向容器里的窄卡片、离屏页仍走原有拒绝逻辑。
     */
    private fun os3IsHorizontallyClippedPage(view: View, content: ViewGroup): Boolean =
        os3FindHorizontalPagingContainer(view, content, true) != null

    private fun os3FindHorizontalPagingContainer(
        view: View,
        content: ViewGroup,
        requireHorizontalClip: Boolean
    ): ViewGroup? {
        val contentWidth = content.getWidth() - content.getPaddingLeft() - content.getPaddingRight()
        if (contentWidth <= 0 || view.getWidth() + 1 < contentWidth) {
            return null
        }
        var child: View = view
        var parent: ViewGroup? = child.getParent() as? ViewGroup
        while (parent != null && parent !== content) {
            val currentParent = parent
            val parentWidth = currentParent.getWidth() - currentParent.getPaddingLeft() - currentParent.getPaddingRight()
            if (parentWidth + 1 >= contentWidth
                && child.getWidth() + 1 >= contentWidth
            ) {
                val scrollX = currentParent.getScrollX()
                val canScrollHorizontally = try {
                    currentParent.canScrollHorizontally(1)
                            || currentParent.canScrollHorizontally(-1)
                } catch (ignored: Throwable) {
                    false
                }
                if (canScrollHorizontally || scrollX != 0) {
                    if (!requireHorizontalClip) {
                        return currentParent
                    }
                    val childLeft = child.getLeft().toFloat() + child.getTranslationX() - scrollX
                    val childRight = child.getRight().toFloat() + child.getTranslationX() - scrollX
                    if (childLeft < -1f
                        || childRight > currentParent.getWidth() + 1f
                    ) {
                        return currentParent
                    }
                }
            }
            child = currentParent
            parent = currentParent.getParent() as? ViewGroup
        }
        return null
    }

    private fun os3TrackHorizontalPager(view: View, content: ViewGroup) {
        try {
            val pager = os3FindHorizontalPagingContainer(view, content, false)
                    ?: return
            sOs3HorizontalPagerRef = WeakReference(pager)
            sOs3HorizontalPagerScrollX = pager.getScrollX()
        } catch (ignored: Throwable) {
        }
    }

    private fun os3HandleScrollChanged(host: ViewGroup) {
        val pager = sOs3HorizontalPagerRef?.get()
        var pagerChanged = false
        if (pager != null) {
            val scrollX = try {
                pager.getScrollX()
            } catch (ignored: Throwable) {
                null
            }
            if (scrollX != null && scrollX != sOs3HorizontalPagerScrollX) {
                sOs3HorizontalPagerScrollX = scrollX
                pagerChanged = true
            }
        }
        if (pagerChanged || (pager != null && os3NeedsVerticalScrollReapply(host, pager))) {
            os3ScheduleHorizontalReapply(host)
        }
    }

    private fun os3TrackedPagerAligned(pager: View): Boolean {
        if (pager !is ViewGroup) {
            return false
        }
        val pagerWidth = pager.getWidth() - pager.getPaddingLeft() - pager.getPaddingRight()
        if (pagerWidth <= 0) {
            return false
        }
        val scrollX = try {
            pager.getScrollX()
        } catch (ignored: Throwable) {
            return false
        }
        for (i in 0 until pager.getChildCount()) {
            val child = pager.getChildAt(i) ?: continue
            if (child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0f) {
                continue
            }
            val origin = child.getLeft().toFloat() + child.getTranslationX() -
                    pager.getPaddingLeft()
            if (Math.abs(origin - scrollX) <= 1f) {
                return true
            }
        }
        return false
    }

    private fun os3NeedsVerticalScrollReapply(host: ViewGroup, pager: View): Boolean {
        val snap = sSnapshot ?: return false
        if (snap.host !== host) {
            return false
        }
        val contentSnap = snap.content ?: return false
        val content = contentSnap.view as? ViewGroup ?: return false
        if (!os3IsVisibleDescendantView(pager, content)) {
            return false
        }
        if (!os3TrackedPagerAligned(pager)) {
            return false
        }
        return os3ContentAboveRule(contentSnap) != 0
    }

    private fun os3ScheduleHorizontalReapply(host: ViewGroup) {
        if (sOs3ScrollReapply != null) {
            return
        }
        val runnable = object : Runnable {
            override fun run() {
                if (sOs3ScrollReapply !== this) {
                    return
                }
                sOs3ScrollReapply = null
                sOs3ScrollReapplyHost = null
                if (sHostRef !== host || sSnapshot?.host !== host) {
                    return
                }
                try {
                    applyOs3HostPadding(host)
                } catch (t: Throwable) {
                    LiquidGlassLog.logErr("os3 horizontal reapply failed", t)
                }
            }
        }
        sOs3ScrollReapply = runnable
        sOs3ScrollReapplyHost = WeakReference(host)
        try {
            host.post(runnable)
        } catch (ignored: Throwable) {
            sOs3ScrollReapply = null
            sOs3ScrollReapplyHost = null
        }
    }

    private fun os3ContentAboveRule(contentSnap: ContentSnapshot): Int {
        val clp = contentSnap.view.getLayoutParams() as? RelativeLayout.LayoutParams
                ?: return -1
        return clp.getRules()[RelativeLayout.ABOVE]
    }

    private fun os3IsVisibleDescendantView(view: View, ancestor: View): Boolean {
        var current: View? = view
        while (current != null) {
            if (current.getVisibility() != View.VISIBLE || current.getAlpha() <= 0f) {
                return false
            }
            if (current === ancestor) {
                return true
            }
            current = current.getParent() as? View
        }
        return false
    }

    private fun os3IsPotentialVerticalScrollContainer(view: View): Boolean {
        if (isOs3KnownVerticalScrollableContent(view)) {
            return true
        }
        if (view is ViewGroup && os3IsNestedScrollWrapper(view)) {
            return true
        }
        var cls: Class<*>? = view.javaClass
        while (cls != null && cls != View::class.java && cls != ViewGroup::class.java) {
            when (cls.name) {
                "androidx.recyclerview.widget.RecyclerView",
                "androidx.core.widget.NestedScrollView",
                "android.widget.ScrollView",
                "android.widget.ListView",
                "android.widget.GridView",
                "android.widget.AbsListView" -> return true
            }
            cls = cls.superclass
        }
        return false
    }

    private fun os3IsLoadingSignalView(view: View): Boolean {
        val names = ArrayList<String>(2)
        try {
            val simple = view.javaClass.simpleName
            if (simple.isNotEmpty()) {
                names.add(simple)
            }
        } catch (ignored: Throwable) {
        }
        try {
            val rawId = view.getId()
            if (rawId != View.NO_ID) {
                names.add(view.getResources().getResourceEntryName(rawId))
            }
        } catch (ignored: Throwable) {
        }
        for (name in names) {
            val lower = name.lowercase(java.util.Locale.US)
            if (lower.contains("loading") || lower.contains("progress") ||
                lower.contains("skeleton") || lower.contains("shimmer")
            ) {
                return true
            }
        }
        return false
    }

    private fun os3PageHasVisibleLoadingSignal(
        root: View,
        visibilityVisible: Boolean = true,
        alphaPositive: Boolean = true
    ): Boolean {
        val visible = visibilityVisible && root.getVisibility() == View.VISIBLE
        val alphaOk = alphaPositive && root.getAlpha() > 0f
        if (!visible || !alphaOk) {
            return false
        }
        if (root.getWidth() > 0 && root.getHeight() > 0
            && os3IsLoadingSignalView(root)
        ) {
            return true
        }
        if (root is ViewGroup) {
            for (i in 0 until root.getChildCount()) {
                val child = root.getChildAt(i) ?: continue
                if (os3PageHasVisibleLoadingSignal(child, visible, alphaOk)) {
                    return true
                }
            }
        }
        return false
    }

    private fun os3ViewSubtreeHasUnmeasuredScroll(
        root: View,
        loadingSignal: Boolean,
        visibilityVisible: Boolean = true,
        alphaVisible: Boolean = true
    ): Boolean {
        val visible = visibilityVisible && root.getVisibility() == View.VISIBLE
        val alphaOk = alphaVisible && root.getAlpha() > 0f
        if (!visible && !loadingSignal) {
            // 无可见加载信号时，GONE/INVISIBLE 子树内的空占位不触发保持。
            return false
        }
        val potential = os3IsPotentialVerticalScrollContainer(root)
        if (potential && root.getWidth() > 0 && root.getHeight() > 0
            && visible && alphaOk
            && (isOs3KnownVerticalScrollableContent(root)
                || isOs3FallbackVerticalScrollableContent(root))
        ) {
            // 已进入可见有尺寸纵向滚动视口：其内部隐藏/0x0 占位不属于主内容未就绪。
            return false
        }
        if (potential && root.getWidth() <= 0 && root.getHeight() <= 0
            && (visible || loadingSignal)
        ) {
            return true
        }
        // 仅可见或存在可见加载信号时穿过隐藏容器，0x0 主滚动容器视为未就绪；
        // 已测量/离屏/横向容器及静态页无加载信号的 GONE 空容器不触发。
        if (root is ViewGroup) {
            for (i in 0 until root.getChildCount()) {
                val child = root.getChildAt(i) ?: continue
                if (os3ViewSubtreeHasUnmeasuredScroll(
                        child, loadingSignal, visible, alphaOk)) {
                    return true
                }
            }
        }
        return false
    }

    private fun os3ActiveInsetTargets(contentSnap: ContentSnapshot): ArrayList<View> {
        val active = ArrayList<View>()
        for ((view, state) in contentSnap.insetStates) {
            if (state.ownsPadding || state.clipApplied) {
                active.add(view)
            }
        }
        return active
    }

    /**
     * 水平分页切换尾段/目标页尚未测量完成时（如 fresh 首次打开动态页，
     * outgoing 页只剩边角且 incoming 页滚动容器仍为 0x0），保持上一稳定解锁状态，
     * 避免 selected 暂空时把 ABOVE 回退为 host.id 形成瞬态白带；绑定到同一可见 pager
     * 中仍有效的旧 inset 目标，并以页实际位置判断是否处于切换偏移，排除无关 0x0 占位
     * 和离屏/隐藏旧页；目标页对齐且无待测量滚动子树时立即释放/回退。
     */
    private fun os3ShouldHoldStableInset(
        content: ViewGroup,
        contentSnap: ContentSnapshot
    ): Boolean {
        if (os3ContentAboveRule(contentSnap) != 0) {
            return false
        }
        val pager = sOs3HorizontalPagerRef?.get() ?: return false
        if (!os3IsVisibleDescendantView(pager, content)) {
            return false
        }
        if (pager !is ViewGroup) {
            return false
        }
        var hasValidOldTarget = false
        for ((view, state) in contentSnap.insetStates) {
            if (!state.ownsPadding && !state.clipApplied) {
                continue
            }
            if (view === content || view === pager) {
                continue
            }
            if (os3IsVisibleDescendantView(view, pager)) {
                hasValidOldTarget = true
                break
            }
        }
        if (!hasValidOldTarget) {
            return false
        }
        val pagerWidth = pager.getWidth() - pager.getPaddingLeft() - pager.getPaddingRight()
        if (pagerWidth <= 0) {
            return false
        }
        val scrollX = try {
            pager.getScrollX()
        } catch (ignored: Throwable) {
            return false
        }
        var hasVisiblePage = false
        var atPageOrigin = false
        var alignedChild: View? = null
        for (i in 0 until pager.getChildCount()) {
            val child = pager.getChildAt(i) ?: continue
            if (child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0f) {
                continue
            }
            hasVisiblePage = true
            val origin = child.getLeft().toFloat() + child.getTranslationX() - pager.getPaddingLeft()
            if (Math.abs(origin - scrollX) <= 1f) {
                atPageOrigin = true
                alignedChild = child
            }
            val localLeft = child.getLeft().toFloat() + child.getTranslationX() - scrollX
            val localRight = child.getRight().toFloat() + child.getTranslationX() - scrollX
            if (localRight <= 0f || localLeft >= pagerWidth.toFloat()) {
                continue
            }
            if (child.getWidth() <= 0 || child.getHeight() <= 0) {
                return true
            }
            if (os3ViewSubtreeHasUnmeasuredScroll(
                    child, os3PageHasVisibleLoadingSignal(child))) {
                return true
            }
        }
        if (!hasVisiblePage) {
            return false
        }
        if (!atPageOrigin) {
            return true
        }
        val aligned = alignedChild ?: return false
        return os3AlignedPageHasTransientClippedOldTarget(content, contentSnap, aligned)
    }

    private fun os3AlignedPageHasTransientClippedOldTarget(
        content: ViewGroup,
        contentSnap: ContentSnapshot,
        alignedPage: View
    ): Boolean {
        for ((view, state) in contentSnap.insetStates) {
            if (!state.ownsPadding && !state.clipApplied) {
                continue
            }
            if (view === content) {
                continue
            }
            if (!os3IsVisibleDescendantView(view, alignedPage)) {
                continue
            }
            val viewHeight = view.getHeight()
            if (viewHeight <= 0) {
                continue
            }
            val rect = os3VisibleRectInContent(view, content) ?: continue
            val visibleHeight = rect[3] - rect[1]
            if (visibleHeight > 0f && visibleHeight + 1f < viewHeight) {
                // 纵向滚到底/回弹期间旧主视口短暂被内容底边或容器高度变化裁剪，
                // 但 pager 已对齐且旧目标仍可见；有限保持，待几何恢复后重判解锁。
                return true
            }
        }
        return false
    }

    private fun os3BeginStableHold(host: ViewGroup): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (sOs3HoldStartedAt == 0L) {
            sOs3HoldStartedAt = now
        }
        val elapsed = now - sOs3HoldStartedAt
        if (elapsed >= OS3_STABLE_HOLD_TIMEOUT_MS) {
            os3ClearStableHold()
            return false
        }
        if (sOs3HoldRecheck == null) {
            val delay = OS3_STABLE_HOLD_TIMEOUT_MS - elapsed
            val runnable = object : Runnable {
                override fun run() {
                    if (sOs3HoldRecheck !== this) {
                        return
                    }
                    sOs3HoldRecheck = null
                    sOs3HoldRecheckHost = null
                    if (sHostRef !== host || sSnapshot?.host !== host) {
                        return
                    }
                    try {
                        applyOs3HostPadding(host)
                    } catch (t: Throwable) {
                        LiquidGlassLog.logErr("os3 hold recheck failed", t)
                    }
                }
            }
            sOs3HoldRecheck = runnable
            sOs3HoldRecheckHost = WeakReference(host)
            try {
                host.postDelayed(runnable, delay)
            } catch (ignored: Throwable) {
                sOs3HoldRecheck = null
                sOs3HoldRecheckHost = null
                os3ClearStableHold()
                return false
            }
        }
        return true
    }

    private fun os3ClearStableHold() {
        sOs3HoldStartedAt = 0L
        val pending = sOs3HoldRecheck
        val host = sOs3HoldRecheckHost?.get()
        sOs3HoldRecheck = null
        sOs3HoldRecheckHost = null
        if (pending != null && host != null) {
            try {
                host.removeCallbacks(pending)
            } catch (ignored: Throwable) {
            }
        }
    }

    private fun os3StableContentArea(content: ViewGroup): Float {
        val root = content.getParent() as? ViewGroup ?: content
        val width = maxOf(0, root.getWidth()
                - root.getPaddingLeft() - root.getPaddingRight()).toFloat()
        val height = maxOf(0, root.getHeight()
                - root.getPaddingTop() - root.getPaddingBottom()).toFloat()
        return width * height
    }

    private fun os3StableContentBottom(content: ViewGroup): Float {
        val root = content.getParent() as? ViewGroup
                ?: return content.getHeight().toFloat()
        return (root.getHeight() - root.getPaddingBottom()).toFloat()
                - content.getTop() - content.getTranslationY()
                - content.getPaddingBottom()
    }

    /**
     * 候选滚动视口位于可见头部下方、底部被父容器裁剪时（如 CoordinatorLayout/
     * AppBarLayout 的可滚动内容页），露出的部分就是实际主视口；要求裁剪祖先内
     * 确实存在位于路径子视图上方的可见头部，避免放行普通的局部/隐藏列表。
     */
    private fun os3IsViewportClippedBelowHeader(view: View, content: ViewGroup): Boolean =
        os3FindHeaderClipParent(view, content) != null

    private fun os3FindHeaderClipParent(view: View, content: ViewGroup): ViewGroup? {
        var child: View = view
        var parent: ViewGroup? = child.getParent() as? ViewGroup
        while (parent != null) {
            val currentParent = parent
            if (currentParent === content) {
                break
            }
            val parentHeight = currentParent.getHeight()
            val childTop = child.getTop().toFloat() + child.getTranslationY()
            val childBottom = child.getBottom().toFloat() + child.getTranslationY()
            if (childBottom > parentHeight + 1f && childTop >= -1f
                && childTop < parentHeight - 1f
            ) {
                val childLeft = child.getLeft().toFloat() + child.getTranslationX()
                val childRight = child.getRight().toFloat() + child.getTranslationX()
                for (i in 0 until currentParent.getChildCount()) {
                    val sibling = currentParent.getChildAt(i) ?: continue
                    if (sibling === child || sibling.getVisibility() != View.VISIBLE
                        || sibling.getAlpha() <= 0f
                    ) {
                        continue
                    }
                    val sibTop = sibling.getTop().toFloat() + sibling.getTranslationY()
                    val sibBottom = sibling.getBottom().toFloat() + sibling.getTranslationY()
                    val sibLeft = sibling.getLeft().toFloat() + sibling.getTranslationX()
                    val sibRight = sibling.getRight().toFloat() + sibling.getTranslationX()
                    if (sibLeft >= sibRight || sibTop >= sibBottom
                        || sibBottom <= 0f || sibBottom > childTop + 1f
                        || sibRight <= childLeft || sibLeft >= childRight
                    ) {
                        continue
                    }
                    if (sibBottom >= childTop - 1f && sibTop < childTop) {
                        return currentParent
                    }
                }
            }
            child = currentParent
            parent = currentParent.getParent() as? ViewGroup
        }
        return null
    }

    private fun isOs3StretchableViewport(view: View): Boolean {
        if (view.canScrollVertically(1) || view.canScrollVertically(-1)) {
            return true
        }
        if (view !is ViewGroup || view.getChildCount() == 0) {
            return false
        }
        val viewportBottom = view.getHeight() - view.getPaddingBottom()
        for (i in 0 until view.getChildCount()) {
            val child = view.getChildAt(i)
            if (child.getVisibility() == View.VISIBLE
                && child.getBottom() >= viewportBottom - 1
            ) {
                return true
            }
        }
        return false
    }

    private fun os3CapsuleRectInContent(host: ViewGroup, content: ViewGroup): FloatArray? {
        val bar = sTabBarRef.get() as? Os3FloatingBar ?: return null
        if (host.getHeight() <= 0 || content.getHeight() <= 0
            || bar.getWidth() <= 0 || bar.getHeight() <= 0
        ) {
            return null
        }
        val dx = host.getLeft() + host.getTranslationX() -
                content.getLeft() - content.getTranslationX()
        val dy = host.getTop() + host.getTranslationY() -
                content.getTop() - content.getTranslationY()
        val barLeft = dx + bar.getLeft() + bar.getTranslationX()
        val barTop = dy + bar.getTop() + bar.getTranslationY()
        val barRight = dx + bar.getRight() + bar.getTranslationX()
        val barBottom = dy + bar.getBottom() + bar.getTranslationY()
        return floatArrayOf(barLeft, barTop, barRight, barBottom)
    }

    private class Os3LinearChildSpec(
        val view: View,
        val weight: Float,
        val baseHeight: Int,
        val topMargin: Int,
        val bottomMargin: Int
    )

    private fun os3VerticalLinearChildExpansion(
        parent: LinearLayout,
        child: View,
        delta: Float
    ): FloatArray {
        val specs = ArrayList<Os3LinearChildSpec>(parent.getChildCount())
        var sumWeight = 0f
        var baseTotal = parent.getPaddingTop() + parent.getPaddingBottom()
        for (i in 0 until parent.getChildCount()) {
            val sibling = parent.getChildAt(i)
            if (sibling.getVisibility() == View.GONE) {
                continue
            }
            val lp = sibling.getLayoutParams() as? LinearLayout.LayoutParams
            val weight = if (lp != null && lp.weight > 0f) lp.weight else 0f
            val baseHeight = when {
                weight > 0f && lp?.height == 0 -> 0
                weight > 0f && lp != null && lp.height > 0 -> lp.height
                else -> sibling.getHeight()
            }
            val margins = sibling.getLayoutParams() as? ViewGroup.MarginLayoutParams
            val topMargin = margins?.topMargin ?: 0
            val bottomMargin = margins?.bottomMargin ?: 0
            specs.add(Os3LinearChildSpec(sibling, weight, baseHeight,
                topMargin, bottomMargin))
            sumWeight += weight
            baseTotal += topMargin + baseHeight + bottomMargin
        }
        val childSpec = specs.firstOrNull { it.view === child }
            ?: return floatArrayOf(0f, 0f)
        if (sumWeight <= 0f) {
            val lp = child.getLayoutParams()
            return if (lp != null
                && lp.height == ViewGroup.LayoutParams.MATCH_PARENT
            ) {
                floatArrayOf(delta, delta)
            } else {
                floatArrayOf(0f, 0f)
            }
        }
        val explicitWeightSum = parent.getWeightSum()
        val weightSum = if (explicitWeightSum > 0f) explicitWeightSum else sumWeight
        val currentHeight = os3SimulateLinearChild(
            parent, specs, childSpec, parent.getHeight(), baseTotal, weightSum)
        val futureParentHeight = Math.round(parent.getHeight() + delta)
        val futureHeight = os3SimulateLinearChild(
            parent, specs, childSpec, futureParentHeight, baseTotal, weightSum)
        return floatArrayOf(
            (futureHeight[0] - currentHeight[0]).toFloat(),
            (futureHeight[1] - currentHeight[1]).toFloat()
        )
    }

    private fun os3SimulateLinearChild(
        parent: LinearLayout,
        specs: List<Os3LinearChildSpec>,
        target: Os3LinearChildSpec,
        parentHeight: Int,
        baseTotal: Int,
        totalWeight: Float
    ): IntArray {
        var remainingExcess = parentHeight - baseTotal
        var remainingWeightSum = totalWeight
        var placed = parent.getPaddingTop()
        for (spec in specs) {
            var height = spec.baseHeight
            if (spec.weight > 0f && remainingWeightSum > 0f) {
                val share = (spec.weight * remainingExcess / remainingWeightSum).toInt()
                height += share
                remainingExcess -= share
                remainingWeightSum -= spec.weight
            }
            placed += spec.topMargin
            val bottom = placed + height
            if (spec === target) {
                return intArrayOf(height, bottom)
            }
            placed = bottom + spec.bottomMargin
        }
        return intArrayOf(target.view.getHeight(), target.view.getBottom())
    }

    private fun os3ExpandedRectInContent(
        view: View,
        content: ViewGroup,
        rect: FloatArray,
        stableBottom: Float
    ): FloatArray {
        val currentBottom = maxOf(0, content.getHeight()
                - content.getPaddingBottom()).toFloat()
        val totalDelta = stableBottom - currentBottom
        if (totalDelta <= 0f) {
            return rect
        }
        val clipParent = os3FindHeaderClipParent(view, content)
        if (clipParent != null) {
            var expandedBottom = maxOf(rect[3], minOf(stableBottom,
                rect[3] + totalDelta))
            val clipRect = os3VisibleRectInContent(clipParent, content)
            if (clipRect != null) {
                val clipExpandedBottom = os3ExpandedRectInContent(
                    clipParent, content, clipRect, stableBottom)[3]
                expandedBottom = minOf(expandedBottom,
                    maxOf(clipRect[3], clipExpandedBottom))
            }
            // 窗口自身（含固定高度子项）在解除占位后的实际可达底边也必须限制预测，
            // 避免固定高列表因祖先能增高而被误判为覆盖胶囊。
            val actualRect = os3UnclippedRectInContent(view, content)
            if (actualRect != null) {
                val ownExpandedBottom = os3ExpandedByPath(
                    view, content, actualRect, stableBottom)[3]
                expandedBottom = minOf(expandedBottom,
                    maxOf(actualRect[3], ownExpandedBottom))
            }
            return floatArrayOf(rect[0], rect[1], rect[2],
                maxOf(rect[3], expandedBottom))
        }
        return os3ExpandedByPath(view, content, rect, stableBottom)
    }

    private fun os3ExpandedByPath(
        view: View,
        content: ViewGroup,
        rect: FloatArray,
        stableBottom: Float
    ): FloatArray {
        val currentBottom = maxOf(0, content.getHeight()
                - content.getPaddingBottom()).toFloat()
        val totalDelta = stableBottom - currentBottom
        if (totalDelta <= 0f) {
            return rect
        }
        val path = ArrayList<View>()
        var current: View? = view
        while (current != null && current !== content) {
            path.add(current)
            current = current.getParent() as? View
        }
        if (current !== content) {
            return rect
        }
        path.reverse()
        var delta = totalDelta
        var parentTopShift = 0f
        var viewTopShift = 0f
        var viewBottomShift = 0f
        for (child in path) {
            val parent = child.getParent() as? ViewGroup ?: return rect
            val lp = child.getLayoutParams() ?: return rect
            var heightDelta = 0f
            var bottomLocalShift = 0f
            if (parent is LinearLayout
                && parent.getOrientation() == LinearLayout.VERTICAL
            ) {
                val linear = os3VerticalLinearChildExpansion(parent, child, delta)
                heightDelta = linear[0]
                bottomLocalShift = linear[1]
            } else if (parent is FrameLayout) {
                if (lp.height == ViewGroup.LayoutParams.MATCH_PARENT
                    || (lp.height == ViewGroup.LayoutParams.WRAP_CONTENT
                            && os3FrameChildFillsParentHeight(child, parent))
                ) {
                    heightDelta = delta
                    bottomLocalShift = delta
                } else {
                    val rawGravity = (lp as? FrameLayout.LayoutParams)?.gravity
                            ?: Gravity.TOP
                    val gravity = if (rawGravity == -1) Gravity.TOP else rawGravity
                    bottomLocalShift = when (gravity and Gravity.VERTICAL_GRAVITY_MASK) {
                        Gravity.BOTTOM -> delta
                        Gravity.CENTER_VERTICAL -> delta / 2f
                        else -> 0f
                    }
                }
            } else if (parent is RelativeLayout) {
                if (lp.height == ViewGroup.LayoutParams.MATCH_PARENT) {
                    heightDelta = delta
                    bottomLocalShift = delta
                } else {
                    val rules = (lp as? RelativeLayout.LayoutParams)?.getRules()
                    bottomLocalShift = when {
                        rules != null && (rules[RelativeLayout.ALIGN_PARENT_BOTTOM] != 0
                                || rules[RelativeLayout.ALIGN_BOTTOM] != 0) -> delta
                        rules != null && (rules[RelativeLayout.CENTER_VERTICAL] != 0
                                || rules[RelativeLayout.CENTER_IN_PARENT] != 0) ->
                            delta / 2f
                        else -> 0f
                    }
                }
            } else if (lp.height == ViewGroup.LayoutParams.MATCH_PARENT) {
                heightDelta = delta
                bottomLocalShift = delta
            }
            val absBottomShift = parentTopShift + bottomLocalShift
            val absTopShift = absBottomShift - heightDelta
            viewTopShift = absTopShift
            viewBottomShift = absBottomShift
            parentTopShift = absTopShift
            delta = heightDelta
        }
        return floatArrayOf(rect[0], rect[1] + viewTopShift,
            rect[2], rect[3] + viewBottomShift)
    }

    /**
     * 仅对具备明确伸展依据的页面级联动/刷新包装（如 SmartRefreshLayout(wrap)
     * → 直接子项 MATCH_PARENT 填满它）建立“随父增长”预测；普通 WRAP_CONTENT
     * 滚动容器（如 ScrollView）以及普通基础布局包装（如 FrameLayout）按自身
     * 测量结果处理，不能仅凭当前满高或 MATCH_PARENT 子项被推定随父增长。
     */
    private fun os3FrameChildFillsParentHeight(
        child: View,
        parent: FrameLayout
    ): Boolean {
        if (child !is ViewGroup || isOs3VerticalScrollableContent(child)
            || !os3IsNestedScrollWrapper(child)
        ) {
            return false
        }
        try {
            if (child.canScrollHorizontally(1) || child.canScrollHorizontally(-1)) {
                return false
            }
        } catch (ignored: Throwable) {
        }
        val childHeight = child.getHeight()
        val available = parent.getHeight() - parent.getPaddingTop()
                - parent.getPaddingBottom()
        if (childHeight <= 0 || available <= 0) {
            return false
        }
        val margins = child.getLayoutParams() as? ViewGroup.MarginLayoutParams
        val verticalMargins = (margins?.topMargin ?: 0)
                + (margins?.bottomMargin ?: 0)
        if (childHeight + verticalMargins < available - 1) {
            return false
        }
        var hasMatchParentFillChild = false
        val wrapperAvailable = child.getHeight()
                - child.getPaddingTop() - child.getPaddingBottom()
        if (wrapperAvailable <= 0) {
            return false
        }
        for (i in 0 until child.getChildCount()) {
            val direct = child.getChildAt(i) ?: continue
            if (direct.getVisibility() == View.GONE) {
                continue
            }
            val directLp = direct.getLayoutParams() ?: continue
            if (directLp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                continue
            }
            val directMargins = directLp as? ViewGroup.MarginLayoutParams
            val directVerticalMargins = (directMargins?.topMargin ?: 0)
                    + (directMargins?.bottomMargin ?: 0)
            if (direct.getHeight() + directVerticalMargins
                >= wrapperAvailable - 1
            ) {
                hasMatchParentFillChild = true
                break
            }
        }
        return hasMatchParentFillChild
    }

    /**
     * 判断包装是否自身声明了嵌套滚动父/子回调（SmartRefreshLayout 等联动/
     * 刷新包装会覆写 onStartNestedScroll/onNestedPreScroll/onNestedScroll 等），
     * 普通 FrameLayout 等基础布局容器不会声明这些回调。
     */
    private fun os3IsNestedScrollWrapper(view: View): Boolean {
        val type = view.javaClass
        val cached = sOs3NestedScrollWrapperCache[type]
        if (cached != null) {
            return cached
        }
        val callbackNames = HashSet<String>()
        var cls: Class<*>? = type
        var result = false
        while (cls != null && cls != ViewGroup::class.java && cls != View::class.java) {
            val methods = try {
                cls.declaredMethods
            } catch (ignored: Throwable) {
                emptyArray<Method>()
            }
            for (method in methods) {
                when (method.name) {
                    "onStartNestedScroll", "onNestedScrollAccepted",
                    "onNestedPreScroll", "onNestedScroll",
                    "onStopNestedScroll", "onNestedFling",
                    "onNestedPreFling" -> callbackNames.add(method.name)
                }
            }
            if (callbackNames.size >= 2) {
                result = true
                break
            }
            cls = cls.superclass
        }
        sOs3NestedScrollWrapperCache[type] = result
        return result
    }

    private fun hasOs3BlockingFixedInteraction(
        content: ViewGroup,
        capsuleRect: FloatArray,
        stableBottom: Float,
        candidates: List<View>
    ): Boolean {
        val stack = java.util.ArrayDeque<View>()
        stack.add(content)
        while (stack.isNotEmpty()) {
            val v = stack.removeLast()
            // 选中的目标或标准纵向滚动容器整体跳过；未选中的自定义包装继续向下，
            // 检查其内部滚动容器之外的固定可点兄弟视图。
            if (v !== content
                && (candidates.contains(v)
                        || isOs3KnownVerticalScrollableContent(v))
            ) {
                continue
            }
            if (v !== content && (v.isClickable || v.isLongClickable)
                && !os3IsAncestorOfAny(v, candidates)
            ) {
                val rect = os3VisibleRectInContent(v, content) ?: continue
                val expanded = os3ExpandedRectInContent(
                    v, content, rect, stableBottom)
                if (expanded[2] > capsuleRect[0] && expanded[0] < capsuleRect[2]
                    && expanded[3] > capsuleRect[1] && expanded[1] < capsuleRect[3]
                ) {
                    return true
                }
            }
            if (v is ViewGroup) {
                for (i in v.getChildCount() - 1 downTo 0) {
                    val child = v.getChildAt(i)
                    if (child != null) {
                        stack.add(child)
                    }
                }
            }
        }
        return false
    }

    private fun os3IsAncestorOfAny(view: View, candidates: List<View>): Boolean {
        for (target in candidates) {
            var parent = target.getParent() as? View
            while (parent != null) {
                if (parent === view) {
                    return true
                }
                parent = parent.getParent() as? View
            }
        }
        return false
    }

    private fun os3VisibleRectInContent(
        view: View,
        content: ViewGroup
    ): FloatArray? = os3RectInContent(view, content, true)

    private fun os3UnclippedRectInContent(
        view: View,
        content: ViewGroup
    ): FloatArray? = os3RectInContent(view, content, false)

    private fun os3RectInContent(
        view: View,
        content: ViewGroup,
        clipToParents: Boolean
    ): FloatArray? {
        var current: View? = view
        while (current != null && current !== content) {
            if (current.getVisibility() != View.VISIBLE || current.getAlpha() <= 0f) {
                return null
            }
            current = current.getParent() as? View
        }
        if (current !== content) {
            return null
        }
        var ancestor: View? = content
        while (ancestor != null) {
            if (ancestor.getVisibility() != View.VISIBLE || ancestor.getAlpha() <= 0f) {
                return null
            }
            ancestor = ancestor.getParent() as? View
        }
        val width = view.getWidth()
        val height = view.getHeight()
        if (width <= 0 || height <= 0) {
            return null
        }
        var left = view.getLeft().toFloat() + view.getTranslationX()
        var top = view.getTop().toFloat() + view.getTranslationY()
        var right = left + width
        var bottom = top + height
        var parent: View? = view.getParent() as? View
        while (parent != null) {
            left -= parent.getScrollX()
            right -= parent.getScrollX()
            top -= parent.getScrollY()
            bottom -= parent.getScrollY()
            if (clipToParents) {
                val clipLeft = if (parent === content) parent.getPaddingLeft().toFloat() else 0f
                val clipTop = if (parent === content) parent.getPaddingTop().toFloat() else 0f
                val clipRight = parent.getWidth().toFloat() -
                        (if (parent === content) parent.getPaddingRight().toFloat() else 0f)
                val clipBottom = parent.getHeight().toFloat() -
                        (if (parent === content) parent.getPaddingBottom().toFloat() else 0f)
                left = maxOf(left, clipLeft)
                top = maxOf(top, clipTop)
                right = minOf(right, clipRight)
                bottom = minOf(bottom, clipBottom)
                if (left >= right || top >= bottom) {
                    return null
                }
            }
            if (parent === content) {
                break
            }
            left += parent.getLeft() + parent.getTranslationX()
            right += parent.getLeft() + parent.getTranslationX()
            top += parent.getTop() + parent.getTranslationY()
            bottom += parent.getTop() + parent.getTranslationY()
            parent = parent.getParent() as? View
        }
        if (parent !== content) {
            return null
        }
        return floatArrayOf(left, top, right, bottom)
    }

    private fun applyInsetToTarget(contentSnap: ContentSnapshot, v: View, inset: Int) {
        val group = v as? ViewGroup
        val existing = contentSnap.insetStates[v]
        val state: InsetState = if (existing != null) {
            existing
        } else {
            val base = v.getPaddingBottom()
            // 统一基线语义：宿主 padding 与所需遮挡量取较大值，不重复叠加。
            val created = InsetState(base,
                group?.getClipToPadding() ?: false)
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                }

                override fun onViewDetachedFromWindow(view: View) {
                    restoreInsetValues(view, created)
                }
            }
            created.detachListener = listener
            v.addOnAttachStateChangeListener(listener)
            contentSnap.insetStates[v] = created
            created
        }
        val current = v.getPaddingBottom()
        if (!state.ownsPadding || current != state.lastWrittenPaddingBottom) {
            // 宿主/其它来源写入了新的值：视为新基线并释放归属，不按增减推断来源。
            state.ownsPadding = false
            state.hostBaselinePaddingBottom = current
        }
        val required = maxOf(state.hostBaselinePaddingBottom, inset)
        if (required != current) {
            setRelativeBottomPadding(v, required)
            state.ownsPadding = true
            state.lastWrittenPaddingBottom = required
        } else if (state.ownsPadding) {
            state.lastWrittenPaddingBottom = required
        }
        if (group != null && !state.clipApplied) {
            if (state.originalClipToPadding && group.getClipToPadding()) {
                group.setClipToPadding(false)
                state.clipApplied = true
                state.lastWrittenClipToPadding = false
            }
        }
    }

    private fun setRelativeBottomPadding(view: View, bottom: Int) {
        if (view.isPaddingRelative()) {
            view.setPaddingRelative(view.getPaddingStart(), view.getPaddingTop(),
                view.getPaddingEnd(), bottom)
        } else {
            view.setPadding(view.getPaddingLeft(), view.getPaddingTop(),
                view.getPaddingRight(), bottom)
        }
    }

    private fun restoreInsetValues(v: View, state: InsetState): Boolean {
        var ok = true
        try {
            if (state.ownsPadding
                && v.getPaddingBottom() == state.lastWrittenPaddingBottom
                && v.getPaddingBottom() != state.hostBaselinePaddingBottom
            ) {
                setRelativeBottomPadding(v, state.hostBaselinePaddingBottom)
            }
            state.ownsPadding = false
            val group = v as? ViewGroup
            if (state.clipApplied && group != null
                && group.getClipToPadding() == state.lastWrittenClipToPadding
            ) {
                group.setClipToPadding(state.originalClipToPadding)
            }
            state.clipApplied = false
            state.lastWrittenClipToPadding = state.originalClipToPadding
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("restore os3 content inset failed", t)
            ok = false
        }
        return ok
    }

    private fun releaseInsetState(
        contentSnap: ContentSnapshot,
        v: View,
        state: InsetState
    ): Boolean {
        if (!restoreInsetValues(v, state)) {
            return false
        }
        state.detachListener?.let { v.removeOnAttachStateChangeListener(it) }
        state.detachListener = null
        contentSnap.insetStates.remove(v)
        return true
    }

    private fun discardContentInsets(contentSnap: ContentSnapshot?) {
        if (contentSnap == null) {
            return
        }
        for (v in ArrayList<View>(contentSnap.insetStates.keys)) {
            val state = contentSnap.insetStates[v] ?: continue
            restoreInsetValues(v, state)
            state.detachListener?.let { v.removeOnAttachStateChangeListener(it) }
            state.detachListener = null
        }
        contentSnap.insetStates.clear()
    }

    private fun restoreContentInsets(contentSnap: ContentSnapshot): Boolean {
        var ok = true
        for (v in ArrayList<View>(contentSnap.insetStates.keys)) {
            val state = contentSnap.insetStates[v] ?: continue
            if (!releaseInsetState(contentSnap, v, state)) {
                ok = false
            }
        }
        return ok
    }

    private fun isOs3KnownVerticalScrollableContent(view: View): Boolean {
        var recycler = false
        var cls: Class<*>? = view.javaClass
        while (cls != null && cls != View::class.java && cls != ViewGroup::class.java) {
            when (cls.name) {
                "androidx.core.widget.NestedScrollView",
                "android.widget.ScrollView",
                "android.widget.ListView",
                "android.widget.GridView",
                "android.widget.AbsListView" -> return true
                "androidx.recyclerview.widget.RecyclerView" -> recycler = true
            }
            cls = cls.superclass
        }
        return recycler && isVerticalRecyclerView(view)
    }

    private fun isOs3VerticalScrollableContent(view: View): Boolean =
        isOs3KnownVerticalScrollableContent(view)
                || isOs3FallbackVerticalScrollableContent(view)

    // 兼容未继承标准滚动类的自定义纵向滚动容器（如 ConsecutiveScrollerLayout），
    // 以实际的纵向滚动能力为准，避免漏掉整页多段滚动的容器。
    private fun isOs3FallbackVerticalScrollableContent(view: View): Boolean {
        if (view !is ViewGroup) {
            return false
        }
        try {
            return view.canScrollVertically(1) || view.canScrollVertically(-1)
        } catch (ignored: Throwable) {
            return false
        }
    }

    /**
     * 自定义滚动容器只有一个直接滚动子项时，真正的主视口是该子项；
     * 外层仅在自身直接滚动（0 个）或协调多个滚动子项（>=2 个）时才作为目标，
     * 避免把单列表页面的外层包装误当主滚动容器。
     */
    private fun os3CustomHasSingleDirectScrollChild(view: View): Boolean {
        if (view !is ViewGroup) {
            return false
        }
        var count = 0
        for (i in 0 until view.getChildCount()) {
            val child = view.getChildAt(i) ?: continue
            if (child.getVisibility() == View.GONE) {
                continue
            }
            if (isOs3KnownVerticalScrollableContent(child)
                || isOs3FallbackVerticalScrollableContent(child)
            ) {
                count++
                if (count > 1) {
                    return false
                }
            }
        }
        return count == 1
    }

    private fun os3IsDescendantOfAny(view: View, others: List<View>): Boolean {
        for (other in others) {
            if (other === view) {
                continue
            }
            var parent = view.getParent() as? View
            while (parent != null) {
                if (parent === other) {
                    return true
                }
                parent = parent.getParent() as? View
            }
        }
        return false
    }

    private fun isVerticalRecyclerView(view: View): Boolean {
        try {
            val getManager = findOs3RecyclerGetManagerMethod(view.javaClass)
                ?: return fallbackRecyclerVertical(view)
            val manager = getManager.invoke(view) ?: return fallbackRecyclerVertical(view)
            val canScroll = findOs3RecyclerCanScrollMethod(manager.javaClass)
                ?: return fallbackRecyclerVertical(view)
            val result = canScroll.invoke(manager) as? Boolean
            if (result != null) {
                return result
            }
        } catch (ignored: Throwable) {
        }
        return fallbackRecyclerVertical(view)
    }

    private fun fallbackRecyclerVertical(view: View): Boolean =
        view.canScrollVertically(1) || view.canScrollVertically(-1)

    private fun findOs3RecyclerGetManagerMethod(cls: Class<*>): Method? {
        val cached = sOs3RecyclerGetManagerMethod[cls]
        if (cached != null) {
            return if (cached === sOs3MethodMissing) null else cached as? Method
        }
        val found = try {
            cls.methods.firstOrNull {
                it.name == "getLayoutManager" && it.parameterTypes.isEmpty()
            }
        } catch (ignored: Throwable) {
            null
        }
        if (found != null) {
            try {
                found.isAccessible = true
            } catch (ignored: Throwable) {
            }
        }
        sOs3RecyclerGetManagerMethod[cls] = found ?: sOs3MethodMissing
        return found
    }

    private fun findOs3RecyclerCanScrollMethod(cls: Class<*>): Method? {
        val cached = sOs3RecyclerCanScrollMethod[cls]
        if (cached != null) {
            return if (cached === sOs3MethodMissing) null else cached as? Method
        }
        val found = try {
            cls.methods.firstOrNull {
                it.name == "canScrollVertically" && it.parameterTypes.isEmpty()
            }
        } catch (ignored: Throwable) {
            null
        }
        if (found != null) {
            try {
                found.isAccessible = true
            } catch (ignored: Throwable) {
            }
        }
        sOs3RecyclerCanScrollMethod[cls] = found ?: sOs3MethodMissing
        return found
    }

    private fun installOs3InsetsSync(host: ViewGroup) {
        removeOs3InsetsSync()
        val root = host.getParent() as? View ?: return
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            val tabBar = sTabBarRef.get() as? Os3FloatingBar
            if (sHostRef === host && tabBar != null) {
                try {
                    applyOs3HostPadding(host)
                    layoutOs3Bar(host, tabBar, sCenterRefStatic)
                } catch (t: Throwable) {
                    LiquidGlassLog.logErr("os3 insets refresh failed", t)
                }
            }
        }
        val scrollListener = ViewTreeObserver.OnScrollChangedListener {
            try {
                if (sHostRef === host) {
                    os3HandleScrollChanged(host)
                    val bar = sTabBarRef.get() as? Os3FloatingBar
                    if (bar != null && bar.consumeBackdropScrollChange()) {
                        os3SyncBackdrop(host)
                    }
                }
            } catch (ignored: Throwable) {
            }
        }
        sOs3InsetRoot = WeakReference(root)
        sOs3InsetListener = listener
        sOs3ScrollListener = scrollListener
        root.getViewTreeObserver().addOnGlobalLayoutListener(listener)
        root.getViewTreeObserver().addOnScrollChangedListener(scrollListener)
    }

    private fun installOs3BackdropAttachSync(host: ViewGroup, bar: Os3FloatingBar) {
        val hostRef = WeakReference(host)
        bar.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                val target = hostRef.get() ?: return
                if (v !== bar || !v.isAttachedToWindow || sHostRef !== target
                    || sTabBarRef?.get() !== v || sSnapshot?.host !== target
                    || !sTabBarActive
                ) {
                    return
                }
                try {
                    os3SyncBackdrop(target)
                } catch (t: Throwable) {
                    LiquidGlassLog.logErr("os3 backdrop reattach sync failed", t)
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                (v as? Os3FloatingBar)?.releaseBackdrop()
            }
        })
    }

    private fun removeOs3InsetsSync() {
        os3ClearStableHold()
        (sTabBarRef.get() as? Os3FloatingBar)?.releaseBackdrop()
        val root = sOs3InsetRoot?.get()
        val listener = sOs3InsetListener
        val scrollListener = sOs3ScrollListener
        sOs3InsetRoot = null
        sOs3InsetListener = null
        sOs3ScrollListener = null
        val pending = sOs3ScrollReapply
        val pendingHost = sOs3ScrollReapplyHost?.get()
        sOs3ScrollReapply = null
        sOs3ScrollReapplyHost = null
        sOs3HorizontalPagerRef = null
        sOs3HorizontalPagerScrollX = Int.MIN_VALUE
        if (pending != null && pendingHost != null) {
            try {
                pendingHost.removeCallbacks(pending)
            } catch (ignored: Throwable) {
            }
        }
        if (root == null) {
            return
        }
        try {
            val vto = root.getViewTreeObserver()
            if (vto.isAlive) {
                if (listener != null) {
                    vto.removeOnGlobalLayoutListener(listener)
                }
                if (scrollListener != null) {
                    vto.removeOnScrollChangedListener(scrollListener)
                }
            }
        } catch (ignored: Throwable) {
        }
    }

    private fun computeOs3BottomPadding(host: View): Int {
        val den = host.getResources().getDisplayMetrics().density
        val gap = Math.round(Os3FloatingMetrics.NAV_GAP_DP * den)
        try {
            val parent = host.getParent() as? ViewGroup
            val root = parent ?: host
            val wi = root.getRootWindowInsets() ?: return gap
            val navRaw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                wi.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                wi.getSystemWindowInsetBottom()
            }
            if (navRaw <= 0) {
                return gap
            }
            val activity = activityOf(host.getContext())
            val realBottom = if (activity != null) getRealDisplayBottom(activity) else 0
            val belowRoot = if (root.getHeight() > 0 && realBottom > 0) {
                val loc = IntArray(2)
                root.getLocationOnScreen(loc)
                Math.max(0, realBottom - (loc[1] + root.getHeight()))
            } else {
                0
            }
            return Os3FloatingMetrics.computeBottomPaddingPx(
                navRaw, belowRoot, if (parent != null) parent.getPaddingBottom() else 0, den)
        } catch (t: Throwable) {
            return gap
        }
    }

    private fun fitVisibleTabsEffective(visibleTabs: Int): Boolean {
        if (!GlassConfig.fitTabs) {
            return false
        }
        try {
            val bar = sRadioBarRef.get()
            var named = 0
            if (bar != null) {
                for (i in 0 until bar.getChildCount()) {
                    val child = bar.getChildAt(i)
                    if (child !is RadioButton) {
                        continue
                    }
                    val title = child.getText()
                    if (title == null || title.toString().trim().isEmpty()) {
                        continue
                    }
                    named++
                }
            }
            return visibleTabs > 0 && visibleTabs < named
        } catch (ignored: Throwable) {
            return false
        }
    }

    private fun buildGlassCircle(context: Context): View? {
        try {
            val content = sContentViewRef?.get()
            val glass = LiquidGlassView(context, null, 0)
            glass.cornerRadius = 999f
            glass.enableDynamicBackground = true
            if (content != null) {
                glass.backdropSource = content
            }
            glass.material = GlassMaterial.REGULAR
            val den = if (sDensity > 0) sDensity else 3f
            glass.refractionHeight = 28f * den
            glass.bevelWidth = 10f * den
            glass.dispersionStrength = 0.12f
            glass.enableSensorHighlight = true
            glass.enableAdaptiveTint = false
            return glass
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("glass circle build failed", t)
            return null
        }
    }

    private fun allChildrenGone(view: View): Boolean {
        if (view !is ViewGroup) {
            return false
        }
        val group = view
        if (group.getChildCount() == 0) {
            return false
        }
        for (i in 0 until group.getChildCount()) {
            if (group.getChildAt(i).getVisibility() != View.GONE) {
                return false
            }
        }
        return true
    }

    private fun restoreChildren(view: View) {
        if (view !is ViewGroup) {
            return
        }
        val group = view
        for (i in 0 until group.getChildCount()) {
            val c = group.getChildAt(i)
            if (c.getVisibility() == View.GONE) {
                c.setVisibility(View.VISIBLE)
            }
        }
    }

    private fun applyTabWidths(): Boolean {
        val barV = sTabBarRef.get()
        if (barV is Os3FloatingBar) {
            return false
        }
        val selected = if (barV is LiquidGlassTabBar) {
            barV.selectedIndex
        } else {
            0
        }
        return applyTabWidths(selected)
    }

    private fun applyTabWidths(selectedIndex: Int): Boolean {
        var changed = false
        try {
            val barV = sTabBarRef.get()
            if (barV is Os3FloatingBar
                || barV !is ViewGroup
                || barV.getChildCount() == 0
                || barV.getChildAt(0) !is ViewGroup
            ) {
                return false
            }
            val row = barV.getChildAt(0) as ViewGroup
            var tabs = 0
            var hasGap = false
            for (i in 0 until row.getChildCount()) {
                if (row.getChildAt(i) is LinearLayout) {
                    tabs++
                } else if (row.getChildAt(i) is Space) {
                    hasGap = true
                }
            }
            if (tabs == 0) {
                return false
            }
            val miuixDocked = barV is MiuixGlassTabBar
            val f = if (miuixDocked) 1f
                    else Math.max(50, Math.min(GlassConfig.tabWidthPct, 150)) / 100f
            val fit = !miuixDocked && fitVisibleTabsEffective(tabs)
            val glide = fit || sFitActive
            sFitActive = fit
            val before = if (glide) captureTabCenters(row) else null
            val selected = Math.max(0, Math.min(selectedIndex, tabs - 1))
            val den = if (sDensity > 0) {
                sDensity
            } else {
                barV.getResources().getDisplayMetrics().density
            }
            val metrics = if (!miuixDocked && !fit && GlassConfig.barWidthMode == 0) {
                adaptiveMetricsDp(den)
            } else {
                null
            }
            val gap = if (fit) {
                CENTER_GAP_WEIGHT
            } else if (metrics != null) {
                Math.max(metrics[1], 0.3f)
            } else {
                Math.max(0.3f, (tabs + CENTER_GAP_WEIGHT) / f - tabs)
            }
            var tabIndex = 0
            for (i in 0 until row.getChildCount()) {
                val c = row.getChildAt(i)
                if (c.getLayoutParams()
                    !is LinearLayout.LayoutParams
                ) {
                    continue
                }
                val lp = c.getLayoutParams() as LinearLayout.LayoutParams
                val w: Float
                if (c is Space) {
                    w = gap
                } else if (c is LinearLayout) {
                    w = if (fit) {
                        if (tabIndex == selected) {
                            SELECTED_TAB_WEIGHT
                        } else {
                            OTHER_TAB_WEIGHT
                        }
                    } else if (metrics != null) {
                        metrics[0]
                    } else {
                        f
                    }
                    tabIndex++
                } else {
                    continue
                }
                if (Math.abs(lp.weight - w) > 0.001f) {
                    lp.weight = w
                    c.setLayoutParams(lp)
                    changed = true
                }
            }
            val totalWeight = if (fit) {
                OTHER_TAB_WEIGHT * tabs +
                        (SELECTED_TAB_WEIGHT - OTHER_TAB_WEIGHT) +
                        (if (hasGap) CENTER_GAP_WEIGHT else 0f)
            } else {
                0f
            }
            changed = changed or applyFitBarWidth(barV, totalWeight, fit, f)
            if (changed && before != null) {
                scheduleTabGlide(row, before)
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("apply tab widths failed", t)
        }
        return changed
    }

    private fun resetWidthAnimState() {
        sTabShiftAnimator?.cancel()
        sTabShiftAnimator = null
        sBarWidthAnimator?.cancel()
        sBarWidthAnimator = null
        sDropletSizeAnimator?.cancel()
        sDropletSizeAnimator = null
        sBarTargetWidth = Int.MIN_VALUE
        sBarTargetLeft = Int.MIN_VALUE
        sBarTargetGravity = Int.MIN_VALUE
        sFitActive = false
    }

    private fun scheduleDropletGrow(
        tabBar: LiquidGlassTabBar,
        fromWidth: Int) {
        try {
            if (fromWidth <= 0) {
                return
            }
            val droplet = findDroplet(tabBar)
            if (droplet == null) {
                return
            }
            val vto = tabBar.getViewTreeObserver()
            if (vto == null || !vto.isAlive()) {
                return
            }
            vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val live = tabBar.getViewTreeObserver()
                    if (live != null && live.isAlive()) {
                        live.removeOnPreDrawListener(this)
                    }
                    return !growDroplet(droplet, fromWidth)
                }
            })
        } catch (ignored: Throwable) {
        }
    }

    private fun growDroplet(droplet: View, fromWidth: Int): Boolean {
        try {
            if (droplet.getLayoutParams() !is FrameLayout.LayoutParams) {
                return false
            }
            val lp = droplet.getLayoutParams() as FrameLayout.LayoutParams
            val toWidth = lp.width
            if (toWidth <= 0 || Math.abs(toWidth - fromWidth) < 2) {
                return false
            }
            sDropletSizeAnimator?.cancel()
            val startWidth = fromWidth
            lp.width = startWidth
            droplet.setLayoutParams(lp)
            val anim = ValueAnimator.ofFloat(0f, 1f)
            anim.setDuration(Math.max(0L, FIT_ANIM_MS - 40L))
            anim.setInterpolator(
                DecelerateInterpolator(1.6f))
            anim.addUpdateListener { a ->
                val t = a.getAnimatedValue() as Float
                lp.width = Math.round(startWidth + (toWidth - startWidth) * t)
                droplet.setLayoutParams(lp)
            }
            val cancelled = booleanArrayOf(false)
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(a: Animator) {
                    cancelled[0] = true
                }

                override fun onAnimationEnd(a: Animator) {
                    if (cancelled[0]) {
                        return
                    }
                    lp.width = toWidth
                    droplet.setLayoutParams(lp)
                }
            })
            sDropletSizeAnimator = anim
            anim.start()
            return true
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("droplet grow failed", t)
            return false
        }
    }

    private fun captureTabCenters(row: ViewGroup): FloatArray? {
        if (row.getWidth() <= 0) {
            return null
        }
        val centers = FloatArray(row.getChildCount())
        for (i in 0 until row.getChildCount()) {
            val c = row.getChildAt(i)
            if (c.getWidth() <= 0) {
                return null
            }
            centers[i] = c.getLeft() + c.getWidth() / 2f + c.getTranslationX()
        }
        return centers
    }

    private fun scheduleTabGlide(row: ViewGroup,
                                 before: FloatArray) {
        try {
            val vto = row.getViewTreeObserver()
            if (vto == null || !vto.isAlive()) {
                return
            }
            vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val live = row.getViewTreeObserver()
                    if (live != null && live.isAlive()) {
                        live.removeOnPreDrawListener(this)
                    }
                    glideTabsFrom(row, before)
                    return true
                }
            })
        } catch (ignored: Throwable) {
        }
    }

    private fun glideTabsFrom(row: ViewGroup, before: FloatArray?) {
        try {
            if (before == null || row.getChildCount() != before.size) {
                return
            }
            if (sSnapWidthChanges) {
                return
            }
            if (sBarWidthAnimator?.isRunning() == true) {
                return
            }
            val kids = arrayOfNulls<View>(before.size)
            val shift = FloatArray(before.size)
            var any = false
            for (i in before.indices) {
                val c = row.getChildAt(i)
                if (c.getWidth() <= 0) {
                    return
                }
                kids[i] = c
                shift[i] = before[i] - (c.getLeft() + c.getWidth() / 2f)
                any = any or (Math.abs(shift[i]) > 0.5f)
            }
            if (!any) {
                return
            }
            sTabShiftAnimator?.cancel()
            for (i in kids.indices) {
                kids[i]!!.setTranslationX(shift[i])
            }
            val anim = ValueAnimator.ofFloat(1f, 0f)
            anim.setDuration(FIT_ANIM_MS)
            anim.setInterpolator(
                OvershootInterpolator(
                    FIT_ANIM_TENSION))
            anim.addUpdateListener { a ->
                val t = a.getAnimatedValue() as Float
                for (i in kids.indices) {
                    kids[i]!!.setTranslationX(shift[i] * t)
                }
            }
            val cancelled = booleanArrayOf(false)
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(a: Animator) {
                    cancelled[0] = true
                }

                override fun onAnimationEnd(a: Animator) {
                    if (cancelled[0]) {
                        return
                    }
                    for (kid in kids) {
                        kid!!.setTranslationX(0f)
                    }
                }
            })
            sTabShiftAnimator = anim
            anim.start()
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("tab glide failed", t)
        }
    }

    private fun applyFitBarWidth(barV: View, totalWeight: Float,
                                 fit: Boolean, widthScale: Float): Boolean {
        if (barV.getLayoutParams() !is FrameLayout.LayoutParams) {
            return false
        }
        val lp = barV.getLayoutParams() as FrameLayout.LayoutParams
        val host = sHostRef
        val den = if (sDensity > 0) {
            sDensity
        } else {
            barV.getResources().getDisplayMetrics().density
        }
        var hostWidth = if (host != null) host.getWidth() else 0
        if (hostWidth <= 0) {
            hostWidth = barV.getResources().getDisplayMetrics().widthPixels -
                    Math.round(20f * den)
        }
        val available = Math.max(0, hostWidth - lp.rightMargin)
        if (barV is MiuixGlassTabBar) {
            lp.rightMargin = 0
            return setBarWidth(barV, lp, ViewGroup.LayoutParams.MATCH_PARENT, 0,
                Gravity.TOP or Gravity.FILL_HORIZONTAL, hostWidth)
        }
        if (!fit) {
            return setBarWidth(barV, lp, ViewGroup.LayoutParams.MATCH_PARENT, 0,
                Gravity.TOP or
                        Gravity.FILL_HORIZONTAL, available)
        }
        if (available <= 0 || totalWeight <= 0f) {
            return false
        }
        val innerAvailable = Math.max(1, available - Math.round(8f * den))
        val perWeight = Math.min(
            Math.round(FIT_TAB_MAX_WIDTH_DP * widthScale * den),
            Math.round(innerAvailable / totalWeight))
        val width = Math.min(available,
            Math.round(totalWeight * perWeight) + Math.round(8f * den))
        val left = Math.max(0, (available - width) / 2)
        return setBarWidth(barV, lp, width, left,
            Gravity.TOP or Gravity.START,
            available)
    }

    private fun setBarWidth(barV: View, lp: FrameLayout.LayoutParams,
                            width: Int, left: Int, gravity: Int, available: Int): Boolean {
        val animating = sBarWidthAnimator?.isRunning() == true
        if (animating && width == sBarTargetWidth && left == sBarTargetLeft
            && gravity == sBarTargetGravity
        ) {
            return false
        }
        if (!animating && lp.width == width && lp.gravity == gravity
            && lp.leftMargin == left
        ) {
            sBarTargetWidth = width
            sBarTargetLeft = left
            sBarTargetGravity = gravity
            return false
        }
        sBarTargetWidth = width
        sBarTargetLeft = left
        sBarTargetGravity = gravity
        val startWidth = barV.getWidth()
        val startLeft = lp.leftMargin
        val endPx = if (width == ViewGroup.LayoutParams.MATCH_PARENT) {
            available
        } else {
            width
        }
        if (animating) {
            sBarWidthAnimator?.cancel()
        }
        if (sSnapWidthChanges || startWidth <= 0 || endPx <= 0
            || startWidth == endPx
        ) {
            lp.width = width
            lp.leftMargin = left
            lp.gravity = gravity
            barV.setLayoutParams(lp)
            return true
        }
        val flp = lp
        val target = barV
        val endWidth = endPx
        val endLeft = left
        val endGravity = gravity
        val finalWidth = width
        flp.gravity = Gravity.TOP or Gravity.START
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.setDuration(FIT_ANIM_MS)
        anim.setInterpolator(
            DecelerateInterpolator(1.6f))
        anim.addUpdateListener { a ->
            val t = a.getAnimatedValue() as Float
            flp.width = Math.round(startWidth + (endWidth - startWidth) * t)
            flp.leftMargin = Math.round(startLeft + (endLeft - startLeft) * t)
            target.setLayoutParams(flp)
        }
        val cancelled = booleanArrayOf(false)
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(a: Animator) {
                cancelled[0] = true
            }

            override fun onAnimationEnd(a: Animator) {
                if (cancelled[0]) {
                    return
                }
                flp.width = finalWidth
                flp.leftMargin = endLeft
                flp.gravity = endGravity
                target.setLayoutParams(flp)
            }
        })
        sBarWidthAnimator = anim
        anim.start()
        return true
    }

    private fun prepareSelectionLayout(
        tabBar: LiquidGlassTabBar,
        selectedIndex: Int) {
        try {
            val droplet = findDroplet(tabBar)
            val dropletWidth = if (droplet == null) 0 else droplet.getWidth()
            if (!applyTabWidths(selectedIndex)) {
                return
            }
            scheduleDropletGrow(tabBar, dropletWidth)
            val width = tabBar.getMeasuredWidth()
            val height = tabBar.getMeasuredHeight()
            if (width <= 0 || height <= 0) {
                return
            }
            val widthSpec = View.MeasureSpec.makeMeasureSpec(
                width, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(
                height, View.MeasureSpec.EXACTLY)
            tabBar.measure(widthSpec, heightSpec)
            tabBar.layout(tabBar.getLeft(), tabBar.getTop(),
                tabBar.getRight(), tabBar.getBottom())
            glideCenterTo(tabBar)
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("glass selection layout failed", t)
        }
    }

    private fun glideCenterTo(tabBar: LiquidGlassTabBar) {
        try {
            val center = sCenterRefStatic
            if (center == null
                || center.getLayoutParams()
                !is FrameLayout.LayoutParams
            ) {
                return
            }
            if (sPlusHidden || sCircleMode
                || center.getVisibility() != View.VISIBLE
            ) {
                return
            }
            val row = tabBar.getChildAt(0)
            if (row !is LinearLayout) {
                return
            }
            val n = row.getChildCount()
            if (n < 3) {
                return
            }
            val spacer = row.getChildAt(n / 2)
            if (spacer.getWidth() <= 0) {
                return
            }
            val left = tabBar.getLeft() + row.getLeft() + spacer.getLeft()
            val lp = center.getLayoutParams() as FrameLayout.LayoutParams
            if (left == lp.leftMargin) {
                return
            }
            sCenterAnimator?.cancel()
            sCenterTargetLeft = left
            val from = lp.leftMargin
            val to = left
            val anim = ValueAnimator.ofFloat(0f, 1f)
            anim.setDuration(FIT_ANIM_MS)
            anim.setInterpolator(
                OvershootInterpolator(
                    FIT_ANIM_TENSION))
            anim.addUpdateListener { a ->
                val t = a.getAnimatedValue() as Float
                lp.leftMargin = Math.round(from + (to - from) * t)
                center.setLayoutParams(lp)
            }
            val cancelled = booleanArrayOf(false)
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(a: Animator) {
                    cancelled[0] = true
                }

                override fun onAnimationEnd(a: Animator) {
                    if (cancelled[0]) {
                        return
                    }
                    lp.leftMargin = to
                    center.setLayoutParams(lp)
                }
            })
            sCenterAnimator = anim
            anim.start()
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("center glide failed", t)
        }
    }

    private fun nearestTabIndex(tabBar: LiquidGlassTabBar): Int {
        try {
            val row = tabBar.getChildAt(0)
            if (row !is LinearLayout) {
                return -1
            }
            val droplet = findDroplet(tabBar)
            if (droplet == null) {
                return -1
            }
            val centerX = droplet.getX() + droplet.getWidth() / 2f
            var best = tabBar.selectedIndex
            var bestDist = Float.MAX_VALUE
            var index = 0
            for (i in 0 until row.getChildCount()) {
                val child = row.getChildAt(i)
                if (child !is LinearLayout) {
                    continue
                }
                val tabCenter = child.getLeft() + child.getWidth() / 2f
                val d = Math.abs(tabCenter - centerX)
                if (d < bestDist) {
                    bestDist = d
                    best = index
                }
                index++
            }
            return best
        } catch (t: Throwable) {
            return -1
        }
    }

    private fun reanimateDroplet(tabBar: LiquidGlassTabBar) {
        try {
            if (tabBar is MiuixGlassTabBar) {
                return
            }
            if (sBarWidthAnimator?.isRunning() == true) {
                return
            }
            tabBar.getViewTreeObserver().addOnGlobalLayoutListener(
                object : ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        tabBar.getViewTreeObserver()
                            .removeOnGlobalLayoutListener(this)
                        try {
                            tabBar.selectedIndex = tabBar.selectedIndex
                        } catch (ignored: Throwable) {
                        }
                    }
                })
        } catch (ignored: Throwable) {
        }
    }

    @JvmStatic
    fun syncTabVisibility() {
        try {
            if (!sTabBarActive) {
                return
            }
            val v = sTabBarRef.get()
            if (v is LiquidGlassTabBar || v is Os3FloatingBar) {
                rebuildTabBar(v)
            }
        } catch (ignored: Throwable) {
        }
    }

    private fun applyTabBarOverLight(tabBar: LiquidGlassTabBar, darkBar: Boolean) {
        val barDark = if (tabBar is MiuixGlassTabBar) {
            ThemeUtils.isDarkTheme(tabBar.context)
        } else {
            darkBar
        }
        (tabBar as? ThemeAwareGlassTabBar)?.setFollowAppDark(barDark)
        val selectedColor = if (barDark) 0xFFFFFFFF.toInt() else 0xE6000000.toInt()
        val normalColor = if (barDark) 0xB8FFFFFF.toInt() else 0x8C000000.toInt()
        var applied = 0
        try {
            val af = LiquidGlassTabBar::class.java
                .getDeclaredField("overLightAppearance")
            af.setAccessible(true)
            af.setBoolean(tabBar, !barDark)

            val uts = LiquidGlassTabBar::class.java
                .getDeclaredMethod("updateTabStyles")
            uts.setAccessible(true)
            uts.invoke(tabBar)
        } catch (t: Throwable) {
            LiquidGlassLog.log(Log.WARN,
                "updateTabStyles refresh failed: " + t)
        }
        try {
            val tf = LiquidGlassTabBar::class.java
                .getDeclaredField("tabs")
            tf.setAccessible(true)
            val tabsObj = tf.get(tabBar)
            if (tabsObj is List<*>) {
                val selIdx = tabBar.selectedIndex
                val tabs = tabsObj
                for (i in tabs.indices) {
                    val holder = tabs[i]
                    if (holder == null) {
                        continue
                    }
                    val color = if (i == selIdx) selectedColor else normalColor
                    for (hf in holder.javaClass.getDeclaredFields()) {
                        hf.setAccessible(true)
                        val value = hf.get(holder)
                        if (value is TextView) {
                            value.setTextColor(color)
                            applied++
                        } else if (value is ImageView) {
                            value.setImageTintList(
                                ColorStateList.valueOf(color))
                            applied++
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("direct chrome recolor failed", t)
        }
        tabBar.invalidate()
        LiquidGlassLog.log(Log.INFO,
            "chrome theme applied: dark=" + barDark + " targets=" + applied)
    }

    private fun isAppNight(activity: Activity): Boolean {
        return ThemeUtils.isDarkTheme(activity)
    }

    private fun insertCenterGap(context: Context, tabBar: ViewGroup) {
        try {
            if (tabBar.getChildCount() == 0) {
                return
            }
            val row = tabBar.getChildAt(0)
            if (row !is LinearLayout) {
                return
            }
            val count = row.getChildCount()
            if (count < 2) {
                return
            }
            val spacer = Space(context)
            val lp = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, CENTER_GAP_WEIGHT)
            row.addView(spacer, (count + 1) / 2, lp)
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("center gap failed", t)
        }
    }

    private fun placeCenterNow(host: ViewGroup, tabBar: ViewGroup,
                               center: View?, attempt: Int) {
        if (center == null || sPlusHidden || sCircleMode || attempt > 10) {
            return
        }
        try {
            val row = tabBar.getChildAt(0)
            if (row !is LinearLayout) {
                return
            }
            val n = row.getChildCount()
            if (n < 3) {
                return
            }
            val spacer = row.getChildAt(n / 2)
            if (spacer.getWidth() == 0) {
                center.post {
                    placeCenterNow(host, tabBar, center, attempt + 1)
                }
                return
            }
            val left = tabBar.getLeft() + row.getLeft() + spacer.getLeft()
            if (sCenterAnimator?.isRunning() == true
                && left == sCenterTargetLeft
            ) {
                return
            }
            if (center.getWidth() == spacer.getWidth()
                && center.getHeight() == tabBar.getHeight()
                && center.getLeft() == left
                && center.getTop() == tabBar.getTop()
                && center.getVisibility() == View.VISIBLE
            ) {
                return
            }
            val lp = FrameLayout.LayoutParams(
                spacer.getWidth(), tabBar.getHeight(),
                Gravity.TOP or Gravity.START)
            lp.leftMargin = left
            lp.topMargin = tabBar.getTop()
            center.setTranslationX(0f)
            center.setLayoutParams(lp)
        } catch (ignored: Throwable) {
        }
    }

    private fun centerTabsRow(tabBar: ViewGroup) {
        try {
            if (tabBar.getChildCount() == 0) {
                return
            }
            val row: View? = tabBar.getChildAt(0)
            if (row == null || row.getLayoutParams()
                !is FrameLayout.LayoutParams
            ) {
                return
            }
            val rlp = row.getLayoutParams() as FrameLayout.LayoutParams
            val want = Gravity.CENTER_VERTICAL or
                    Gravity.FILL_HORIZONTAL
            if (rlp.gravity == want) {
                return
            }
            rlp.gravity = want
            row.setLayoutParams(rlp)
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("center tabs row failed", t)
        }
    }

    private fun applyBarSideMargins(host: ViewGroup) {
        try {
            if (host.getLayoutParams() !is RelativeLayout.LayoutParams) {
                return
            }
            val lp = host.getLayoutParams() as RelativeLayout.LayoutParams
            val parent: View? = if (host.getParent() is View) {
                host.getParent() as View
            } else {
                null
            }
            var parentWidth = if (parent != null) parent.getWidth() else 0
            if (parentWidth <= 0) {
                parentWidth = host.getResources()
                    .getDisplayMetrics().widthPixels
            }
            if (parentWidth <= 0) {
                return
            }
            if (isMiuixEnabled(host.getContext())) {
                val changed = lp.width != ViewGroup.LayoutParams.MATCH_PARENT
                        || lp.leftMargin != 0 || lp.rightMargin != 0
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                lp.leftMargin = 0
                lp.rightMargin = 0
                if (changed) {
                    host.setLayoutParams(lp)
                }
                return
            }
            val den = if (sDensity > 0) {
                sDensity
            } else {
                host.getResources().getDisplayMetrics().density
            }
            val side = sideMarginPx(den)
            val usable = Math.max(0, parentWidth - side * 2)
            val target = when (GlassConfig.barWidthMode) {
                0 -> adaptiveBarWidth(host, parentWidth)
                2 -> {
                    val pct = Math.max(40,
                        Math.min(GlassConfig.barWidthPct, 100))
                    Math.round(usable * pct / 100f)
                }
                else -> usable
            }
            val clamped = Math.max(0, Math.min(target, usable))
            val margin = side + Math.max(0, (usable - clamped) / 2)
            if (lp.leftMargin == margin && lp.rightMargin == margin) {
                return
            }
            lp.leftMargin = margin
            lp.rightMargin = margin
            host.setLayoutParams(lp)
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("apply bar side margins failed", t)
        }
    }

    private fun adaptiveBarWidth(host: View, parentWidth: Int): Int {
        val den = if (sDensity > 0) {
            sDensity
        } else {
            host.getResources().getDisplayMetrics().density
        }
        val radio = sRadioBarRef.get()
        var tabs = 0
        if (radio != null) {
            for (i in 0 until radio.getChildCount()) {
                val c = radio.getChildAt(i)
                if (c is RadioButton
                    && c.getVisibility() == View.VISIBLE
                ) {
                    tabs++
                }
            }
        }
        val max = Math.max(0, parentWidth - sideMarginPx(den) * 2)
        if (tabs == 0) {
            return max
        }
        val metrics = adaptiveMetricsDp(den)
        val w = (tabs * metrics[0] + metrics[1]) * den + Math.round(8f * den)
        return Math.max(Math.round(MIN_TAB_WIDTH_DP * den),
            Math.min(Math.round(w), max))
    }

    private fun sideMarginPx(den: Float): Int {
        val dp = Math.max(0, Math.min(
            GlassConfig.barSideMarginDp, MAX_SIDE_MARGIN_DP))
        return Math.round(dp * den)
    }

    private fun adaptiveMetricsDp(den: Float): FloatArray {
        val scale = Math.max(50, Math.min(GlassConfig.tabWidthPct, 150)) / 100f
        val content = measureTabContentDp(den)
        var tab = (if (content > 0f) {
            content + TAB_CONTENT_PAD_DP
        } else {
            FALLBACK_TAB_WIDTH_DP
        }) * scale
        tab = Math.max(MIN_TAB_WIDTH_DP * scale,
            Math.min(tab, FIT_TAB_MAX_WIDTH_DP * scale))
        if (content > 0f) {
            tab = Math.max(tab, content)
        }
        val gap = if (sCircleMode || sPlusHidden) 0f else plusGapDp(den, tab)
        return floatArrayOf(tab, gap)
    }

    private fun plusGapDp(den: Float, tabDp: Float): Float {
        var gap = MIN_PLUS_GAP_DP
        try {
            val mid = sMidTabRef.get()
            val w = if (mid == null) 0 else mid.getMeasuredWidth()
            if (w > 0) {
                gap = Math.max(gap, w / den + 8f)
            }
        } catch (ignored: Throwable) {
        }
        return Math.max(gap, tabDp)
    }

    private fun measureTabContentDp(den: Float): Float {
        try {
            val barV = sTabBarRef.get()
            if (barV !is ViewGroup || barV.getChildCount() == 0
                || barV.getChildAt(0) !is ViewGroup
            ) {
                return 0f
            }
            val row = barV.getChildAt(0) as ViewGroup
            var best = 0
            for (i in 0 until row.getChildCount()) {
                val tab = row.getChildAt(i)
                if (tab !is ViewGroup) {
                    continue
                }
                val w = tabContentPx(tab, den)
                if (w > best) {
                    best = w
                }
            }
            return if (best > 0) best / den else 0f
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("tab content measure failed", t)
            return 0f
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun tabContentPx(tab: ViewGroup, den: Float): Int {
        var best = 0
        for (i in 0 until tab.getChildCount()) {
            val c = tab.getChildAt(i)
            if (c.getVisibility() == View.GONE) {
                continue
            }
            var w = 0
            if (c is TextView) {
                val text = c.getText()
                if (text != null && text.length > 0) {
                    w = Math.round(c.getPaint()
                        .measureText(text.toString()))
                }
            } else if (c is ImageView) {
                val icon = c.getDrawable()
                if (icon != null) {
                    w = icon.getIntrinsicWidth()
                }
                if (w <= 0) {
                    w = c.getMeasuredWidth()
                }
            } else {
                w = c.getMeasuredWidth()
            }
            if (w > best) {
                best = w
            }
        }
        if (best <= 0) {
            return 0
        }
        return best + tab.getPaddingLeft() + tab.getPaddingRight()
    }

    @JvmStatic
    fun applyBarGeometry() {
        sSnapWidthChanges = true
        try {
            val barV = sTabBarRef.get()
            val host = sHostRef
            val center = sCenterRefStatic
            if (barV !is ViewGroup || host == null
                || barV.getLayoutParams()
                !is FrameLayout.LayoutParams
            ) {
                return
            }
            val den = if (sDensity > 0) sDensity else 3f
            val hDp = GlassConfig.barHeightDp
            val miuixDocked = barV is MiuixGlassTabBar
            if (barV is Os3FloatingBar) {
                applyBarSideMargins(host)
                applyOs3HostPadding(host)
                val radio = sRadioBarRef.get()
                if (radio != null) {
                    applyBarMode(radio, barV)
                } else {
                    layoutOs3Bar(host, barV, center)
                }
                host.requestLayout()
                return
            }
            val blp = barV.getLayoutParams() as FrameLayout.LayoutParams
            blp.height = if (miuixDocked || hDp <= 0) {
                ViewGroup.LayoutParams.WRAP_CONTENT
            } else {
                Math.round(hDp * den)
            }
            if (miuixDocked) {
                blp.width = ViewGroup.LayoutParams.MATCH_PARENT
                blp.leftMargin = 0
                blp.rightMargin = 0
                blp.gravity = Gravity.TOP or Gravity.FILL_HORIZONTAL
            }
            barV.setLayoutParams(blp)

            centerTabsRow(barV)

            val off = Math.max(0, GlassConfig.barOffsetDp)
            host.setPadding(host.getPaddingLeft(), host.getPaddingTop(),
                host.getPaddingRight(),
                if (miuixDocked) 0 else sBasePadBottom +
                        Math.round(off * den))

            applyBarSideMargins(host)
            val tabLayoutChanged = applyTabWidths()

            host.requestLayout()
            if (tabLayoutChanged
                && barV is LiquidGlassTabBar
            ) {
                reanimateDroplet(barV)
            }
            host.post {
                sSnapWidthChanges = true
                try {
                    applyTabWidths()
                } finally {
                    sSnapWidthChanges = false
                }
                placeCenterNow(host, barV, center, 0)
            }
            val radio = sRadioBarRef.get()
            if (radio != null
                && barV is LiquidGlassTabBar
            ) {
                applyBarMode(radio, barV)
            }
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("applyBarGeometry failed", t)
        } finally {
            sSnapWidthChanges = false
        }
    }

    private fun installRepeatClickRefresh(tabBar: LiquidGlassTabBar?) {
        if (tabBar == null) {
            return
        }
        val down = FloatArray(2)
        val selectedBefore = IntArray(1)
        val moved = booleanArrayOf(false)
        tabBar.setOnTouchListener { view, event ->
            try {
                val action = event.getActionMasked()
                if (action == MotionEvent.ACTION_DOWN) {
                    down[0] = event.getX()
                    down[1] = event.getY()
                    selectedBefore[0] = tabBar.selectedIndex
                    moved[0] = false
                } else if (action == MotionEvent.ACTION_MOVE) {
                    val slop: Float = ViewConfiguration.get(view.getContext())
                        .getScaledTouchSlop().toFloat()
                    val dx = event.getX() - down[0]
                    val dy = event.getY() - down[1]
                    moved[0] = moved[0] || dx * dx + dy * dy > slop * slop
                } else if (action == MotionEvent.ACTION_UP) {
                    if (moved[0]) {
                        val near = nearestTabIndex(tabBar)
                        if (near >= 0) {
                            prepareSelectionLayout(tabBar, near)
                        }
                    } else {
                        val target = findTabIndexAt(tabBar, event.getX())
                        if (target >= 0) {
                            prepareSelectionLayout(tabBar, target)
                        }
                        val before = selectedBefore[0]
                        tabBar.post {
                            try {
                                if (target != before || target != tabBar.selectedIndex
                                    || target < 0 || target >= sVisibleButtons.size
                                ) {
                                    return@post
                                }
                                val button = sVisibleButtons[target]
                                if (button != null) {
                                    button.performClick()
                                }
                            } catch (t: Throwable) {
                                LiquidGlassLog.logErr(
                                    "repeat tab refresh failed", t)
                            }
                        }
                    }
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    moved[0] = false
                }
            } catch (t: Throwable) {
                LiquidGlassLog.logErr("repeat tab touch failed", t)
            }
            false
        }
    }

    private fun findTabIndexAt(
        tabBar: LiquidGlassTabBar?, x: Float): Int {
        if (tabBar == null || tabBar.getChildCount() <= 0
            || tabBar.getChildAt(0) !is ViewGroup
        ) {
            return -1
        }
        val row = tabBar.getChildAt(0) as ViewGroup
        val localX = x - row.getLeft()
        var index = 0
        for (childIndex in 0 until row.getChildCount()) {
            val child = row.getChildAt(childIndex)
            if (child !is LinearLayout) {
                continue
            }
            if (localX >= child.getLeft() && localX <= child.getRight()) {
                return index
            }
            index++
        }
        return -1
    }

    private fun interface OnCheckedExtra {
        fun onChecked(group: RadioGroup, checkedId: Int)
    }

    private var sOriginalCheckedListener: RadioGroup.OnCheckedChangeListener? = null
    private var sWrappedListener: RadioGroup.OnCheckedChangeListener? = null
    private var sMidPreDraw: ViewTreeObserver.OnPreDrawListener? = null

    private fun wrapCheckedListener(bar: RadioGroup,
                                    extra: OnCheckedExtra) {
        try {
            val f = RadioGroup::class.java
                .getDeclaredField("mOnCheckedChangeListener")
            f.setAccessible(true)
            val raw = f.get(bar)
            val original = if (raw is RadioGroup.OnCheckedChangeListener) raw else null
            val wrapper = RadioGroup.OnCheckedChangeListener { group, checkedId ->
                original?.onCheckedChanged(group, checkedId)
                try {
                    extra.onChecked(group, group.getCheckedRadioButtonId())
                } catch (ignored: Throwable) {
                }
            }
            bar.setOnCheckedChangeListener(wrapper)
            sWrappedListener = wrapper
            sOriginalCheckedListener = original
        } catch (t: Throwable) {
            LiquidGlassLog.log(Log.WARN,
                "checked listener wrap unavailable: " + t)
        }
    }

    private fun unwrapCheckedListener(barView: ViewGroup?): Boolean {
        val wrapped = sWrappedListener
        if (wrapped == null) {
            return true
        }
        if (barView !is RadioGroup) {
            return false
        }
        return try {
            val f = RadioGroup::class.java
                .getDeclaredField("mOnCheckedChangeListener")
            f.setAccessible(true)
            if (f.get(barView) === wrapped) {
                barView.setOnCheckedChangeListener(sOriginalCheckedListener)
            }
            sWrappedListener = null
            sOriginalCheckedListener = null
            true
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("restore checked listener failed", t)
            false
        }
    }

    private fun removeMidPreDraw(midTab: View?): Boolean {
        val listener = sMidPreDraw
        if (listener == null) {
            return true
        }
        if (midTab == null) {
            return false
        }
        return try {
            midTab.getViewTreeObserver().removeOnPreDrawListener(listener)
            sMidPreDraw = null
            true
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("restore mid tab listener failed", t)
            false
        }
    }

    private fun setupTabSelectionSync(bar: RadioGroup,
                                      tabBar: View) {
        wrapCheckedListener(bar) { _, checkedId ->
            syncTopSearchIconVisibility(tabBar.context, sSearchTabIndex >= 0
                    && hasTabRow(tabBar, sVisibleButtons.size))
            syncTabBarSelection(tabBar, checkedId)
        }
    }

    private fun syncTabBarSelection(tabBar: View, checkedId: Int) {
        for (i in sVisibleButtons.indices) {
            val rb = sVisibleButtons[i]
            if (rb != null && rb.getId() == checkedId) {
                when (tabBar) {
                    is Os3FloatingBar -> {
                        if (tabBar.selectedIndex != i) {
                            tabBar.selectedIndex = i
                        }
                    }
                    is LiquidGlassTabBar -> {
                        if (tabBar.selectedIndex != i) {
                            prepareSelectionLayout(tabBar, i)
                            tabBar.selectedIndex = i
                        }
                    }
                }
                break
            }
        }
    }

    @Volatile
    private var sTintHookInstalled = false

    @Volatile
    private var sChromeLight = false

    @Volatile
    private var sHostRef: ViewGroup? = null

    @Volatile
    private var sCenterRefStatic: View? = null

    private var sOs3InsetRoot: WeakReference<View>? = null
    private var sOs3InsetListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var sOs3ScrollListener: ViewTreeObserver.OnScrollChangedListener? = null
    private var sOs3ScrollReapply: Runnable? = null
    private var sOs3ScrollReapplyHost: WeakReference<ViewGroup>? = null
    private var sOs3HorizontalPagerRef: WeakReference<View>? = null
    private var sOs3HorizontalPagerScrollX: Int = Int.MIN_VALUE
    private const val OS3_STABLE_HOLD_TIMEOUT_MS = 500L
    private var sOs3HoldStartedAt: Long = 0L
    private var sOs3HoldRecheck: Runnable? = null
    private var sOs3HoldRecheckHost: WeakReference<ViewGroup>? = null
    private val EMPTY_MID_REF: WeakReference<View> =
        WeakReference<View>(null)

    @Volatile
    private var sMidTabRef: WeakReference<View> =
        EMPTY_MID_REF

    @Volatile
    private var sPlusHidden = false
    private val EMPTY_RADIO_REF: WeakReference<RadioGroup> =
        WeakReference<RadioGroup>(null)

    @Volatile
    private var sRadioBarRef: WeakReference<RadioGroup> =
        EMPTY_RADIO_REF

    @Volatile
    private var sGlassCircleRef: WeakReference<View>? = null

    @Volatile
    private var sContentViewRef: WeakReference<View>? = null

    @Volatile
    private var sCircleMode = false

    @Volatile
    private var sLastTabs = -1

    @Volatile
    private var sStableTabs = -1

    @Volatile
    private var sDensity = 0f
    private var sBasePadBottom = 0
    private val EMPTY_BAR_REF: WeakReference<View> =
        WeakReference<View>(null)

    @Volatile
    private var sTabBarRef: WeakReference<View> = EMPTY_BAR_REF

    private val sVisibleButtons: MutableList<RadioButton?> =
        ArrayList()

    private val sOs3RecyclerGetManagerMethod: MutableMap<Class<*>, Any> =
        java.util.concurrent.ConcurrentHashMap()

    private val sOs3RecyclerCanScrollMethod: MutableMap<Class<*>, Any> =
        java.util.concurrent.ConcurrentHashMap()

    private val sOs3NestedScrollWrapperCache: MutableMap<Class<*>, Boolean> =
        java.util.concurrent.ConcurrentHashMap()

    private val sOs3MethodMissing = Any()

    @Volatile
    private var sSyncing = false

    @Volatile
    private var sBuildSig = ""

    private val sAppliedOrder: MutableList<Int> = ArrayList()

    @Volatile
    private var sSearchTabIndex = -1

    @Volatile
    private var sSearchIconRef: WeakReference<View> = WeakReference(null)

    @Volatile
    private var sSearchTitleBarRef: WeakReference<View> = WeakReference(null)

    private val sRepurposedTitleBars: MutableMap<View, Boolean> =
        java.util.Collections.synchronizedMap(java.util.WeakHashMap<View, Boolean>())

    private val sHiddenSearchIcons: MutableMap<View, Boolean> =
        java.util.Collections.synchronizedMap(java.util.WeakHashMap<View, Boolean>())
    private var sTabShiftAnimator: ValueAnimator? = null
    private var sBarWidthAnimator: ValueAnimator? = null
    private var sDropletSizeAnimator: ValueAnimator? = null
    private var sBarTargetWidth = Int.MIN_VALUE
    private var sBarTargetLeft = Int.MIN_VALUE
    private var sBarTargetGravity = Int.MIN_VALUE
    private var sFitActive = false
    private var sSnapWidthChanges = false
    private var sCenterAnimator: ValueAnimator? = null
    private var sCenterTargetLeft = Int.MIN_VALUE

    @JvmStatic
    fun activeGlassHost(): View? {
        val host = sHostRef
        if (host == null || !host.isAttachedToWindow() || host.getHeight() <= 0) {
            return null
        }
        return host
    }

    private fun installTintOverride() {
        if (sTintHookInstalled) {
            return
        }
        sTintHookInstalled = true
        try {
            val m = LiquidGlassView::class.java
                .getDeclaredMethod("currentTintColor")
            LiquidGlassHookBridge.hookExecutable(m) { chain ->
                var tint = 0x30FFFFFF
                try {
                    val thiz = chain.instanceOrNull
                    var mode = 0
                    var isBarView = false
                    if (thiz is View) {
                        mode = thiz.getResources()
                            .getConfiguration().uiMode and
                                Configuration.UI_MODE_NIGHT_MASK
                        isBarView = thiz === sTabBarRef.get()
                    }
                    val light =
                        mode != Configuration.UI_MODE_NIGHT_YES
                    if (light) {
                        tint = GlassConfig.lightTint()
                    } else {
                        tint = GlassConfig.darkTint()
                    }
                    if (!isBarView) {
                        val a = tint ushr 24
                        val na = Math.round(a * 0.6f)
                        tint = (na shl 24) or (tint and 0x00FFFFFF)
                    }
                } catch (ignored: Throwable) {
                }
                tint
            }
            LiquidGlassLog.log(Log.INFO,
                "currentTintColor override hooked (theme body)")
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("currentTintColor hook failed", t)
        }
    }

    private val sGlassEntries: MutableMap<View, Boolean> =
        Collections.synchronizedMap(
            WeakHashMap<View, Boolean>())

    @JvmStatic
    fun installSettingsEntries(cl: ClassLoader) {
        try {
            val htb = Class.forName(
                "com.max.hbcommon.component.HomeTitleBar", false, cl)
            val g = htb.getMethod("getIv_home_search")
            LiquidGlassHookBridge.hookExecutable(g) { chain ->
                val r = chain.proceed()
                try {
                    if (r is View && !sGlassEntries.containsKey(r)) {
                        val icon = r
                        val cx = icon.getContext()
                        if (cx is Activity && !prefersExternalLiquidGlass(cx)) {
                            sGlassEntries[icon] = true
                            val a = cx
                            icon.setOnLongClickListener {
                                GlassSettingsSheet.show(a)
                                true
                            }
                        }
                    }
                } catch (ignored: Throwable) {
                }
                r
            }
            LiquidGlassLog.log(Log.INFO,
                "title-bar glass entry hook installed")
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("title-bar entry hook failed", t)
        }
        try {
            val sa = Class.forName(
                "com.max.xiaoheihe.module.account.SettingActivity", false, cl)
            var onResume: java.lang.reflect.Method? = null
            var c: Class<*>? = sa
            while (c != null && c != Any::class.java) {
                try {
                    onResume = c.getDeclaredMethod("onResume")
                    break
                } catch (ignored: NoSuchMethodException) {
                }
                c = c.getSuperclass()
            }
            if (onResume == null) {
                LiquidGlassLog.log(Log.WARN,
                    "SettingActivity onResume not found")
                return
            }
            LiquidGlassHookBridge.hookExecutable(onResume) { chain ->
                val r = chain.proceed()
                try {
                    val self = chain.instanceOrNull
                    if (self is Activity) {
                        val a = self
                        a.getWindow().getDecorView().postDelayed(
                            { injectGlassSettingsRow(a, 0) }, 200L)
                    }
                } catch (ignored: Throwable) {
                }
                r
            }
            LiquidGlassLog.log(Log.INFO,
                "SettingActivity glass row hook installed")
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("SettingActivity entry hook failed", t)
        }
    }

    private fun injectGlassSettingsRow(activity: Activity, attempt: Int) {
        try {
            if (activity.isFinishing() || activity.isDestroyed() || attempt > 10) {
                return
            }
            if (prefersExternalLiquidGlass(activity)) {
                return
            }
            val id = activity.getResources().getIdentifier(
                "vg_general_settings", "id", activity.getPackageName())
            val row = if (id != 0) activity.findViewById<View>(id) else null
            if (row == null) {
                activity.getWindow().getDecorView().postDelayed(
                    { injectGlassSettingsRow(activity, attempt + 1) }, 200L)
                return
            }
            if (sGlassEntries.containsKey(row)) {
                return
            }
            sGlassEntries[row] = true
            row.setOnLongClickListener {
                GlassSettingsSheet.show(activity)
                true
            }
            LiquidGlassLog.log(Log.INFO,
                "glass settings row attached (long-press 通用设置)")
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("glass settings row failed", t)
        }
    }

    private fun setupTabPopAnimation(bar: ViewGroup) {
        if (bar !is RadioGroup) {
            return
        }
        wrapCheckedListener(bar) { group, checkedId ->
            if (group.getParent() is LiquidGlassHostLayout) {
                (group.getParent() as LiquidGlassHostLayout)
                    .popChild(group.findViewById<View>(checkedId))
            }
        }
    }

    private fun hideLegacyShadow(root: ViewGroup, barId: Int, snap: BarSnapshot) {
        for (i in 0 until root.getChildCount()) {
            val child = root.getChildAt(i)
            if (child.javaClass == View::class.java && child.getBackground() != null) {
                val lp = child.getLayoutParams()
                if (lp is RelativeLayout.LayoutParams) {
                    if (lp
                            .getRules()[RelativeLayout.ABOVE] == barId
                    ) {
                        if (child.getVisibility() != View.GONE) {
                            snap.legacyShadow = child
                            snap.legacyShadowVisibility = child.getVisibility()
                            child.setVisibility(View.GONE)
                        }
                        return
                    }
                }
            }
        }
    }

    private fun copyMargins(src: RelativeLayout.LayoutParams,
                            dst: RelativeLayout.LayoutParams) {
        dst.leftMargin = src.leftMargin
        dst.topMargin = src.topMargin
        dst.rightMargin = src.rightMargin
        dst.bottomMargin = src.bottomMargin
    }

    private fun computeNavInsetPadding(activity: Activity,
                                       root: ViewGroup, bar: ViewGroup): Int {
        try {
            val wi = root.getRootWindowInsets()
            var nav = 0
            if (wi == null) {
                return 0
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                nav = wi.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                nav = wi.getSystemWindowInsetBottom()
            }
            if (nav <= 0) {
                return 0
            }
            val decor = activity.getWindow().getDecorView()
            val loc = IntArray(2)
            decor.getLocationOnScreen(loc)
            val decorBottom = loc[1] + decor.getHeight()
            val realBottom = getRealDisplayBottom(activity)
            if (realBottom <= 0) {
                return 0
            }
            val gap = realBottom - decorBottom
            val extra = Math.max(nav - gap, 0)
            val density = root.getResources().getDisplayMetrics().density
            val capped = Math.min(extra.toFloat(), density * 56f).toInt()
            val existing = Math.max(bar.getPaddingBottom(), root.getPaddingBottom())
            return Math.max(capped - existing, 0)
        } catch (t: Throwable) {
            LiquidGlassLog.logErr("computeNavInsetPadding failed", t)
            return 0
        }
    }

    private fun getRealDisplayBottom(activity: Activity): Int {
        try {
            val wm = activity.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                ?: return 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                return wm.getMaximumWindowMetrics().getBounds().bottom
            }
            val display: Display? = wm.getDefaultDisplay()
            if (display == null) {
                return 0
            }
            val dm = DisplayMetrics()
            display.getRealMetrics(dm)
            return dm.heightPixels
        } catch (t: Throwable) {
            return 0
        }
    }

    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun <T : View> findViewByName(activity: Activity, name: String): T? {
        try {
            val id = activity.getResources()
                .getIdentifier(name, "id", activity.getPackageName())
            if (id == 0) {
                return null
            }
            return activity.findViewById<View>(id) as T
        } catch (t: Throwable) {
            return null
        }
    }
}
