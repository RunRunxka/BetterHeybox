package com.better.heybox.liquidglass.os3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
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
import android.provider.Settings;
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

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowChoreographer;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class Os3FloatingBarTest {

    private static final long FRAME_DELAY_MS = 16L;

    private boolean mChoreographerPausedBefore;
    private Duration mChoreographerFrameDelayBefore;

    @Before
    public void pauseChoreographerForDeterministicFrames() {
        // Robolectric 默认未暂停 Choreographer：注册帧回调会按帧延迟自动推进系统时钟并立即执行帧，
        // 动画会在 dispatch/idleFor 中直接跑到终点。暂停后改由 idleFor 按 16ms 帧延迟精确推进。
        mChoreographerPausedBefore = ShadowChoreographer.isPaused();
        mChoreographerFrameDelayBefore = ShadowChoreographer.getFrameDelay();
        ShadowChoreographer.setPaused(true);
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(FRAME_DELAY_MS));
    }

    @After
    public void restoreChoreographer() {
        ShadowChoreographer.setPaused(mChoreographerPausedBefore);
        ShadowChoreographer.setFrameDelay(mChoreographerFrameDelayBefore);
    }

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
        // 固定 16ms 帧推进前先断言 DOWN 未打断动画。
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
    public void selectionSpringMidFrameKeepsInstanceAndSettlesAfterTap() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 2, false);
        RectF start = indicatorRect(bar);
        View target = bar.tabViewAt(1);
        bar.setSelectedIndex(1);
        Object running = animator(bar);
        assertNotNull(running);
        assertTrue(running instanceof ValueAnimator);
        idleFor(48L);
        RectF mid = indicatorRect(bar);
        assertTrue("弹簧中间帧应在起点与目标之间",
                mid.left > start.left && mid.left < target.getLeft());
        assertTrue(mid.right > start.right && mid.right < target.getRight());
        assertSame("同一目标继续运动不替换驱动动画", running, animator(bar));

        float x = centerX(target);
        float y = target.getTop() + target.getHeight() / 2f;
        RectF beforeDown = indicatorRect(bar);
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x, y);
        assertSame("DOWN 应保留原动画实例", running, animator(bar));
        RectF afterDown = indicatorRect(bar);
        assertEquals("再按下不应跳变位置", beforeDown.left, afterDown.left, 0.5f);
        assertEquals(beforeDown.right, afterDown.right, 0.5f);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_UP, x, y);
        assertSame("UP 应保留原动画实例", running, animator(bar));
        idleFor(600);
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
        idleFor(800);
        assertEquals("正常 UP 只转发一次", 1, calls.get());
        assertEquals(2, last.get());
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);

        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab2), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab3), y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_CANCEL, centerX(tab3), y);
        idleFor(800);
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
        idleFor(1000);
        assertEquals("纵向离开底栏应取消", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);

        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, -10f, y);
        idleFor(1000);
        assertEquals("横向离开底栏应取消", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);

        float gapX = bar.getWidth() / 2f;
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, gapX, y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, gapX, y);
        idleFor(1000);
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
            assertEquals("按下有效标签应先预览命中槽", 1f, targetValue(bar), 0.01f);
            boolean handled = withCoords
                    ? tab1.performLongClick(x, y) : tab1.performLongClick();
            assertTrue(handled);
            assertEquals("长按只消费一次", 1, longClicks.get());
            assertEquals("长按收尾应回弹到当前选中", 0f, targetValue(bar), 0.01f);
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
        idleFor(48L);
        assertTrue("拖动中应由动画速度产生形变", Math.abs(dragStretch(bar)) > 0f);
        idleFor(400);
        assertIndicatorAtTab(bar, 2);
        assertEquals(0, calls.get());
        assertEquals(0, bar.getSelectedIndex());

        dispatch(bar, now, now + 32L, MotionEvent.ACTION_CANCEL, previewX, y);
        idleFor(1000);
        assertEquals("取消不应向宿主转发", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);

        float gapX = bar.getWidth() / 2f;
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, startX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, gapX, y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, gapX, y);
        idleFor(1000);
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
        idleFor(400);
        assertIndicatorAtTab(bar, 2);
        dispatchPointers(bar, now, now + 32L,
                MotionEvent.ACTION_POINTER_DOWN
                        | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                new int[]{0, 1}, new float[]{x2, x3}, new float[]{y, y});
        dispatchPointers(bar, now, now + 48L, MotionEvent.ACTION_POINTER_UP,
                new int[]{0, 1}, new float[]{x0, x3}, new float[]{y, y});
        dispatchPointers(bar, now, now + 64L, MotionEvent.ACTION_UP,
                new int[]{1}, new float[]{x3}, new float[]{y});
        idleFor(1000);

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
        idleFor(400);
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
        idleFor(400);
        assertIndicatorAtTab(bar, 2);
        assertTabContentColors(bar, 0, 0xE6000000, 0x8C000000);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_CANCEL, x2, y);
        idleFor(600);
        assertSettledAtTab(bar, 0);
        assertTabContentColors(bar, 0, 0xE6000000, 0x8C000000);

        bar.setOnTabSelectedListener(index -> bar.setSelectedIndex(index));
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, x1, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, x2, y);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, x2, y);
        idleFor(800);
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
        idleFor(800);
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

    @Test
    public void offCenterPressSpringsToHitSlotAndKeepsRelativePosition() throws Exception {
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
        float width = tab1.getWidth();
        float y = tab1.getTop() + tab1.getHeight() / 2f;
        float pressX = tab1.getLeft() + width * 0.8f;
        long now = SystemClock.uptimeMillis();
        RectF before = indicatorRect(bar);
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, pressX, y);
        assertEquals("按下有效标签应立即预览命中槽", 1f, targetValue(bar), 0.01f);
        RectF afterDown = indicatorRect(bar);
        assertEquals("按下瞬间不跳变", before.left, afterDown.left, 0.5f);
        idleFor(48L);
        RectF mid = indicatorRect(bar);
        assertTrue("按住后应弹向命中槽",
                mid.left > before.left && mid.left < tab1.getLeft());
        idleFor(400);
        assertIndicatorAtTab(bar, 1);
        assertTrue("偏心按压保持相对位置，不把指示器中心吸到手指 x",
                Math.abs(indicatorRect(bar).centerX() - pressX) > width * 0.2f);
        assertEquals(0, calls.get());

        now = SystemClock.uptimeMillis();
        float movedX = pressX + width;
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, movedX, y);
        assertEquals("相对位移一格应累积到下一槽", 2f, targetValue(bar), 0.04f);
        idleFor(400);
        assertIndicatorAtTab(bar, 2);
        assertTrue("指示器中心仍保留偏心偏移",
                Math.abs(indicatorRect(bar).centerX() - movedX) > width * 0.2f);
        assertEquals("拖动预览期间不提交", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());

        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_UP, movedX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(600);
        assertEquals("松手只提交一次", 1, calls.get());
        assertEquals(2, last.get());
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);
        detach(activity);
    }

    @Test
    public void dragAccumulatesRelativeDisplacementAndSnapsByRoundedTarget() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });
        View tab0 = bar.tabViewAt(0);
        View tab1 = bar.tabViewAt(1);
        float width = tab0.getWidth();
        float y = tab0.getTop() + tab0.getHeight() / 2f;

        // 偏心按在左侧：分两段累积相对位移，超过 0.5 槽宽但手指仍在原槽内，取整后吸附到下一槽。
        float pressX = tab0.getLeft() + width * 0.1f;
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, pressX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE,
                pressX + width * 0.30f, y);
        assertEquals(0.30f, targetValue(bar), 0.04f);
        dispatch(bar, now, now + 24L, MotionEvent.ACTION_MOVE,
                pressX + width * 0.62f, y);
        assertEquals(0.62f, targetValue(bar), 0.04f);
        assertEquals("拖动预览不提交", 0, calls.get());
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP,
                pressX + width * 0.62f, y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(600);
        assertEquals("目标 0.62 应四舍五入到下一槽", 1, calls.get());
        assertEquals(1, bar.getSelectedIndex());
        assertSettledAtTab(bar, 1);

        // 反向累计 0.40：目标 0.60 仍取整为 1，不提交。
        pressX = tab1.getLeft() + width * 0.1f;
        y = tab1.getTop() + tab1.getHeight() / 2f;
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, pressX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE,
                pressX - width * 0.40f, y);
        assertEquals(0.60f, targetValue(bar), 0.04f);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP,
                pressX - width * 0.40f, y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(600);
        assertEquals("取整与当前选中一致时不提交", 1, calls.get());
        assertEquals(1, bar.getSelectedIndex());
        assertSettledAtTab(bar, 1);

        // 累计 0.45：低于半槽边界取整回当前槽之前，提交一次。
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, pressX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE,
                pressX - width * 0.55f, y);
        assertEquals(0.45f, targetValue(bar), 0.04f);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP,
                pressX - width * 0.55f, y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(600);
        assertEquals(2, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void dragUsesRealSlotWidthsWithUnequalSidesAndGap() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        List<Os3FloatingBar.TabItem> items = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            items.add(new Os3FloatingBar.TabItem("标签" + i, null));
        }
        bar.setTabs(items);
        bar.setCenterGapVisible(true);
        int widthPx = 800;
        FrameLayout root = new FrameLayout(activity);
        root.addView(bar, new FrameLayout.LayoutParams(
                widthPx, ViewGroup.LayoutParams.WRAP_CONTENT));
        activity.setContentView(root);
        stabilizeLayout(bar);
        assertEquals(widthPx, bar.getWidth());
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });
        View tab0 = bar.tabViewAt(0);
        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        View tab3 = bar.tabViewAt(3);
        View tab4 = bar.tabViewAt(4);
        assertTrue("搜索开启后左右两侧槽宽应不等",
                tab0.getWidth() < tab3.getWidth());

        float y = tab0.getTop() + tab0.getHeight() / 2f;
        float startX = tab0.getLeft() + 1f;
        float endX = startX + tab0.getWidth();
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, startX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, endX, y);
        assertEquals("按真实窄槽宽移动一槽应前进一格",
                1f, targetValue(bar), 0.05f);
        idleFor(400);
        assertIndicatorAtTab(bar, 1);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, endX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(600);
        assertEquals(1, calls.get());
        assertEquals(1, bar.getSelectedIndex());
        assertSettledAtTab(bar, 1);

        y = tab3.getTop() + tab3.getHeight() / 2f;
        startX = tab3.getLeft() + 1f;
        endX = startX + tab3.getWidth();
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, startX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, endX, y);
        assertEquals("按真实宽槽宽移动一槽应前进一格",
                4f, targetValue(bar), 0.05f);
        idleFor(400);
        assertIndicatorAtTab(bar, 4);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, endX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(600);
        assertEquals(2, calls.get());
        assertEquals(4, bar.getSelectedIndex());
        assertSettledAtTab(bar, 4);

        y = tab2.getTop() + tab2.getHeight() / 2f;
        startX = centerX(tab2);
        endX = centerX(tab3);
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, startX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, endX, y);
        assertEquals("跨发布槽中心到中心仍应映射一格",
                3f, targetValue(bar), 0.05f);
        idleFor(400);
        assertIndicatorAtTab(bar, 3);
        assertEquals("跨发布槽预览期间不提交", 2, calls.get());
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, endX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(600);
        assertEquals(3, calls.get());
        assertEquals(3, bar.getSelectedIndex());
        assertSettledAtTab(bar, 3);
        detach(activity);
    }

    @Test
    public void rapidReverseCarriesDisplacementAndVelocity() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });
        View tab0 = bar.tabViewAt(0);
        View tab1 = bar.tabViewAt(1);
        float width = tab0.getWidth();
        float y = tab0.getTop() + tab0.getHeight() / 2f;
        float startX = centerX(tab0);
        long down = SystemClock.uptimeMillis();
        dispatch(bar, down, down, MotionEvent.ACTION_DOWN, startX, y);
        float rightX = startX + width * 0.8f;
        dispatch(bar, down, down + 16L, MotionEvent.ACTION_MOVE, rightX, y);
        idleFor(32L);
        assertTrue("向右拖动指示器右移",
                indicatorRect(bar).left > tab0.getLeft() + 1f);
        assertTrue("向右运动的速度形变应为正", dragStretch(bar) > 0f);

        RectF beforeReverse = indicatorRect(bar);
        assertTrue(beforeReverse.left < tab1.getLeft());
        float reverseX = startX + width * 0.2f;
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, reverseX, y);
        RectF afterReverseMove = indicatorRect(bar);
        assertEquals("反向 MOVE 不应跳变位移",
                beforeReverse.left, afterReverseMove.left, 0.5f);
        assertEquals("反向目标应更新", 0.2f, targetValue(bar), 0.05f);
        idleFor(16L);
        assertTrue("承接原速度，反向初期仍保持正向速度形变",
                dragStretch(bar) > 0f);
        idleFor(96L);
        assertTrue("随后速度应转向", dragStretch(bar) < 0f);
        idleFor(400L);
        RectF reversed = indicatorRect(bar);
        assertTrue("回弹中间值停在相对位移处",
                reversed.left > tab0.getLeft() + tab0.getWidth() * 0.1f
                        && reversed.left < tab0.getLeft() + tab0.getWidth() * 0.4f);

        now = SystemClock.uptimeMillis();
        dispatch(bar, down, now, MotionEvent.ACTION_UP, reverseX, y);
        idleFor(600);
        assertEquals(0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void repressDuringSelectionInterruptsWithoutJump() throws Exception {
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
        bar.setSelectedIndex(3);
        Object running = animator(bar);
        assertNotNull(running);
        idleFor(48L);
        RectF before = indicatorRect(bar);
        assertTrue("动画中间值应位于起始槽与目标槽之间",
                before.left > tab1.getLeft() && before.left < tab2.getLeft());

        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        assertEquals("再按下命中槽应成为新目标", 1f, targetValue(bar), 0.01f);
        RectF afterDown = indicatorRect(bar);
        assertEquals("再按下承接当前位置不跳变",
                before.left, afterDown.left, 0.5f);
        assertEquals(before.right, afterDown.right, 0.5f);
        assertSame("驱动动画不重置", running, animator(bar));
        idleFor(48L);
        assertTrue("新目标应接管并偏离原过渡",
                indicatorRect(bar).left < tab2.getLeft());

        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_UP, centerX(tab1), y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(1000);
        assertEquals("点击只提交一次", 1, calls.get());
        assertEquals(1, bar.getSelectedIndex());
        assertSettledAtTab(bar, 1);
        detach(activity);
    }

    @Test
    public void reboundIntermediateAndSettledStateClean() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, true);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });
        View tab0 = bar.tabViewAt(0);
        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        float y = tab1.getTop() + tab1.getHeight() / 2f;
        float startX = centerX(tab1);
        float previewX = centerX(tab2);
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, startX, y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, previewX, y);
        idleFor(400);
        assertIndicatorAtTab(bar, 2);
        float maxBand = 4f * activity.getResources().getDisplayMetrics().density;
        float draggedOffset = capsuleOffset(bar);
        assertTrue("整栏牵引应产生偏移", draggedOffset > 0f);
        assertTrue("整栏牵引不得超过 4dp", draggedOffset <= maxBand + 0.01f);
        assertEquals("胶囊位移与牵引偏移一致",
                draggedOffset, bar.getTranslationX(), 0.01f);

        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_CANCEL, previewX, y);
        idleFor(16L);
        RectF mid = indicatorRect(bar);
        assertTrue("回弹中间值应位于目标槽与当前选中槽之间",
                mid.left > tab0.getLeft() + 0.5f
                        && mid.left < tab2.getLeft() - 0.5f);
        float midOffset = capsuleOffset(bar);
        assertTrue("整栏回弹中间值应存在",
                midOffset > 0f && midOffset < draggedOffset);
        assertEquals(midOffset, bar.getTranslationX(), 0.01f);
        idleFor(800);
        assertEquals(0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        assertEquals("整栏偏移应回零", 0f, capsuleOffset(bar), 0.0001f);
        assertEquals(0f, bar.getTranslationX(), 0.0001f);
        assertEquals(0f, targetValue(bar), 0.0001f);
        detach(activity);
    }

    @Test
    public void detachResetsMotionOffsetAndTicker() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, true);
        List<Float> offsets = new ArrayList<>();
        bar.setOnCapsuleOffsetChanged(offset -> offsets.add(offset));
        View tab1 = bar.tabViewAt(1);
        View tab2 = bar.tabViewAt(2);
        float y = tab1.getTop() + tab1.getHeight() / 2f;
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
        idleFor(48L);
        float offset = capsuleOffset(bar);
        assertTrue("拖动期间应产生胶囊偏移", offset > 0f);
        assertEquals(offset, bar.getTranslationX(), 0.01f);
        assertNotNull("拖动期间应有动画驱动", animator(bar));

        detach(activity);
        assertNull("卸载应停止动画驱动", animator(bar));
        assertEquals(0f, dragStretch(bar), 0.0001f);
        assertEquals(0f, capsuleOffset(bar), 0.0001f);
        assertEquals(0f, bar.getTranslationX(), 0.0001f);
        assertFalse(offsets.isEmpty());
        assertEquals(0f, offsets.get(offsets.size() - 1), 0.0001f);
        assertSettledAtTab(bar, 0);
    }

    @Test
    public void disabledAnimationsSettleImmediatelyWithoutResidual() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        float[] oldScale = applyAnimatorScale(activity, 0f);
        try {
            Os3FloatingBar bar = attachBar(activity, 4, true);
            AtomicInteger calls = new AtomicInteger();
            bar.setOnTabSelectedListener(index -> {
                calls.incrementAndGet();
                bar.setSelectedIndex(index);
            });
            View tab1 = bar.tabViewAt(1);
            View tab2 = bar.tabViewAt(2);
            View tab3 = bar.tabViewAt(3);
            float y = tab1.getTop() + tab1.getHeight() / 2f;
            long now = SystemClock.uptimeMillis();
            dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
            assertEquals(1f, targetValue(bar), 0.001f);
            assertIndicatorAtTab(bar, 1);
            assertNull("动画禁用时不应启动驱动", animator(bar));
            assertEquals(0f, dragStretch(bar), 0.0001f);
            assertEquals(0f, capsuleOffset(bar), 0.0001f);
            assertEquals(0f, bar.getTranslationX(), 0.0001f);

            dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
            assertEquals(2f, targetValue(bar), 0.01f);
            assertIndicatorAtTab(bar, 2);
            assertNull(animator(bar));
            assertEquals(0f, capsuleOffset(bar), 0.0001f);
            assertEquals(0f, bar.getTranslationX(), 0.0001f);
            assertEquals(0, calls.get());

            dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, centerX(tab2), y);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, calls.get());
            assertEquals(2, bar.getSelectedIndex());
            assertSettledAtTab(bar, 2);

            now = SystemClock.uptimeMillis();
            dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab2), y);
            dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab3), y);
            assertIndicatorAtTab(bar, 3);
            dispatch(bar, now, now + 32L, MotionEvent.ACTION_CANCEL, centerX(tab3), y);
            assertSettledAtTab(bar, 2);
            assertEquals(1, calls.get());

            bar.setSelectedIndex(0);
            assertEquals(0, bar.getSelectedIndex());
            assertEquals(0f, targetValue(bar), 0.001f);
            assertSettledAtTab(bar, 0);
        } finally {
            restoreAnimatorScale(activity, oldScale);
        }
        detach(activity);
    }

    @Test
    public void animationScaleTwoUsesUnifiedUptimeClock() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        float[] oldScale = applyAnimatorScale(activity, 2f);
        try {
            Os3FloatingBar bar = attachBar(activity, 4, false);
            AtomicInteger calls = new AtomicInteger();
            bar.setOnTabSelectedListener(index -> {
                calls.incrementAndGet();
                bar.setSelectedIndex(index);
            });
            RectF start = indicatorRect(bar);
            View target = bar.tabViewAt(2);
            bar.setSelectedIndex(2);
            Object running = animator(bar);
            assertNotNull(running);
            idleFor(48L);
            RectF mid = indicatorRect(bar);
            float span = target.getLeft() - start.left;
            assertTrue("倍率 2 下仍按统一时钟推进",
                    mid.left > start.left + span * 0.2f
                            && mid.left < start.left + span * 0.8f);
            assertSame(running, animator(bar));
            idleFor(800L);
            assertEquals(2, bar.getSelectedIndex());
            assertSettledAtTab(bar, 2);

            View tab0 = bar.tabViewAt(0);
            View tab1 = bar.tabViewAt(1);
            View tab2 = bar.tabViewAt(2);
            float y = tab0.getTop() + tab0.getHeight() / 2f;
            long now = SystemClock.uptimeMillis();
            dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab0), y);
            dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab1), y);
            idleFor(48L);
            RectF dragMid = indicatorRect(bar);
            assertTrue("倍率 2 下拖动预览仍按统一时钟推进",
                    dragMid.left > tab1.getLeft() && dragMid.left < tab2.getLeft());
            dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, centerX(tab1), y);
            idleFor(800L);
            assertEquals(1, calls.get());
            assertEquals(1, bar.getSelectedIndex());
            assertSettledAtTab(bar, 1);
        } finally {
            restoreAnimatorScale(activity, oldScale);
        }
        detach(activity);
    }

    @Test
    public void tickerContinuesAcrossTenSecondWindow() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });
        View tab0 = bar.tabViewAt(0);
        View tab3 = bar.tabViewAt(3);
        float y = tab0.getTop() + tab0.getHeight() / 2f;
        float leftX = tab0.getLeft() + 2f;
        float rightX = tab3.getRight() - 2f;
        long down = SystemClock.uptimeMillis();
        dispatch(bar, down, down, MotionEvent.ACTION_DOWN, centerX(tab0), y);
        long firstMove = SystemClock.uptimeMillis();
        dispatch(bar, firstMove, firstMove, MotionEvent.ACTION_MOVE, rightX, y);
        // 先推进 16ms 首帧，使 ValueAnimator 的 startTime 与统一帧时钟对齐。
        idleFor(FRAME_DELAY_MS);
        long tickerStart = SystemClock.uptimeMillis();
        int step = 1;
        while (SystemClock.uptimeMillis() - tickerStart < 9800L) {
            float x = (step % 2 == 0) ? rightX : leftX;
            step++;
            long now = SystemClock.uptimeMillis();
            dispatch(bar, now, now, MotionEvent.ACTION_MOVE, x, y);
            idleFor(100L);
        }
        long remaining = tickerStart + 10000L - SystemClock.uptimeMillis();
        assertTrue("应接近 10 秒窗口边界", remaining > 0L && remaining <= 300L);
        if (remaining > 180L) {
            idleFor(remaining - 150L);
            remaining = tickerStart + 10000L - SystemClock.uptimeMillis();
        }
        assertTrue(remaining > 0L && remaining <= 200L);
        float finalX = (step % 2 == 0) ? rightX : leftX;
        long finalTime = SystemClock.uptimeMillis();
        dispatch(bar, finalTime, finalTime, MotionEvent.ACTION_MOVE, finalX, y);
        Object beforeWindowEnd = animator(bar);
        assertNotNull(beforeWindowEnd);
        idleFor(remaining + 64L);
        Object continued = animator(bar);
        assertNotNull("跨 10 秒窗口后应续帧", continued);
        assertNotSame("跨 10 秒窗口后应替换旧驱动续帧", beforeWindowEnd, continued);
        RectF atBoundary = indicatorRect(bar);
        idleFor(64L);
        RectF after = indicatorRect(bar);
        assertTrue("续帧后指示器应继续运动",
                Math.abs(after.left - atBoundary.left) > 0.05f
                        || Math.abs(after.right - atBoundary.right) > 0.05f);
        assertNotNull(animator(bar));
        long cancelTime = SystemClock.uptimeMillis();
        dispatch(bar, down, cancelTime, MotionEvent.ACTION_CANCEL, finalX, y);
        idleFor(1200L);
        assertEquals(0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void pressedAsyncHostSelectionKeepsGestureTargetBase() throws Exception {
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
        long now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        assertEquals(1f, targetValue(bar), 0.01f);
        bar.setSelectedIndex(2);
        assertEquals(2, bar.getSelectedIndex());
        assertEquals("PRESSED 期间宿主异步改选不得改写手势基准",
                1f, targetValue(bar), 0.01f);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
        assertEquals("应从按下基准 1 累加一格", 2f, targetValue(bar), 0.04f);
        idleFor(400L);
        assertIndicatorAtTab(bar, 2);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_UP, centerX(tab2), y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(800L);
        assertEquals("松手目标与宿主当前选中一致时不重复提交", 0, calls.get());
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);

        bar.setSelectedIndex(3);
        idleFor(600L);
        assertEquals(3, bar.getSelectedIndex());
        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab1), y);
        assertEquals(1f, targetValue(bar), 0.01f);
        bar.setSelectedIndex(2);
        assertEquals(2, bar.getSelectedIndex());
        assertEquals(1f, targetValue(bar), 0.01f);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
        assertEquals(2f, targetValue(bar), 0.04f);
        dispatch(bar, now, now + 32L, MotionEvent.ACTION_CANCEL, centerX(tab2), y);
        idleFor(800L);
        assertEquals(0, calls.get());
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);
        detach(activity);
    }

    @Test
    public void transparentCornerUpCancelsClickAndSubmit() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Os3FloatingBar bar = attachBar(activity, 4, false);
        AtomicInteger calls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            calls.incrementAndGet();
            bar.setSelectedIndex(index);
        });
        View tab0 = bar.tabViewAt(0);
        View tab2 = bar.tabViewAt(2);
        float y = tab0.getTop() + tab0.getHeight() / 2f;
        float cornerX = 6f;
        float cornerY = 6f;
        long now = SystemClock.uptimeMillis();
        assertFalse("未接管圆角外 DOWN 应拒绝",
                dispatchTouch(bar, now, now, MotionEvent.ACTION_DOWN, cornerX, cornerY));
        assertFalse("未接管圆角外 UP 应与 DOWN 一致拒绝",
                dispatchTouch(bar, now, now + 16L, MotionEvent.ACTION_UP, cornerX, cornerY));

        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab0), y);
        assertTrue("已接管手势在圆角外抬起应派发取消",
                dispatchTouch(bar, now, now + 16L, MotionEvent.ACTION_UP, cornerX, cornerY));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(800L);
        assertEquals("圆角外抬起不得触发子项点击", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);

        now = SystemClock.uptimeMillis();
        dispatch(bar, now, now, MotionEvent.ACTION_DOWN, centerX(tab0), y);
        dispatch(bar, now, now + 16L, MotionEvent.ACTION_MOVE, centerX(tab2), y);
        assertTrue("拖动中在圆角外抬起应派发取消",
                dispatchTouch(bar, now, now + 32L, MotionEvent.ACTION_UP, cornerX, cornerY));
        idleFor(1000L);
        assertEquals("圆角外抬起不得提交拖放选择", 0, calls.get());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
        detach(activity);
    }

    @Test
    public void roundedCapsuleDownAndUpHitConsistently() throws Exception {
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
        long now = SystemClock.uptimeMillis();
        assertFalse("透明圆角 DOWN 应放行",
                dispatchTouch(bar, now, now, MotionEvent.ACTION_DOWN, 1f, 1f));
        assertFalse("透明圆角 UP 应与 DOWN 一致放行",
                dispatchTouch(bar, now, now + 16L, MotionEvent.ACTION_UP, 1f, 1f));
        assertTrue("胶囊内 DOWN 应命中",
                dispatchTouch(bar, now, now + 32L, MotionEvent.ACTION_DOWN,
                        centerX(tab1), y));
        assertTrue("胶囊内 UP 应命中",
                dispatchTouch(bar, now, now + 48L, MotionEvent.ACTION_UP,
                        centerX(tab1), y));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(600);
        assertEquals(1, calls.get());
        assertEquals(1, bar.getSelectedIndex());
        assertSettledAtTab(bar, 1);

        int callsBefore = calls.get();
        now = SystemClock.uptimeMillis();
        assertTrue(dispatchTouch(bar, now, now, MotionEvent.ACTION_DOWN,
                centerX(tab1), y));
        assertTrue(dispatchTouch(bar, now, now + 16L, MotionEvent.ACTION_MOVE,
                centerX(tab2), y));
        assertTrue("进行中的手势在透明圆角抬起仍应交付取消",
                dispatchTouch(bar, now, now + 32L, MotionEvent.ACTION_UP, 1f, 1f));
        idleFor(800);
        assertEquals(callsBefore, calls.get());
        assertEquals(1, bar.getSelectedIndex());
        assertSettledAtTab(bar, 1);
        detach(activity);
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
        stabilizeLayout(bar);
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
        stabilizeLayout(bar);
        assertNotNull(bar.tabViewAt(0));
        assertTrue(bar.tabViewAt(0).getWidth() > 0);
        return bar;
    }

    private static void stabilizeLayout(Os3FloatingBar bar) {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        idleFor(FRAME_DELAY_MS);
        assertTrue("胶囊应已挂窗", bar.isAttachedToWindow());
        assertTrue("胶囊应完成首次布局", bar.isLaidOut());
        assertNotNull(bar.tabViewAt(0));
        assertTrue("标签应完成首次布局", bar.tabViewAt(0).getWidth() > 0);
        int width = bar.getWidth();
        int height = bar.getHeight();
        assertTrue("胶囊宽度应大于 0", width > 0);
        assertTrue("胶囊高度应大于 0", height > 0);
        idleFor(FRAME_DELAY_MS);
        assertEquals("首帧后胶囊宽度应稳定", width, bar.getWidth());
        assertEquals("首帧后胶囊高度应稳定", height, bar.getHeight());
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
        dispatchTouch(view, downTime, eventTime, action, x, y);
    }

    private static float[] applyAnimatorScale(Activity activity, float scale) {
        float oldSetting = Float.NaN;
        try {
            oldSetting = Settings.Global.getFloat(
                    activity.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            Settings.Global.putFloat(activity.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, scale);
        } catch (Throwable ignored) {
            oldSetting = Float.NaN;
        }
        float oldField = Float.NaN;
        try {
            Field field = ValueAnimator.class.getDeclaredField("sDurationScale");
            field.setAccessible(true);
            oldField = field.getFloat(null);
            field.setFloat(null, scale);
        } catch (Throwable ignored) {
        }
        invokeShadowDurationScale(scale);
        return new float[]{oldSetting, oldField};
    }

    private static void invokeShadowDurationScale(float scale) {
        try {
            Class<?> shadow = Class.forName("org.robolectric.shadows.ShadowValueAnimator");
            Method method = shadow.getDeclaredMethod("setDurationScale", float.class);
            method.setAccessible(true);
            method.invoke(null, scale);
        } catch (Throwable ignored) {
        }
    }

    private static void restoreAnimatorScale(Activity activity, float[] old) {
        if (!Float.isNaN(old[0])) {
            try {
                Settings.Global.putFloat(activity.getContentResolver(),
                        Settings.Global.ANIMATOR_DURATION_SCALE, old[0]);
            } catch (Throwable ignored) {
            }
        }
        if (!Float.isNaN(old[1])) {
            try {
                Field field = ValueAnimator.class.getDeclaredField("sDurationScale");
                field.setAccessible(true);
                field.setFloat(null, old[1]);
            } catch (Throwable ignored) {
            }
        }
        float restoreScale = Float.isNaN(old[1]) ? 1f : old[1];
        invokeShadowDurationScale(restoreScale);
    }

    private static boolean dispatchTouch(View view, long downTime, long eventTime,
                                         int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0);
        boolean handled = view.dispatchTouchEvent(event);
        event.recycle();
        return handled;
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
        // Choreographer 已暂停：按 16ms 帧延迟逐帧推进，确保长间隔也逐帧采样。
        long remaining = millis;
        while (remaining > 0L) {
            long step = Math.min(FRAME_DELAY_MS, remaining);
            Shadows.shadowOf(Looper.getMainLooper())
                    .idleFor(step, TimeUnit.MILLISECONDS);
            remaining -= step;
        }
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

    private static float targetValue(Os3FloatingBar bar) throws Exception {
        return ((Float) barField("mTargetValue").get(bar)).floatValue();
    }

    private static float capsuleOffset(Os3FloatingBar bar) throws Exception {
        return ((Float) barField("mCapsuleOffsetPx").get(bar)).floatValue();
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
        assertEquals(0f, capsuleOffset(bar), 0.0001f);
        assertEquals(0f, bar.getTranslationX(), 0.0001f);
    }
}
