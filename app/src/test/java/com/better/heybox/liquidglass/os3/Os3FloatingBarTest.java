package com.better.heybox.liquidglass.os3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class Os3FloatingBarTest {

    @Test
    public void setTabsAndSelectionUpdateStaticIndicatorState() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        bar.setTabs(Arrays.asList(
                new Os3FloatingBar.TabItem("首页", null),
                new Os3FloatingBar.TabItem("热门", null),
                new Os3FloatingBar.TabItem("我的", null)));

        assertEquals(3, bar.getTabCount());
        assertEquals(0, bar.getSelectedIndex());
        assertNotNull(bar.tabViewAt(0));
        assertTrue(bar.tabViewAt(0).isSelected());
        assertFalse(bar.tabViewAt(1).isSelected());

        bar.setSelectedIndex(2);

        assertEquals(2, bar.getSelectedIndex());
        assertTrue(bar.tabViewAt(2).isSelected());
        assertFalse(bar.tabViewAt(0).isSelected());
    }

    @Test
    public void clickNotifiesEveryTimeIncludingRepeatedTab() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        bar.setTabs(Arrays.asList(
                new Os3FloatingBar.TabItem("首页", null),
                new Os3FloatingBar.TabItem("我的", null)));
        AtomicInteger clicked = new AtomicInteger(-1);
        AtomicInteger clicks = new AtomicInteger(0);
        bar.setOnTabSelectedListener(index -> {
            clicked.set(index);
            clicks.incrementAndGet();
        });

        bar.tabViewAt(1).performClick();
        bar.tabViewAt(1).performClick();

        assertEquals(1, clicked.get());
        assertEquals(2, clicks.get());
    }

    @Test
    public void downKeepsSelectionAnimationAndTapSettlesAtFinalSlot() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 2, false);
        bar.setSelectedIndex(1);
        assertNotNull("选择应启动过渡动画", animator(bar));

        View tab = bar.tabViewAt(1);
        float x = tab.getLeft() + tab.getWidth() / 2f;
        float y = tab.getTop() + tab.getHeight() / 2f;
        long now = SystemClock.uptimeMillis();
        // Robolectric 的 idleFor 可能直接跑完动画，推进时钟前先断言 DOWN 未打断动画。
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x, y);
        assertNotNull("按 DOWN 不应中断过渡动画", animator(bar));
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_UP, x, y);
        idleFor(400);

        assertEquals(1, bar.getSelectedIndex());
        assertSettledAtTab(bar, 1);
        detach(activity);
    }

    @Test
    public void cancelDuringSettlingReturnsToSelectedSlotAndResetsStretch() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 2, false);
        bar.setSelectedIndex(1);
        assertNotNull("选择应启动过渡动画", animator(bar));

        View tab = bar.tabViewAt(1);
        float x = tab.getLeft() + tab.getWidth() / 2f;
        float y = tab.getTop() + tab.getHeight() / 2f;
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x, y);
        assertNotNull("按 DOWN 不应中断过渡动画", animator(bar));
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_CANCEL, x, y);
        assertNotNull("取消后应继续回弹动画", animator(bar));
        idleFor(400);

        assertEquals(1, bar.getSelectedIndex());
        assertSettledAtTab(bar, 1);
        detach(activity);
    }

    @Test
    public void selectionAnimationQuarterFrameKeepsInstanceAndSettlesAfterTap() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 2, false);
        RectF start = indicatorRect(bar);
        View target = bar.tabViewAt(1);
        bar.setSelectedIndex(1);
        Object running = animator(bar);
        assertNotNull(running);
        assertTrue(running instanceof ValueAnimator);
        ValueAnimator animation = (ValueAnimator) running;
        animation.setCurrentFraction(0.25f);
        float fraction = ((Float) animation.getAnimatedValue()).floatValue();
        assertTrue(fraction > 0f && fraction < 1f);
        RectF mid = indicatorRect(bar);
        float expectedLeft = start.left + (target.getLeft() - start.left) * fraction;
        float expectedRight = start.right + (target.getRight() - start.right) * fraction;
        assertEquals(expectedLeft, mid.left, 0.75f);
        assertEquals(expectedRight, mid.right, 0.75f);
        assertTrue(mid.left > start.left && mid.left < target.getLeft());
        assertSame(animation, animator(bar));

        float x = centerX(target);
        float y = target.getTop() + target.getHeight() / 2f;
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x, y);
        assertSame("DOWN 应保留原动画实例", animation, animator(bar));
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_UP, x, y);
        assertSame("UP 应保留原动画实例", animation, animator(bar));
        idleFor(400);
        assertEquals(1, bar.getSelectedIndex());
        assertSettledAtTab(bar, 1);
        detach(activity);
    }

    @Test
    public void dragUpForwardsOnceAndCancelForwardsNothing() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger last = new AtomicInteger(-1);
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            last.set(index);
            bar.setSelectedIndex(index);
        });
        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        View tab3 = bar.tabViewAt(3);
        float y = tab1.getTop() + tab1.getHeight() / 2f;
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, centerX(tab2), y);
        idleFor(400);
        assertEquals("正常 UP 只转发一次", 1, calls.get());
        assertEquals(2, last.get());
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);

        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab2), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab3), y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_CANCEL, centerX(tab3), y);
        idleFor(400);
        assertEquals("CANCEL 不应转发", 1, calls.get());
        assertEquals(2, last.get());
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);
        detach(activity);
    }

    @Test
    public void dragReleaseOutsideBarOrOnPlusCancelsWithoutForwarding() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, true);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });
        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        float y = tab1.getTop() + tab1.getHeight() / 2f;
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP,
                centerX(tab2), bar.getHeight() + 20f);
        idleFor(400);
        assertEquals("纵向离开底栏应取消", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);

        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, -10f, y);
        idleFor(400);
        assertEquals("横向离开底栏应取消", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);

        float gapX = bar.getWidth() / 2f;
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, gapX, y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, gapX, y);
        idleFor(400);
        assertEquals("落在发布中槽应取消", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void bothLongClickEntriesConsumeOnceAndIgnoreFollowingDrag() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });
        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        AtomicInteger longClicks = new AtomicInteger();
        tab1.setOnLongClickListener(v -> {
            longClicks.incrementAndGet();
            return true;
        });
        float y = tab1.getTop() + tab1.getHeight() / 2f;
        float x = centerX(tab1);
        for (boolean withCoords : new boolean[]{false, true}) {
            longClicks.set(0);
            long now = SystemClock.uptimeMillis();
            dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x, y);
            int generationBefore = ((Integer) barField("mAnimationGeneration").get(bar))
                    .intValue();
            boolean handled = withCoords
                    ? tab1.performLongClick(x, y) : tab1.performLongClick();
            int generationAfter = ((Integer) barField("mAnimationGeneration").get(bar))
                    .intValue();
            assertTrue(handled);
            assertEquals("长按只消费一次", 1, longClicks.get());
            assertEquals("长按只收尾一次", generationBefore + 1, generationAfter);
            dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
            dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, centerX(tab2), y);
            idleFor(400);
            assertEquals(0, calls.get());
            assertEquals(0, bar.getSelectedIndex());
            assertSettledAtTab(bar, 0);
        }
        detach(activity);
    }

    @Test
    public void sameFrameReverseSelectionCancelsPreviousAnimation() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 2, false);

        bar.setSelectedIndex(1);
        bar.setSelectedIndex(0);
        idleFor(400);

        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void draggingToAnotherTabThenCancellingReboundsToSelectedTab() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, true);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });

        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        float y = tab1.getTop() + tab1.getHeight() / 2f;
        float startX = tab1.getLeft() + tab1.getWidth() / 2f;
        float previewX = tab2.getLeft() + tab2.getWidth() / 2f;
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, startX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, previewX, y);
        assertIndicatorAtTab(bar, 2);
        assertTrue("首个拦截 MOVE 应记录速度形变样本", Math.abs(dragStretch(bar)) > 0f);
        assertEquals(0, calls.get());
        assertEquals(0, bar.getSelectedIndex());

        dispatch(bar, now, now + 32L, MotionEvent.ACTION_CANCEL, previewX, y);
        idleFor(400);
        assertEquals("取消不应向宿主转发", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);

        float gapX = bar.getWidth() / 2f;
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, startX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, gapX, y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, gapX, y);
        idleFor(400);
        assertEquals("发布槽松手不应向宿主转发", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void verticalMoveAbandonsGestureBeforeLaterHorizontalMove() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });

        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        float y = tab1.getTop() + tab1.getHeight() / 2f;
        float startX = tab1.getLeft() + tab1.getWidth() / 2f;
        float targetX = tab2.getLeft() + tab2.getWidth() / 2f;
        float slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, startX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE,
                startX, y + slop + 16f);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_MOVE,
                targetX, y + slop + 16f);
        dispatch(bar, now, now + 48L, MotionEvent.ACTION_UP,
                targetX, y + slop + 16f);
        idleFor(400);

        assertEquals("纵向弃权后横向移动不得切页", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void secondPointerDoesNotContinueGestureAfterFirstPointerLifts() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });

        float y = bar.tabViewAt(0).getTop() + bar.tabViewAt(0).getHeight() / 2f;
        float x0 = centerX(bar.tabViewAt(0));
        float x2 = centerX(bar.tabViewAt(2));
        float x3 = centerX(bar.tabViewAt(3));
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x0, y);
        dispatchPointers(bar, now, now + 16L,
                MotionEvent.ACTION_POINTER_DOWN
                        | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                new int[]{0, 1}, new float[]{x0, x2}, new float[]{y, y});
        dispatchPointers(bar, now, now + 32L, MotionEvent.ACTION_POINTER_UP,
                new int[]{0, 1}, new float[]{x0, x2}, new float[]{y, y});
        dispatchPointers(bar, now, now + 48L, MotionEvent.ACTION_MOVE,
                new int[]{1}, new float[]{x3}, new float[]{y});
        dispatchPointers(bar, now, now + 64L, MotionEvent.ACTION_UP,
                new int[]{1}, new float[]{x3}, new float[]{y});
        idleFor(400);

        assertEquals("换指后剩余手指不得误触发选择", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void secondPointerDuringDragAbortsPreviewWithoutForwarding() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });

        float y = bar.tabViewAt(0).getTop() + bar.tabViewAt(0).getHeight() / 2f;
        float x0 = centerX(bar.tabViewAt(0));
        float x2 = centerX(bar.tabViewAt(2));
        float x3 = centerX(bar.tabViewAt(3));
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x0, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, x2, y);
        assertIndicatorAtTab(bar, 2);
        dispatchPointers(bar, now, now + 32L,
                MotionEvent.ACTION_POINTER_DOWN
                        | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                new int[]{0, 1}, new float[]{x2, x3}, new float[]{y, y});
        dispatchPointers(bar, now, now + 48L, MotionEvent.ACTION_POINTER_UP,
                new int[]{0, 1}, new float[]{x0, x3}, new float[]{y, y});
        dispatchPointers(bar, now, now + 64L, MotionEvent.ACTION_UP,
                new int[]{1}, new float[]{x3}, new float[]{y});
        idleFor(400);

        assertEquals(0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void sizeChangeResetsActiveDragAndStretch() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });

        float y = bar.tabViewAt(0).getTop() + bar.tabViewAt(0).getHeight() / 2f;
        float x0 = centerX(bar.tabViewAt(0));
        float x2 = centerX(bar.tabViewAt(2));
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x0, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, x2, y);
        assertIndicatorAtTab(bar, 2);

        int width = bar.getWidth() + Math.max(40, bar.getWidth() / 4);
        int height = bar.getHeight();
        bar.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, width, height);
        assertSettledAtTab(bar, 0);

        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, x2, y);
        idleFor(400);
        assertEquals("尺寸变化后旧手势不得继续转发", 0, calls.get());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void sizeChangeWhilePressedSwallowsOldUpWithoutClick() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });

        View tab = bar.tabViewAt(1);
        float x = centerX(tab);
        float y = tab.getTop() + tab.getHeight() / 2f;
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x, y);

        int width = bar.getWidth() + Math.max(40, bar.getWidth() / 4);
        int height = bar.getHeight();
        bar.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, width, height);
        assertSettledAtTab(bar, 0);

        dispatch(bar, now, now + 16L, MotionEvent.ACTION_UP, x, y);
        idleFor(400);
        assertEquals("几何重置后旧 UP 不得触发点击或选中", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void centerGapLayoutCentersSlotAndCollapsesWhenHidden() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        bar.setTabs(Arrays.asList(
                new Os3FloatingBar.TabItem("首页", null),
                new Os3FloatingBar.TabItem("热点", null),
                new Os3FloatingBar.TabItem("游戏库", null),
                new Os3FloatingBar.TabItem("我", null)));
        float density = bar.getContext().getResources().getDisplayMetrics().density;
        int baseTab = Math.round(Os3FloatingMetrics.MIN_TAB_WIDTH_DP * density);
        int baseSlot = Math.max(baseTab,
                Math.round(Os3FloatingMetrics.CENTER_SLOT_DP * density));
        int padding = Math.round(Os3FloatingMetrics.BAR_PADDING_DP * density);
        assertTrue(bar.setCenterGapVisible(true));
        assertTrue(bar.getCenterGapVisible());

        bar.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int visibleWidth = 4 * baseTab + baseSlot + 2 * padding;
        assertEquals(visibleWidth, bar.getMeasuredWidth());
        bar.layout(0, 0, visibleWidth, bar.getMeasuredHeight());
        View tab0 = bar.tabViewAt(0);
        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        View tab3 = bar.tabViewAt(3);
        assertEquals(baseTab, tab0.getWidth());
        assertEquals(baseTab, tab1.getWidth());
        assertEquals(baseTab, tab2.getWidth());
        assertEquals(baseTab, tab3.getWidth());
        assertTrue(tab1.getRight() <= tab2.getLeft());
        assertEquals(visibleWidth, tab1.getRight() + tab2.getLeft());

        assertTrue(bar.setCenterGapVisible(false));
        assertFalse(bar.getCenterGapVisible());
        bar.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int hiddenWidth = 4 * baseTab + 2 * padding;
        assertEquals(hiddenWidth, bar.getMeasuredWidth());
        assertTrue(hiddenWidth < visibleWidth);
        bar.layout(0, 0, hiddenWidth, bar.getMeasuredHeight());
        assertEquals(tab1.getRight(), tab2.getLeft());
        assertEquals(baseTab, bar.tabViewAt(0).getWidth());
    }

    @Test
    public void densityChangeRecomputesMetricsAndLayout() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        bar.setTabs(Arrays.asList(
                new Os3FloatingBar.TabItem("首页", null),
                new Os3FloatingBar.TabItem("我的", null)));
        DisplayMetrics dm = bar.getContext().getResources().getDisplayMetrics();
        float oldDensity = dm.density;
        float oldScaledDensity = dm.scaledDensity;
        int oldDpi = dm.densityDpi;
        try {
            dm.density = 4f;
            dm.scaledDensity = 4f;
            dm.densityDpi = 640;
            Configuration config =
                    new Configuration(bar.getContext().getResources().getConfiguration());
            config.densityDpi = 640;
            bar.dispatchConfigurationChanged(config);

            assertEquals(16, bar.getPaddingTop());
            bar.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            assertEquals(256, bar.getMeasuredHeight());
            LinearLayout tab0 = (LinearLayout) bar.tabViewAt(0);
            assertEquals(96, tab0.getChildAt(0).getLayoutParams().width);
        } finally {
            dm.density = oldDensity;
            dm.scaledDensity = oldScaledDensity;
            dm.densityDpi = oldDpi;
        }
    }

    @Test
    public void colorsResolveQwea0LightAndDarkPalette() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Context lightCtx = new ContextThemeWrapper(
                activity, android.R.style.Theme_Material_Light);
        Os3FloatingColors light = Os3FloatingColors.resolve(lightCtx);
        assertEquals(255, light.getContainerColor() >>> 24);
        assertEquals(0x8C000000, light.getContentColor());
        assertEquals(0xE6000000, light.getActiveContentColor());
        assertEquals(0x26000000, light.getIndicatorColor());
        assertEquals(Color.argb(26, 0, 0, 0), light.getShadowColor());

        Context darkCtx = new ContextThemeWrapper(
                activity, android.R.style.Theme_Material);
        Os3FloatingColors dark = Os3FloatingColors.resolve(darkCtx);
        assertEquals(255, dark.getContainerColor() >>> 24);
        assertEquals(0xB8FFFFFF, dark.getContentColor());
        assertEquals(0xFFFFFFFF, dark.getActiveContentColor());
        assertEquals(0x26FFFFFF, dark.getIndicatorColor());
        assertEquals(Color.argb(51, 0, 0, 0), dark.getShadowColor());
    }

    @Test
    public void tabContentColorsFollowSelectionAndThemeSwitchWhileAnimating() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ContextThemeWrapper themed = new ContextThemeWrapper(
                activity, android.R.style.Theme_Material_Light);
        Os3FloatingBar bar = attachThemedBar(activity, themed, 3);
        assertTabContentColors(bar, 0, 0xE6000000, 0x8C000000);

        bar.setSelectedIndex(1);
        assertTabContentColors(bar, 1, 0xE6000000, 0x8C000000);

        bar.setSelectedIndex(2);
        Object running = animator(bar);
        assertNotNull("选择应启动过渡动画", running);
        themed.setTheme(android.R.style.Theme_Material);
        Configuration config = new Configuration(
                themed.getResources().getConfiguration());
        config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | Configuration.UI_MODE_NIGHT_YES;
        bar.dispatchConfigurationChanged(config);
        assertSame("主题切换不应打断选择动画", running, animator(bar));
        assertEquals(2, bar.getSelectedIndex());
        assertTabContentColors(bar, 2, 0xFFFFFFFF, 0xB8FFFFFF);
        idleFor(400);
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);
        assertTabContentColors(bar, 2, 0xFFFFFFFF, 0xB8FFFFFF);

        themed.setTheme(android.R.style.Theme_Material_Light);
        bar.refreshTheme();
        assertTabContentColors(bar, 2, 0xE6000000, 0x8C000000);
    }

    @Test
    public void pressDragCancelAndRejectedSelectionKeepPaletteSync() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ContextThemeWrapper themed = new ContextThemeWrapper(
                activity, android.R.style.Theme_Material_Light);
        Os3FloatingBar bar = attachThemedBar(activity, themed, 4);
        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        View tab3 = bar.tabViewAt(3);
        float y = tab1.getTop() + tab1.getHeight() / 2f;
        float x1 = centerX(tab1);
        float x2 = centerX(tab2);
        float x3 = centerX(tab3);

        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x1, y);
        assertTabContentColors(bar, 0, 0xE6000000, 0x8C000000);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, x2, y);
        assertIndicatorAtTab(bar, 2);
        assertTabContentColors(bar, 0, 0xE6000000, 0x8C000000);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_CANCEL, x2, y);
        idleFor(400);
        assertSettledAtTab(bar, 0);
        assertTabContentColors(bar, 0, 0xE6000000, 0x8C000000);

        bar.setOnTabSelectedListener(index -> bar.setSelectedIndex(index));
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x1, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, x2, y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, x2, y);
        idleFor(400);
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);
        assertTabContentColors(bar, 2, 0xE6000000, 0x8C000000);

        bar.setOnTabSelectedListener(index -> {
            // 模拟宿主拒绝切换：最终选中保持不变。
        });
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x2, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, x3, y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, x3, y);
        idleFor(400);
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);
        assertTabContentColors(bar, 2, 0xE6000000, 0x8C000000);

        bar.setSelectedIndex(0);
        assertTabContentColors(bar, 0, 0xE6000000, 0x8C000000);
        themed.setTheme(android.R.style.Theme_Material);
        bar.refreshTheme();
        assertTabContentColors(bar, 0, 0xFFFFFFFF, 0xB8FFFFFF);
        bar.setSelectedIndex(3);
        assertTabContentColors(bar, 3, 0xFFFFFFFF, 0xB8FFFFFF);
    }

    @Test
    public void colorsExposeStableCapsuleAndFifteenPercentIndicator() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingColors colors = Os3FloatingColors.resolve(activity);

        assertEquals(255, colors.getContainerColor() >>> 24);
        assertEquals(38, colors.getIndicatorColor() >>> 24);
        assertEquals(colors.getActiveContentColor() & 0x00FFFFFF,
                colors.getIndicatorColor() & 0x00FFFFFF);
        assertEquals(Os3FloatingMetrics.selectedTint(colors.getActiveContentColor()),
                colors.getIndicatorColor());
    }

    private static Os3FloatingBar attachThemedBar(
            Activity activity, Context themed, int tabCount) {
        Os3FloatingBar bar = new Os3FloatingBar(themed);
        List<Os3FloatingBar.TabItem> items = new ArrayList<>(tabCount);
        for (int i = 0; i < tabCount; i++) {
            items.add(new Os3FloatingBar.TabItem("标签" + i,
                    new ColorDrawable(Color.BLUE)));
        }
        bar.setTabs(items);
        FrameLayout root = new FrameLayout(activity);
        root.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        activity.setContentView(root);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        if (bar.getWidth() <= 0) {
            bar.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            bar.layout(0, 0, bar.getMeasuredWidth(), bar.getMeasuredHeight());
        }
        assertNotNull(bar.tabViewAt(0));
        assertTrue(bar.tabViewAt(0).getWidth() > 0);
        return bar;
    }

    private static void assertTabContentColors(Os3FloatingBar bar, int selected,
                                               int activeColor, int normalColor) {
        for (int i = 0; i < bar.getTabCount(); i++) {
            ViewGroup tab = (ViewGroup) bar.tabViewAt(i);
            ImageView icon = (ImageView) tab.getChildAt(0);
            TextView label = (TextView) tab.getChildAt(1);
            int expected = i == selected ? activeColor : normalColor;
            assertEquals("label " + i, expected, label.getCurrentTextColor());
            assertNotNull("icon tint " + i, icon.getImageTintList());
            assertEquals("icon " + i, expected,
                    icon.getImageTintList().getDefaultColor());
            assertEquals(i == selected, tab.isSelected());
        }
    }

    private static Os3FloatingBar attachBar(Activity activity, int tabCount, boolean gap) {
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        List<Os3FloatingBar.TabItem> items = new ArrayList<>(tabCount);
        for (int i = 0; i < tabCount; i++) {
            items.add(new Os3FloatingBar.TabItem("标签" + i, null));
        }
        bar.setTabs(items);
        bar.setCenterGapVisible(gap);
        FrameLayout root = new FrameLayout(activity);
        root.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        activity.setContentView(root);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        if (bar.getWidth() <= 0) {
            bar.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            bar.layout(0, 0, bar.getMeasuredWidth(), bar.getMeasuredHeight());
        }
        assertNotNull(bar.tabViewAt(0));
        assertTrue(bar.tabViewAt(0).getWidth() > 0);
        return bar;
    }

    private static void detach(Activity activity) {
        activity.setContentView(new View(activity));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static float centerX(View view) {
        return view.getLeft() + view.getWidth() / 2f;
    }

    private static void dispatch(View view, long downTime, long eventTime,
                                 int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    private static void dispatchPointers(View view, long downTime, long eventTime,
                                         int action, int[] ids, float[] xs, float[] ys) {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[ids.length];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[ids.length];
        for (int i = 0; i < ids.length; i++) {
            MotionEvent.PointerProperties prop = new MotionEvent.PointerProperties();
            prop.id = ids[i];
            prop.toolType = MotionEvent.TOOL_TYPE_FINGER;
            props[i] = prop;
            MotionEvent.PointerCoords coord = new MotionEvent.PointerCoords();
            coord.x = xs[i];
            coord.y = ys[i];
            coord.pressure = 1f;
            coord.size = 1f;
            coords[i] = coord;
        }
        MotionEvent event = MotionEvent.obtain(downTime, eventTime, action, ids.length,
                props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    private static void idleFor(long millis) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS);
    }

    private static Object animator(Os3FloatingBar bar) throws Exception {
        return barField("mIndicatorAnimator").get(bar);
    }

    private static RectF indicatorRect(Os3FloatingBar bar) throws Exception {
        return new RectF((RectF) barField("mIndicatorRect").get(bar));
    }

    private static float dragStretch(Os3FloatingBar bar) throws Exception {
        return ((Float) barField("mDragStretch").get(bar)).floatValue();
    }

    private static Field barField(String name) throws Exception {
        Field field = Os3FloatingBar.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void assertIndicatorAtTab(Os3FloatingBar bar, int index) throws Exception {
        View tab = bar.tabViewAt(index);
        assertNotNull(tab);
        RectF rect = indicatorRect(bar);
        assertEquals(tab.getLeft(), rect.left, 1f);
        assertEquals(tab.getRight(), rect.right, 1f);
        assertEquals(bar.getPaddingTop(), rect.top, 0.01f);
    }

    private static void assertSettledAtTab(Os3FloatingBar bar, int index) throws Exception {
        assertIndicatorAtTab(bar, index);
        assertNull(animator(bar));
        assertEquals(0f, dragStretch(bar), 0.0001f);
    }
}
