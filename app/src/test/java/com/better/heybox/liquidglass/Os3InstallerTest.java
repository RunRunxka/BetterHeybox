package com.better.heybox.liquidglass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import com.better.heybox.App;
import com.better.heybox.HeyboxPrefs;
import com.better.heybox.liquidglass.os3.Os3FloatingBar;
import com.better.heybox.liquidglass.os3.Os3FloatingColors;
import com.better.heybox.liquidglass.os3.Os3FloatingMetrics;
import com.example.liquidglass.LiquidGlassTabBar;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.Shadows;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class Os3InstallerTest {

    private static final Class<?> INSTALLER_CLASS = LiquidGlassInstaller.class;
    private static final Object INSTALLER = singleton(INSTALLER_CLASS);
    private static final int ID_FIRST = 0x1001;
    private static final int ID_SECOND = 0x1002;

    private ActivityController<Activity> controller;

    @Before
    public void setUp() {
        resetPrefs();
        resetInstallerState();
    }

    @After
    public void tearDown() {
        if (controller != null) {
            try {
                controller.pause().stop().destroy();
            } catch (Throwable ignored) {
            }
            controller = null;
        }
        resetInstallerState();
    }

    @Test
    @SuppressWarnings("unchecked")
    public void rebuildAndHostSelectionSyncUpdateOs3Bar() throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        RadioButton first = new RadioButton(activity);
        first.setId(ID_FIRST);
        first.setText("首页");
        RadioButton second = new RadioButton(activity);
        second.setId(ID_SECOND);
        second.setText("我的");
        radio.addView(first);
        radio.addView(second);
        radio.check(ID_FIRST);

        FrameLayout host = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        useOs3Mode();
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();

        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{View.class}, bar));

        assertEquals(2, bar.getTabCount());
        assertEquals(0, bar.getSelectedIndex());
        assertEquals(Arrays.asList("首页", "我的"),
                ((LiquidGlassInstaller) INSTALLER).visibleTabLabels());

        invokePrivate("setupTabSelectionSync",
                new Class<?>[]{RadioGroup.class, View.class}, radio, bar);
        radio.check(ID_SECOND);
        assertEquals(1, bar.getSelectedIndex());

        radio.clearCheck();
        radio.check(ID_FIRST);
        assertEquals(0, bar.getSelectedIndex());

        AtomicInteger clicks = new AtomicInteger(0);
        second.setOnClickListener(v -> clicks.incrementAndGet());
        invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, 1);
        assertEquals(ID_SECOND, radio.getCheckedRadioButtonId());
        assertEquals(1, bar.getSelectedIndex());
        assertEquals(1, clicks.get());

        invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, 1);
        assertEquals(2, clicks.get());
        assertEquals(1, bar.getSelectedIndex());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void hostListenerFallbackSyncsFinalSelectionAndRepeatClick() throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        RadioButton first = new RadioButton(activity);
        first.setId(ID_FIRST);
        first.setText("首页");
        RadioButton second = new RadioButton(activity);
        second.setId(ID_SECOND);
        second.setText("我的");
        radio.addView(first);
        radio.addView(second);
        radio.check(ID_FIRST);
        radio.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == ID_SECOND && group.getCheckedRadioButtonId() == ID_SECOND) {
                group.check(ID_FIRST);
            }
        });

        FrameLayout host = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        useOs3Mode();
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();

        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{View.class}, bar));
        invokePrivate("setupTabSelectionSync",
                new Class<?>[]{RadioGroup.class, View.class}, radio, bar);

        AtomicInteger clicks = new AtomicInteger(0);
        second.setOnClickListener(v -> clicks.incrementAndGet());
        radio.check(ID_SECOND);
        assertEquals(ID_FIRST, radio.getCheckedRadioButtonId());
        assertEquals(0, bar.getSelectedIndex());

        invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, 1);
        assertEquals(ID_FIRST, radio.getCheckedRadioButtonId());
        assertEquals(0, bar.getSelectedIndex());
        assertEquals(1, clicks.get());

        invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, 1);
        assertEquals(ID_FIRST, radio.getCheckedRadioButtonId());
        assertEquals(0, bar.getSelectedIndex());
        assertEquals(2, clicks.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void os3BarIsolatesHostIconFromImageViewCallbackAndTint() throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        RadioButton first = new RadioButton(activity);
        first.setId(ID_FIRST);
        first.setText("首页");
        RadioButton second = new RadioButton(activity);
        second.setId(ID_SECOND);
        second.setText("我的");
        GradientDrawable firstIcon = new GradientDrawable();
        firstIcon.setColor(Color.BLUE);
        firstIcon.setSize(24, 24);
        GradientDrawable secondIcon = new GradientDrawable();
        secondIcon.setColor(Color.GREEN);
        secondIcon.setSize(24, 24);
        first.setCompoundDrawablesWithIntrinsicBounds(null, firstIcon, null, null);
        second.setCompoundDrawablesWithIntrinsicBounds(null, secondIcon, null, null);
        radio.addView(first);
        radio.addView(second);
        radio.check(ID_FIRST);
        mountRadio(activity, radio);
        Drawable.Callback firstCallback = firstIcon.getCallback();
        Drawable.Callback secondCallback = secondIcon.getCallback();
        assertNotNull(firstCallback);
        assertNotNull(secondCallback);

        FrameLayout host = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        useOs3Mode();
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();

        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{View.class}, bar));

        LinearLayout tab0 = (LinearLayout) bar.tabViewAt(0);
        ImageView iconView0 = (ImageView) tab0.getChildAt(0);
        Drawable shown0 = iconView0.getDrawable();
        LinearLayout tab1 = (LinearLayout) bar.tabViewAt(1);
        ImageView iconView1 = (ImageView) tab1.getChildAt(0);
        Drawable shown1 = iconView1.getDrawable();
        assertNotNull(shown0);
        assertNotNull(shown1);
        assertNotSame(firstIcon, shown0);
        assertNotSame(secondIcon, shown1);
        assertNotSame(shown0, shown1);
        assertNotSame(firstIcon.getConstantState(), shown0.getConstantState());
        assertNotSame(secondIcon.getConstantState(), shown1.getConstantState());
        assertSame(firstCallback, firstIcon.getCallback());
        assertSame(secondCallback, secondIcon.getCallback());
        assertNull(firstIcon.getColorFilter());
        assertNull(secondIcon.getColorFilter());

        bar.setSelectedIndex(1);
        bar.setSelectedIndex(0);
        shown0.setTintList(ColorStateList.valueOf(Color.RED));
        assertSame(firstIcon, first.getCompoundDrawables()[1]);
        assertSame(secondIcon, second.getCompoundDrawables()[1]);
        assertSame(firstCallback, firstIcon.getCallback());
        assertSame(secondCallback, secondIcon.getCallback());
        assertNull(firstIcon.getColorFilter());
        assertNull(secondIcon.getColorFilter());
        bar.refreshTheme();
        assertNull(firstIcon.getColorFilter());
        assertNull(secondIcon.getColorFilter());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void classicMiuixRebuildKeepsHostIconIsolated() throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        RadioButton first = new RadioButton(activity);
        first.setId(ID_FIRST);
        first.setText("首页");
        RadioButton second = new RadioButton(activity);
        second.setId(ID_SECOND);
        second.setText("我的");
        GradientDrawable firstIcon = new GradientDrawable();
        firstIcon.setColor(Color.BLUE);
        firstIcon.setSize(24, 24);
        GradientDrawable secondIcon = new GradientDrawable();
        secondIcon.setColor(Color.GREEN);
        secondIcon.setSize(24, 24);
        first.setCompoundDrawablesWithIntrinsicBounds(null, firstIcon, null, null);
        second.setCompoundDrawablesWithIntrinsicBounds(null, secondIcon, null, null);
        radio.addView(first);
        radio.addView(second);
        radio.check(ID_FIRST);
        mountRadio(activity, radio);
        Drawable.Callback firstCallback = firstIcon.getCallback();
        Drawable.Callback secondCallback = secondIcon.getCallback();
        assertNotNull(firstCallback);
        assertNotNull(secondCallback);

        FrameLayout host = new FrameLayout(activity);
        MiuixGlassTabBar legacy = new MiuixGlassTabBar(activity);
        host.addView(legacy, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        useMiuixClassicMode();
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(legacy));
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();
        Drawable.ConstantState firstState = firstIcon.getConstantState();
        Drawable.ConstantState secondState = secondIcon.getConstantState();

        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{LiquidGlassTabBar.class}, legacy));

        assertSame(firstIcon, first.getCompoundDrawables()[1]);
        assertSame(secondIcon, second.getCompoundDrawables()[1]);
        assertSame(firstState, firstIcon.getConstantState());
        assertSame(secondState, secondIcon.getConstantState());
        assertSame(firstCallback, firstIcon.getCallback());
        assertSame(secondCallback, secondIcon.getCallback());
        assertNull(firstIcon.getColorFilter());
        assertNull(secondIcon.getColorFilter());
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void isolatedDrawableDrawsWithTransformWithoutTouchingSourceState() throws Exception {
        PixelDrawable source = new PixelDrawable(Color.GREEN);
        source.setBounds(0, 0, 2, 2);
        ColorStateList sourceTint = ColorStateList.valueOf(Color.BLUE);
        source.setTintList(sourceTint);
        Drawable.Callback sourceCallback = noopCallback();
        source.setCallback(sourceCallback);
        Drawable copy = (Drawable) invokePrivate("copyTabIcon",
                new Class<?>[]{Drawable.class}, source);

        assertNotNull(copy);
        assertNotSame(source, copy);
        copy.setBounds(0, 0, 4, 4);
        Drawable.Callback copyCallback = noopCallback();
        copy.setCallback(copyCallback);

        Bitmap plain = drawDrawable(copy, 4, 4);
        assertEquals(Color.GREEN, plain.getPixel(2, 2));

        copy.setTintList(ColorStateList.valueOf(Color.RED));
        Bitmap tinted = drawDrawable(copy, 4, 4);
        assertEquals(Color.RED, tinted.getPixel(2, 2));

        copy.setTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        Bitmap clear = drawDrawable(copy, 4, 4);
        assertEquals(0, Color.alpha(clear.getPixel(2, 2)));

        Rect bounds = source.getBounds();
        assertEquals(0, bounds.left);
        assertEquals(0, bounds.top);
        assertEquals(2, bounds.right);
        assertEquals(2, bounds.bottom);
        assertSame(sourceCallback, source.getCallback());
        assertSame(copyCallback, copy.getCallback());
        assertSame(sourceTint, source.getRecordedTint());
        assertNull(source.getColorFilter());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void layoutOs3BarCentersPlusInsideCapsuleForRtlLtrAndHidden() throws Exception {
        Activity activity = newActivity();
        ApplicationInfo appInfo = activity.getApplicationInfo();
        int originalFlags = appInfo.flags;
        ApplicationInfo appInfoApp = RuntimeEnvironment.getApplication().getApplicationInfo();
        int originalAppFlags = appInfoApp.flags;
        try {
            appInfo.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
            appInfoApp.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
            FrameLayout host = new FrameLayout(activity);
            host.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            Os3FloatingBar bar = new Os3FloatingBar(activity);
            bar.setTabs(Arrays.asList(
                    new Os3FloatingBar.TabItem("首页", null),
                    new Os3FloatingBar.TabItem("热门", null),
                    new Os3FloatingBar.TabItem("游戏库", null),
                    new Os3FloatingBar.TabItem("我", null)));
            FrameLayout center = new FrameLayout(activity);
            host.addView(bar, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            host.addView(center, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            activity.setContentView(host);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(View.LAYOUT_DIRECTION_RTL, host.getLayoutDirection());

            float density = activity.getResources().getDisplayMetrics().density;
            int widthPx = Math.round(800f * density);
            int widthSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY);
            int heightSpec = View.MeasureSpec.makeMeasureSpec(
                    Math.round(300f * density), View.MeasureSpec.AT_MOST);
            host.measure(widthSpec, heightSpec);
            host.layout(0, 0, widthPx, host.getMeasuredHeight());
            assertEquals(widthPx, host.getWidth());
            assertEquals(View.LAYOUT_DIRECTION_RTL, bar.getLayoutDirection());

            setInstallerField("sHostRef", host);
            setInstallerField("sTabBarRef", new WeakReference<>(bar));
            setInstallerField("sCenterRefStatic", center);
            setInstallerField("sPlusHidden", false);
            setInstallerField("sDensity", density);

            invokePrivate("layoutOs3Bar",
                    new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                    host, bar, center);
            host.measure(widthSpec, heightSpec);
            host.layout(0, 0, widthPx, host.getMeasuredHeight());
            assertPlusCenteredInsideCapsule(host, bar, center);
            assertTrue(bar.getCenterGapVisible());
            assertTrue(bar.tabViewAt(0).getLeft() > bar.tabViewAt(3).getLeft());
            int visibleBarWidth = bar.getWidth();

            host.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            assertEquals(View.LAYOUT_DIRECTION_LTR, host.getLayoutDirection());
            invokePrivate("layoutOs3Bar",
                    new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                    host, bar, center);
            bar.requestLayout();
            host.measure(widthSpec, heightSpec);
            host.layout(0, 0, widthPx, host.getMeasuredHeight());
            assertPlusCenteredInsideCapsule(host, bar, center);
            assertTrue(bar.tabViewAt(0).getLeft() < bar.tabViewAt(3).getLeft());

            setInstallerField("sPlusHidden", true);
            center.setVisibility(View.GONE);
            invokePrivate("layoutOs3Bar",
                    new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                    host, bar, center);
            host.measure(widthSpec, heightSpec);
            host.layout(0, 0, widthPx, host.getMeasuredHeight());
            assertFalse(bar.getCenterGapVisible());
            Os3FloatingMetrics.Layout hiddenLayout =
                    Os3FloatingMetrics.computeLayout(widthPx, 4, false, density, false);
            assertEquals(hiddenLayout.barWidthPx, bar.getWidth());
            assertTrue(bar.getWidth() < visibleBarWidth);
        } finally {
            appInfo.flags = originalFlags;
            appInfoApp.flags = originalAppFlags;
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void publishButtonCentersDrawsAboveCapsuleAndUsesHostTouch() throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        int[] ids = {ID_FIRST, ID_SECOND, 0x1003, 0x1004};
        String[] labels = {"首页", "热点", "游戏库", "我"};
        for (int i = 0; i < ids.length; i++) {
            RadioButton button = new RadioButton(activity);
            button.setId(ids[i]);
            button.setText(labels[i]);
            button.setOnClickListener(v -> {
            });
            radio.addView(button);
        }
        radio.check(ID_FIRST);

        float density = activity.getResources().getDisplayMetrics().density;
        int midSize = Math.round(48f * density);
        View midTab = new FixedSizeView(activity, midSize, midSize);
        midTab.setBackgroundColor(Color.RED);
        Drawable midTabBackground = midTab.getBackground();
        AtomicInteger publishClicks = new AtomicInteger(0);
        AtomicInteger publishLongClicks = new AtomicInteger(0);
        midTab.setOnClickListener(v -> publishClicks.incrementAndGet());
        midTab.setOnLongClickListener(v -> {
            publishLongClicks.incrementAndGet();
            return true;
        });

        FrameLayout sampleRoot = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        LiquidGlassHostLayout host = new LiquidGlassHostLayout(activity, sampleRoot, bar);
        host.setExternalRendererActive(true);
        FrameLayout tips = new FrameLayout(activity);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        host.addView(tips, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));
        host.addView(midTab, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        useOs3Mode();
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();

        invokePrivate("mountCenterButton",
                new Class<?>[]{Activity.class, ViewGroup.class, View.class, ViewGroup.class},
                activity, host, midTab, tips);
        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{View.class}, bar));
        View center = (View) getInstallerField("sCenterRefStatic");
        assertNotNull(center);
        assertEquals(4, bar.getTabCount());
        assertTrue(bar.getCenterGapVisible());
        assertTrue(host.indexOfChild(center) > host.indexOfChild(bar));
        assertSame(host, tips.getParent());
        assertTrue(host.indexOfChild(tips) > host.indexOfChild(center));

        activity.setContentView(host);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        int widthPx = Math.round(800f * density);
        int widthSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(
                Math.round(300f * density), View.MeasureSpec.AT_MOST);
        host.measure(widthSpec, heightSpec);
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
        invokePrivate("layoutOs3Bar",
                new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                host, bar, center);
        host.measure(widthSpec, heightSpec);
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
        assertPlusCenteredInsideCapsule(host, bar, center);
        assertEquals(bar.getElevation(), center.getElevation(), 0.01f);
        assertTrue(center.getElevation() > 0f);
        assertEquals(midSize, midTab.getWidth());
        assertEquals(midSize, midTab.getHeight());
        assertTrue(midTab.getLeft() > 0);
        assertTrue(midTab.getRight() < center.getWidth());
        assertTrue(midTab.getTop() > 0);
        assertTrue(midTab.getBottom() < center.getHeight());

        Bitmap screenshot = drawView(host);
        int centerPixelX = center.getLeft() + center.getWidth() / 2;
        int centerPixelY = center.getTop() + center.getHeight() / 2;
        assertEquals(Color.RED, screenshot.getPixel(centerPixelX, centerPixelY));

        AtomicInteger lastSelectedIndex = new AtomicInteger(-1);
        bar.setOnTabSelectedListener(index -> {
            lastSelectedIndex.set(index);
            invokePrivate("handleTabSelected",
                    new Class<?>[]{View.class, int.class}, bar, index);
        });
        invokePrivate("setupTabSelectionSync",
                new Class<?>[]{RadioGroup.class, View.class}, radio, bar);

        View leftTab = bar.tabViewAt(1);
        View rightTab = bar.tabViewAt(2);
        dispatchTap(host,
                bar.getLeft() + leftTab.getLeft() + leftTab.getWidth() / 2f,
                bar.getTop() + leftTab.getTop() + leftTab.getHeight() / 2f);
        assertEquals(1, lastSelectedIndex.get());
        assertEquals(ids[1], radio.getCheckedRadioButtonId());
        assertEquals(1, bar.getSelectedIndex());
        assertTrue(bar.tabViewAt(1).isSelected());
        assertFalse(bar.tabViewAt(0).isSelected());

        dispatchTap(host,
                bar.getLeft() + rightTab.getLeft() + rightTab.getWidth() / 2f,
                bar.getTop() + rightTab.getTop() + rightTab.getHeight() / 2f);
        assertEquals(2, lastSelectedIndex.get());
        assertEquals(ids[2], radio.getCheckedRadioButtonId());
        assertEquals(2, bar.getSelectedIndex());
        assertTrue(bar.tabViewAt(2).isSelected());
        assertFalse(bar.tabViewAt(1).isSelected());

        int checkedBefore = radio.getCheckedRadioButtonId();
        int selectedBefore = bar.getSelectedIndex();
        float midX = center.getLeft() + midTab.getLeft() + midTab.getWidth() / 2f;
        float midY = center.getTop() + midTab.getTop() + midTab.getHeight() / 2f;

        dispatchLongPress(host, midX, midY);
        assertEquals(1, publishLongClicks.get());
        assertEquals(0, publishClicks.get());
        assertEquals(checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());

        dispatchTap(host, midX, midY);
        assertEquals(1, publishClicks.get());
        assertEquals(checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());

        float midLeft = center.getLeft() + midTab.getLeft();
        float midRight = midLeft + midTab.getWidth();
        float edgeX = center.getLeft() + midTab.getLeft() / 2f;
        float edgeY = center.getTop() + center.getHeight() / 2f;
        assertTrue(edgeX > center.getLeft());
        assertTrue(edgeX < center.getRight());
        assertTrue(edgeY > center.getTop());
        assertTrue(edgeY < center.getBottom());
        assertTrue(edgeX < midLeft && edgeX < midRight);
        dispatchTap(host, edgeX, edgeY);
        assertEquals(2, publishClicks.get());
        assertEquals(checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());
        assertEquals(2, lastSelectedIndex.get());
        assertTrue(bar.tabViewAt(2).isSelected());
        assertFalse(center.isSelected());
        assertFalse(midTab.isSelected());
        bar.refreshTheme();
        assertSame(midTabBackground, midTab.getBackground());
        assertEquals(Color.RED,
                ((ColorDrawable) midTab.getBackground()).getColor());

        // 点击/长按中的 looper.idle 会让窗口按实际屏宽重新布局，隐藏前恢复受控宽度。
        host.measure(widthSpec, heightSpec);
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
        int visibleBarWidth = bar.getWidth();
        HeyboxPrefs.setBoolean(App.KEY_HIDE_ADD, true);
        invokePrivate("applyOs3BarMode",
                new Class<?>[]{RadioGroup.class, Os3FloatingBar.class}, radio, bar);
        assertEquals(View.GONE, center.getVisibility());
        assertEquals(View.GONE, midTab.getVisibility());
        assertFalse(bar.getCenterGapVisible());
        Os3FloatingMetrics.Layout hiddenLayout =
                Os3FloatingMetrics.computeLayout(widthPx, 4, false, density, false);
        host.measure(widthSpec, heightSpec);
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
        assertEquals(hiddenLayout.barWidthPx, bar.getWidth());
        assertTrue("隐藏发布后胶囊宽度应收回", bar.getWidth() < visibleBarWidth);
        assertEquals(hiddenLayout.barLeftPx, bar.getLeft());

        HeyboxPrefs.setBoolean(App.KEY_HIDE_ADD, false);
        invokePrivate("applyOs3BarMode",
                new Class<?>[]{RadioGroup.class, Os3FloatingBar.class}, radio, bar);
        assertEquals(View.VISIBLE, center.getVisibility());
        assertEquals(View.VISIBLE, midTab.getVisibility());
        assertTrue(bar.getCenterGapVisible());
        assertEquals(checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void os3HostSplitMultiPointerBlocksPublishAndTabSwitch() throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        int[] ids = {ID_FIRST, ID_SECOND, 0x1003, 0x1004};
        AtomicInteger tabClicks = new AtomicInteger();
        for (int i = 0; i < ids.length; i++) {
            RadioButton button = new RadioButton(activity);
            button.setId(ids[i]);
            button.setText("标签" + i);
            button.setOnClickListener(v -> tabClicks.incrementAndGet());
            radio.addView(button);
        }
        radio.check(ID_FIRST);

        float density = activity.getResources().getDisplayMetrics().density;
        int midSize = Math.round(48f * density);
        View midTab = new FixedSizeView(activity, midSize, midSize);
        AtomicInteger publishClicks = new AtomicInteger();
        AtomicInteger publishLongClicks = new AtomicInteger();
        midTab.setOnClickListener(v -> publishClicks.incrementAndGet());
        midTab.setOnLongClickListener(v -> {
            publishLongClicks.incrementAndGet();
            return true;
        });
        FrameLayout sampleRoot = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        LiquidGlassHostLayout host = new LiquidGlassHostLayout(activity, sampleRoot, bar);
        host.setExternalRendererActive(true);
        FrameLayout tips = new FrameLayout(activity);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        host.addView(tips, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));
        host.addView(midTab, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        useOs3Mode();
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();

        invokePrivate("mountCenterButton",
                new Class<?>[]{Activity.class, ViewGroup.class, View.class, ViewGroup.class},
                activity, host, midTab, tips);
        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{View.class}, bar));
        bar.setOnTabSelectedListener(index -> invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, index));
        invokePrivate("setupTabSelectionSync",
                new Class<?>[]{RadioGroup.class, View.class}, radio, bar);
        View center = (View) getInstallerField("sCenterRefStatic");
        assertNotNull(center);
        activity.setContentView(host);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        int widthPx = Math.round(800f * density);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(
                Math.round(300f * density), View.MeasureSpec.AT_MOST);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                heightSpec);
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
        invokePrivate("layoutOs3Bar",
                new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                host, bar, center);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                heightSpec);
        host.layout(0, 0, widthPx, host.getMeasuredHeight());

        float barY = bar.getTop() + bar.getHeight() / 2f;
        float tab1X = bar.getLeft() + bar.tabViewAt(1).getLeft()
                + bar.tabViewAt(1).getWidth() / 2f;
        float tab2X = bar.getLeft() + bar.tabViewAt(2).getLeft()
                + bar.tabViewAt(2).getWidth() / 2f;
        float plusX = center.getLeft() + center.getWidth() / 2f;
        float plusY = center.getTop() + center.getHeight() / 2f;
        int checkedBefore = radio.getCheckedRadioButtonId();
        int selectedBefore = bar.getSelectedIndex();

        long downTime = SystemClock.uptimeMillis();
        dispatchMotion(host, downTime, downTime, MotionEvent.ACTION_DOWN, tab1X, barY);
        dispatchMotion(host, downTime, downTime + 16L, MotionEvent.ACTION_MOVE, tab2X, barY);
        dispatchPointers(host, downTime, downTime + 32L,
                MotionEvent.ACTION_POINTER_DOWN
                        | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                new int[]{0, 1}, new float[]{tab2X, plusX}, new float[]{barY, plusY});
        dispatchPointers(host, downTime, downTime + 48L,
                MotionEvent.ACTION_POINTER_UP
                        | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                new int[]{0, 1}, new float[]{tab2X, plusX}, new float[]{barY, plusY});
        dispatchMotion(host, downTime, downTime + 64L, MotionEvent.ACTION_UP, tab2X, barY);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("首指拖栏时第二指点＋不得误发布", 0, publishClicks.get());
        assertEquals(0, publishLongClicks.get());
        assertEquals("多指不得误切页", checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());
        assertEquals(0, tabClicks.get());

        downTime = SystemClock.uptimeMillis();
        dispatchMotion(host, downTime, downTime, MotionEvent.ACTION_DOWN, plusX, plusY);
        dispatchPointers(host, downTime, downTime + 16L,
                MotionEvent.ACTION_POINTER_DOWN
                        | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                new int[]{0, 1}, new float[]{plusX, tab1X}, new float[]{plusY, barY});
        dispatchPointers(host, downTime, downTime + 32L, MotionEvent.ACTION_MOVE,
                new int[]{0, 1}, new float[]{plusX, tab2X}, new float[]{plusY, barY});
        dispatchPointers(host, downTime, downTime + 48L,
                MotionEvent.ACTION_POINTER_UP
                        | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                new int[]{0, 1}, new float[]{plusX, tab2X}, new float[]{plusY, barY});
        dispatchMotion(host, downTime, downTime + 64L, MotionEvent.ACTION_UP, plusX, plusY);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("首指按＋时第二指拖栏不得误发布", 0, publishClicks.get());
        assertEquals(0, publishLongClicks.get());
        assertEquals("首指按＋时第二指拖栏不得误切页",
                checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());
        assertEquals(0, tabClicks.get());

        dispatchTap(host, plusX, plusY);
        assertEquals(1, publishClicks.get());
        dispatchLongPress(host, plusX, plusY);
        assertEquals(1, publishLongClicks.get());
        assertEquals(1, publishClicks.get());
        assertEquals(checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void os3DragAcrossPlusDefersSelectionAndPlusReleaseCancels() throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        int[] ids = {ID_FIRST, ID_SECOND, 0x1003, 0x1004};
        AtomicInteger[] tabClicks = new AtomicInteger[ids.length];
        for (int i = 0; i < ids.length; i++) {
            RadioButton button = new RadioButton(activity);
            button.setId(ids[i]);
            button.setText("标签" + i);
            tabClicks[i] = new AtomicInteger();
            button.setOnClickListener(v -> tabClicks[radio.indexOfChild(v)].incrementAndGet());
            radio.addView(button);
        }
        radio.check(ID_FIRST);

        FrameLayout host = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        FrameLayout center = new FrameLayout(activity);
        AtomicInteger publishClicks = new AtomicInteger();
        AtomicInteger publishLongClicks = new AtomicInteger();
        center.setOnClickListener(v -> publishClicks.incrementAndGet());
        center.setOnLongClickListener(v -> {
            publishLongClicks.incrementAndGet();
            return true;
        });
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        host.addView(center, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        activity.setContentView(host);

        useOs3Mode();
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", center);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();
        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{View.class}, bar));
        bar.setOnTabSelectedListener(index -> invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, index));
        invokePrivate("setupTabSelectionSync",
                new Class<?>[]{RadioGroup.class, View.class}, radio, bar);

        Shadows.shadowOf(Looper.getMainLooper()).idle();
        float density = activity.getResources().getDisplayMetrics().density;
        int widthPx = Math.round(800f * density);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(300f * density), View.MeasureSpec.AT_MOST));
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
        invokePrivate("layoutOs3Bar",
                new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                host, bar, center);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(300f * density), View.MeasureSpec.AT_MOST));
        host.layout(0, 0, widthPx, host.getMeasuredHeight());

        float y = bar.getTop() + bar.getHeight() / 2f;
        float hotX = bar.getLeft() + bar.tabViewAt(1).getLeft()
                + bar.tabViewAt(1).getWidth() / 2f;
        float gameX = bar.getLeft() + bar.tabViewAt(2).getLeft()
                + bar.tabViewAt(2).getWidth() / 2f;
        float plusX = center.getLeft() + center.getWidth() / 2f;
        assertEquals(ID_FIRST, radio.getCheckedRadioButtonId());

        long downTime = SystemClock.uptimeMillis();
        dispatchMotion(host, downTime, downTime, MotionEvent.ACTION_DOWN,
                hotX, y);
        dispatchMotion(host, downTime, downTime + 16L, MotionEvent.ACTION_MOVE,
                plusX, y);
        dispatchMotion(host, downTime, downTime + 32L, MotionEvent.ACTION_MOVE,
                gameX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS);
        assertIndicatorAtTab(bar, 2);
        assertEquals("拖动预览期间不应切页", ID_FIRST,
                radio.getCheckedRadioButtonId());
        assertEquals("跨过发布槽不得触发发布", 0, publishClicks.get());
        assertEquals("预览阶段不得转发点击", 0, tabClicks[2].get());
        int clicksBeforeUp = 0;
        for (AtomicInteger click : tabClicks) {
            clicksBeforeUp += click.get();
        }
        assertEquals(0, clicksBeforeUp);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(ID_FIRST, radio.getCheckedRadioButtonId());
        assertEquals(0, publishClicks.get());
        assertEquals(0, tabClicks[2].get());

        dispatchMotion(host, downTime, downTime + 48L, MotionEvent.ACTION_UP,
                gameX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("松手只转发一次", 1, tabClicks[2].get());
        assertEquals(ids[2], radio.getCheckedRadioButtonId());
        assertEquals(2, bar.getSelectedIndex());

        downTime = SystemClock.uptimeMillis();
        dispatchMotion(host, downTime, downTime, MotionEvent.ACTION_DOWN,
                hotX, y);
        dispatchMotion(host, downTime, downTime + 16L, MotionEvent.ACTION_MOVE,
                plusX, y);
        dispatchMotion(host, downTime, downTime + 32L, MotionEvent.ACTION_UP,
                plusX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(800L, TimeUnit.MILLISECONDS);
        assertEquals("在发布槽松手应取消", ids[2], radio.getCheckedRadioButtonId());
        assertEquals(1, tabClicks[2].get());
        assertEquals(0, publishClicks.get());
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);

        downTime = SystemClock.uptimeMillis();
        dispatchMotion(host, downTime, downTime, MotionEvent.ACTION_DOWN,
                gameX, y);
        dispatchMotion(host, downTime, downTime + 16L, MotionEvent.ACTION_MOVE,
                plusX, y);
        dispatchMotion(host, downTime, downTime + 32L, MotionEvent.ACTION_MOVE,
                hotX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS);
        assertIndicatorAtTab(bar, 1);
        dispatchMotion(host, downTime, downTime + 48L, MotionEvent.ACTION_CANCEL,
                hotX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1000L, TimeUnit.MILLISECONDS);
        assertEquals("ACTION_CANCEL 不应转发选择", ids[2], radio.getCheckedRadioButtonId());
        assertEquals(1, tabClicks[2].get());
        assertEquals(2, bar.getSelectedIndex());
        assertSettledAtTab(bar, 2);

        dispatchTap(host, plusX, y);
        assertEquals(1, publishClicks.get());
        dispatchLongPress(host, plusX, y);
        assertEquals(1, publishLongClicks.get());
        assertEquals(1, publishClicks.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void os3RtlDragUsesActualReorderedSlotBounds() throws Exception {
        Activity activity = newActivity();
        ApplicationInfo appInfo = activity.getApplicationInfo();
        int originalFlags = appInfo.flags;
        ApplicationInfo appInfoApp = RuntimeEnvironment.getApplication().getApplicationInfo();
        int originalAppFlags = appInfoApp.flags;
        try {
            appInfo.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
            appInfoApp.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
            RadioGroup radio = new RadioGroup(activity);
            int[] ids = {ID_FIRST, ID_SECOND, 0x1003, 0x1004};
            for (int i = 0; i < ids.length; i++) {
                RadioButton button = new RadioButton(activity);
                button.setId(ids[i]);
                button.setText("标签" + i);
                radio.addView(button);
            }
            radio.check(ID_FIRST);

            FrameLayout host = new FrameLayout(activity);
            host.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            Os3FloatingBar bar = new Os3FloatingBar(activity);
            FrameLayout center = new FrameLayout(activity);
            center.setClickable(true);
            host.addView(bar, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            host.addView(center, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            activity.setContentView(host);

            useOs3Mode();
            HeyboxPrefs.setBoolean(App.KEY_GLASS_SEARCH_IN_BAR, true);
            HeyboxPrefs.setString(App.KEY_GLASS_TAB_ORDER,
                    ID_SECOND + ",-1," + ID_FIRST + "," + ids[2] + "," + ids[3]);
            setInstallerField("sRadioBarRef", new WeakReference<>(radio));
            setInstallerField("sHostRef", host);
            setInstallerField("sTabBarRef", new WeakReference<>(bar));
            setInstallerField("sCenterRefStatic", center);
            setInstallerField("sMidTabRef", new WeakReference<View>(null));
            setInstallerField("sBuildSig", "");
            setInstallerField("sSearchTabIndex", -1);
            setInstallerField("sLastTabs", -1);
            setInstallerField("sStableTabs", -1);
            setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
            setInstallerField("sPlusHidden", false);
            ((List<?>) getInstallerField("sVisibleButtons")).clear();
            ((List<?>) getInstallerField("sAppliedOrder")).clear();
            assertTrue((Boolean) invokePrivate("rebuildTabBar",
                    new Class<?>[]{View.class}, bar));
            bar.setOnTabSelectedListener(index -> invokePrivate("handleTabSelected",
                    new Class<?>[]{View.class, int.class}, bar, index));
            invokePrivate("setupTabSelectionSync",
                    new Class<?>[]{RadioGroup.class, View.class}, radio, bar);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(View.LAYOUT_DIRECTION_RTL, host.getLayoutDirection());

            float density = activity.getResources().getDisplayMetrics().density;
            int widthPx = Math.round(800f * density);
            host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(Math.round(300f * density), View.MeasureSpec.AT_MOST));
            host.layout(0, 0, widthPx, host.getMeasuredHeight());
            invokePrivate("layoutOs3Bar",
                    new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                    host, bar, center);
            host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(Math.round(300f * density), View.MeasureSpec.AT_MOST));
            host.layout(0, 0, widthPx, host.getMeasuredHeight());

            assertEquals(View.LAYOUT_DIRECTION_RTL, bar.getLayoutDirection());
            assertEquals(5, bar.getTabCount());
            assertEquals("搜索", tabLabel(bar, 1));
            assertEquals(2, bar.getSelectedIndex());
            assertTrue(bar.tabViewAt(0).getLeft() > bar.tabViewAt(4).getLeft());
            float y = bar.getTop() + bar.getHeight() / 2f;
            float startX = bar.getLeft() + bar.tabViewAt(0).getLeft()
                    + bar.tabViewAt(0).getWidth() / 2f;
            float targetX = bar.getLeft() + bar.tabViewAt(4).getLeft()
                    + bar.tabViewAt(4).getWidth() / 2f;
            float plusX = center.getLeft() + center.getWidth() / 2f;
            long downTime = SystemClock.uptimeMillis();
            dispatchMotion(host, downTime, downTime, MotionEvent.ACTION_DOWN,
                    startX, y);
            dispatchMotion(host, downTime, downTime + 16L, MotionEvent.ACTION_MOVE,
                    plusX, y);
            dispatchMotion(host, downTime, downTime + 32L, MotionEvent.ACTION_MOVE,
                    targetX, y);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS);
            assertIndicatorAtTab(bar, 4);
            assertEquals(ID_FIRST, radio.getCheckedRadioButtonId());
            assertEquals(2, bar.getSelectedIndex());
            dispatchMotion(host, downTime, downTime + 48L, MotionEvent.ACTION_UP,
                    targetX, y);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(1000L, TimeUnit.MILLISECONDS);
            assertEquals(ids[3], radio.getCheckedRadioButtonId());
            assertEquals(4, bar.getSelectedIndex());
            assertSettledAtTab(bar, 4);
        } finally {
            appInfo.flags = originalFlags;
            appInfoApp.flags = originalAppFlags;
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void os3HostSelectionAndRejectionKeepPaletteSync() throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        RadioButton first = new RadioButton(activity);
        first.setId(ID_FIRST);
        first.setText("首页");
        GradientDrawable firstIcon = new GradientDrawable();
        firstIcon.setColor(Color.BLUE);
        firstIcon.setSize(24, 24);
        first.setCompoundDrawablesWithIntrinsicBounds(null, firstIcon, null, null);
        RadioButton second = new RadioButton(activity);
        second.setId(ID_SECOND);
        second.setText("我的");
        GradientDrawable secondIcon = new GradientDrawable();
        secondIcon.setColor(Color.GREEN);
        secondIcon.setSize(24, 24);
        second.setCompoundDrawablesWithIntrinsicBounds(null, secondIcon, null, null);
        radio.addView(first);
        radio.addView(second);
        radio.check(ID_FIRST);
        java.util.concurrent.atomic.AtomicBoolean reject =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        radio.setOnCheckedChangeListener((group, checkedId) -> {
            if (reject.get() && checkedId == ID_SECOND
                    && group.getCheckedRadioButtonId() == ID_SECOND) {
                group.check(ID_FIRST);
            }
        });

        FrameLayout host = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        activity.setContentView(host);

        useOs3Mode();
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();

        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{View.class}, bar));
        bar.setOnTabSelectedListener(index -> invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, index));
        invokePrivate("setupTabSelectionSync",
                new Class<?>[]{RadioGroup.class, View.class}, radio, bar);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        float density = activity.getResources().getDisplayMetrics().density;
        int widthPx = Math.round(800f * density);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(300f * density),
                        View.MeasureSpec.AT_MOST));
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
        invokePrivate("layoutOs3Bar",
                new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                host, bar, null);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(300f * density),
                        View.MeasureSpec.AT_MOST));
        host.layout(0, 0, widthPx, host.getMeasuredHeight());

        Os3FloatingColors colors = Os3FloatingColors.resolve(activity);
        assertOs3TabColors(bar, 0, colors.getActiveContentColor(),
                colors.getContentColor());

        invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, 1);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(400L, TimeUnit.MILLISECONDS);
        assertEquals(ID_FIRST, radio.getCheckedRadioButtonId());
        assertEquals(0, bar.getSelectedIndex());
        assertOs3TabColors(bar, 0, colors.getActiveContentColor(),
                colors.getContentColor());

        reject.set(false);
        invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, 1);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(400L, TimeUnit.MILLISECONDS);
        assertEquals(ID_SECOND, radio.getCheckedRadioButtonId());
        assertEquals(1, bar.getSelectedIndex());
        assertOs3TabColors(bar, 1, colors.getActiveContentColor(),
                colors.getContentColor());

        radio.check(ID_FIRST);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(400L, TimeUnit.MILLISECONDS);
        assertEquals(0, bar.getSelectedIndex());
        assertOs3TabColors(bar, 0, colors.getActiveContentColor(),
                colors.getContentColor());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void os3RejectedHostSelectionReboundsIndicatorToHostCheckedTab()
            throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        RadioButton first = new RadioButton(activity);
        first.setId(ID_FIRST);
        first.setText("首页");
        RadioButton second = new RadioButton(activity);
        second.setId(ID_SECOND);
        second.setText("我的");
        radio.addView(first);
        radio.addView(second);
        radio.check(ID_FIRST);
        AtomicInteger clicks = new AtomicInteger();
        second.setOnClickListener(v -> clicks.incrementAndGet());
        radio.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == ID_SECOND && group.getCheckedRadioButtonId() == ID_SECOND) {
                group.check(ID_FIRST);
            }
        });

        FrameLayout host = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        FrameLayout center = new FrameLayout(activity);
        center.setClickable(true);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        host.addView(center, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        activity.setContentView(host);

        useOs3Mode();
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", center);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();
        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{View.class}, bar));
        bar.setOnTabSelectedListener(index -> invokePrivate("handleTabSelected",
                new Class<?>[]{View.class, int.class}, bar, index));
        invokePrivate("setupTabSelectionSync",
                new Class<?>[]{RadioGroup.class, View.class}, radio, bar);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        float density = activity.getResources().getDisplayMetrics().density;
        int widthPx = Math.round(800f * density);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(300f * density), View.MeasureSpec.AT_MOST));
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
        invokePrivate("layoutOs3Bar",
                new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                host, bar, center);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(300f * density), View.MeasureSpec.AT_MOST));
        host.layout(0, 0, widthPx, host.getMeasuredHeight());

        float y = bar.getTop() + bar.getHeight() / 2f;
        float firstX = bar.getLeft() + bar.tabViewAt(0).getLeft()
                + bar.tabViewAt(0).getWidth() / 2f;
        float secondX = bar.getLeft() + bar.tabViewAt(1).getLeft()
                + bar.tabViewAt(1).getWidth() / 2f;
        long downTime = SystemClock.uptimeMillis();
        dispatchMotion(host, downTime, downTime, MotionEvent.ACTION_DOWN,
                firstX, y);
        dispatchMotion(host, downTime, downTime + 16L, MotionEvent.ACTION_MOVE,
                secondX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS);
        assertIndicatorAtTab(bar, 1);
        dispatchMotion(host, downTime, downTime + 32L, MotionEvent.ACTION_UP,
                secondX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1000L, TimeUnit.MILLISECONDS);

        assertEquals(1, clicks.get());
        assertEquals(ID_FIRST, radio.getCheckedRadioButtonId());
        assertEquals(0, bar.getSelectedIndex());
        assertSettledAtTab(bar, 0);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void os3BarWithSearchFirstMiddleOrLastKeepsPlusCentered() throws Exception {
        int[] realCounts = {2, 4, 6};
        for (int realCount : realCounts) {
            int[] searchPositions = {0, realCount / 2, realCount};
            for (int searchPos : searchPositions) {
                Activity activity = newActivity();
                RadioGroup radio = new RadioGroup(activity);
                int[] ids = new int[realCount];
                StringBuilder order = new StringBuilder();
                for (int i = 0; i < realCount; i++) {
                    ids[i] = 0x2000 + i;
                    RadioButton button = new RadioButton(activity);
                    button.setId(ids[i]);
                    button.setText("标签" + i);
                    radio.addView(button);
                }
                radio.check(ids[0]);
                int realIndex = 0;
                for (int i = 0; i <= realCount; i++) {
                    int token = (i == searchPos) ? -1 : ids[realIndex++];
                    if (order.length() > 0) {
                        order.append(',');
                    }
                    order.append(token);
                }

                FrameLayout host = new FrameLayout(activity);
                Os3FloatingBar bar = new Os3FloatingBar(activity);
                FrameLayout center = new FrameLayout(activity);
                host.addView(bar, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                host.addView(center, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

                useOs3Mode();
                HeyboxPrefs.setBoolean(App.KEY_GLASS_SEARCH_IN_BAR, true);
                HeyboxPrefs.setString(App.KEY_GLASS_TAB_ORDER, order.toString());
                setInstallerField("sRadioBarRef", new WeakReference<>(radio));
                setInstallerField("sHostRef", host);
                setInstallerField("sTabBarRef", new WeakReference<>(bar));
                setInstallerField("sCenterRefStatic", center);
                setInstallerField("sMidTabRef", new WeakReference<View>(null));
                setInstallerField("sBuildSig", "");
                setInstallerField("sSearchTabIndex", -1);
                setInstallerField("sLastTabs", -1);
                setInstallerField("sStableTabs", -1);
                setInstallerField("sDensity",
                        activity.getResources().getDisplayMetrics().density);
                setInstallerField("sPlusHidden", false);
                ((List<?>) getInstallerField("sVisibleButtons")).clear();
                ((List<?>) getInstallerField("sAppliedOrder")).clear();

                assertTrue((Boolean) invokePrivate("rebuildTabBar",
                        new Class<?>[]{View.class}, bar));
                assertEquals(realCount + 1, bar.getTabCount());
                assertEquals("搜索", tabLabel(bar, searchPos));
                assertTrue(bar.getCenterGapVisible());

                activity.setContentView(host);
                Shadows.shadowOf(Looper.getMainLooper()).idle();
                float density = activity.getResources().getDisplayMetrics().density;
                int widthPx = Math.round(800f * density);
                int widthSpec = View.MeasureSpec.makeMeasureSpec(
                        widthPx, View.MeasureSpec.EXACTLY);
                int heightSpec = View.MeasureSpec.makeMeasureSpec(
                        Math.round(300f * density), View.MeasureSpec.AT_MOST);
                host.measure(widthSpec, heightSpec);
                host.layout(0, 0, widthPx, host.getMeasuredHeight());
                invokePrivate("layoutOs3Bar",
                        new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                        host, bar, center);
                host.measure(widthSpec, heightSpec);
                host.layout(0, 0, widthPx, host.getMeasuredHeight());
                assertPlusCenteredInsideCapsule(host, bar, center);
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void os3CapsuleReservesSideMarginsOnNarrowWidths() throws Exception {
        Activity activity = newActivity();
        ApplicationInfo appInfo = activity.getApplicationInfo();
        int originalFlags = appInfo.flags;
        ApplicationInfo appInfoApp = RuntimeEnvironment.getApplication().getApplicationInfo();
        int originalAppFlags = appInfoApp.flags;
        try {
            appInfo.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
            appInfoApp.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
            RadioGroup radio = new RadioGroup(activity);
            int[] ids = {ID_FIRST, ID_SECOND, 0x1003, 0x1004};
            for (int i = 0; i < ids.length; i++) {
                RadioButton button = new RadioButton(activity);
                button.setId(ids[i]);
                button.setText("标签" + i);
                radio.addView(button);
            }
            radio.check(ID_FIRST);

            FrameLayout host = new FrameLayout(activity);
            Os3FloatingBar bar = new Os3FloatingBar(activity);
            FrameLayout center = new FrameLayout(activity);
            center.setClickable(true);
            host.addView(bar, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            host.addView(center, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            activity.setContentView(host);
            useOs3Mode();
            HeyboxPrefs.setBoolean(App.KEY_GLASS_SEARCH_IN_BAR, true);
            HeyboxPrefs.setString(App.KEY_GLASS_TAB_ORDER,
                    ID_SECOND + ",-1," + ID_FIRST + "," + ids[2] + "," + ids[3]);
            setInstallerField("sRadioBarRef", new WeakReference<>(radio));
            setInstallerField("sHostRef", host);
            setInstallerField("sTabBarRef", new WeakReference<>(bar));
            setInstallerField("sCenterRefStatic", center);
            setInstallerField("sMidTabRef", new WeakReference<View>(null));
            setInstallerField("sBuildSig", "");
            setInstallerField("sSearchTabIndex", -1);
            setInstallerField("sLastTabs", -1);
            setInstallerField("sStableTabs", -1);
            setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
            setInstallerField("sPlusHidden", false);
            ((List<?>) getInstallerField("sVisibleButtons")).clear();
            ((List<?>) getInstallerField("sAppliedOrder")).clear();
            assertTrue((Boolean) invokePrivate("rebuildTabBar",
                    new Class<?>[]{View.class}, bar));
            bar.setOnTabSelectedListener(index -> invokePrivate("handleTabSelected",
                    new Class<?>[]{View.class, int.class}, bar, index));
            invokePrivate("setupTabSelectionSync",
                    new Class<?>[]{RadioGroup.class, View.class}, radio, bar);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            float density = activity.getResources().getDisplayMetrics().density;
            int side = (int) Math.ceil(Os3FloatingMetrics.SIDE_MARGIN_DP * density);
            float[] widthDps = {320f, 360f};
            for (float widthDp : widthDps) {
                for (boolean rtl : new boolean[]{false, true}) {
                    int widthPx = Math.round(widthDp * density);
                    host.setLayoutDirection(
                            rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
                    layoutOs3Host(host, bar, center, widthPx, density);
                    assertEquals(rtl ? View.LAYOUT_DIRECTION_RTL
                            : View.LAYOUT_DIRECTION_LTR, bar.getLayoutDirection());
                    assertTrue("width=" + widthDp + " left margin",
                            bar.getLeft() >= side);
                    assertTrue("width=" + widthDp + " right margin",
                            bar.getRight() <= widthPx - side);
                    Os3FloatingMetrics.Layout expected =
                            Os3FloatingMetrics.computeLayout(
                                    widthPx, 5, true, density, rtl);
                    assertEquals(expected.barWidthPx, bar.getWidth());
                    assertEquals(expected.barLeftPx, bar.getLeft());
                    assertTrue(bar.getCenterGapVisible());
                    assertPlusCenteredInsideCapsule(host, bar, center);
                    for (int i = 0; i < bar.getTabCount(); i++) {
                        View tab = bar.tabViewAt(i);
                        assertNotNull(tab);
                        assertTrue(tab.getWidth() > 0);
                        assertTrue(tab.getLeft() >= 0);
                        assertTrue(tab.getRight() <= bar.getWidth());
                    }

                    HeyboxPrefs.setBoolean(App.KEY_HIDE_ADD, true);
                    invokePrivate("applyOs3BarMode",
                            new Class<?>[]{RadioGroup.class, Os3FloatingBar.class}, radio, bar);
                    layoutOs3Host(host, bar, center, widthPx, density);
                    assertFalse(bar.getCenterGapVisible());
                    assertEquals(View.GONE, center.getVisibility());
                    Os3FloatingMetrics.Layout hidden =
                            Os3FloatingMetrics.computeLayout(
                                    widthPx, 5, false, density, rtl);
                    assertEquals(hidden.barWidthPx, bar.getWidth());
                    assertEquals(hidden.barLeftPx, bar.getLeft());
                    assertTrue(bar.getLeft() >= side);
                    assertTrue(bar.getRight() <= widthPx - side);
                    HeyboxPrefs.setBoolean(App.KEY_HIDE_ADD, false);
                    invokePrivate("applyOs3BarMode",
                            new Class<?>[]{RadioGroup.class, Os3FloatingBar.class}, radio, bar);
                    layoutOs3Host(host, bar, center, widthPx, density);
                }
            }

            int tapWidthPx = Math.round(320f * density);
            host.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            layoutOs3Host(host, bar, center, tapWidthPx, density);
            View firstTab = bar.tabViewAt(0);
            dispatchTap(host,
                    bar.getLeft() + firstTab.getLeft() + firstTab.getWidth() / 2f,
                    bar.getTop() + firstTab.getTop() + firstTab.getHeight() / 2f);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(400L, TimeUnit.MILLISECONDS);
            assertEquals(ID_SECOND, radio.getCheckedRadioButtonId());
            assertEquals(0, bar.getSelectedIndex());
            assertSettledAtTab(bar, 0);
        } finally {
            appInfo.flags = originalFlags;
            appInfoApp.flags = originalAppFlags;
        }
    }

    private static void layoutOs3Host(ViewGroup host, Os3FloatingBar bar, View center,
                                      int widthPx, float density) {
        int heightSpec = View.MeasureSpec.makeMeasureSpec(
                Math.round(300f * density), View.MeasureSpec.AT_MOST);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                heightSpec);
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
        invokePrivate("layoutOs3Bar",
                new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                host, bar, center);
        host.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                heightSpec);
        host.layout(0, 0, widthPx, host.getMeasuredHeight());
    }

    private static String tabLabel(Os3FloatingBar bar, int index) {
        View tab = bar.tabViewAt(index);
        assertNotNull(tab);
        View label = ((ViewGroup) tab).getChildAt(1);
        return ((android.widget.TextView) label).getText().toString();
    }

    @Test
    public void centerElevationTracksBarAfterDensityChange() throws Exception {
        Activity activity = newActivity();
        FrameLayout host = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        bar.setTabs(Arrays.asList(
                new Os3FloatingBar.TabItem("首页", null),
                new Os3FloatingBar.TabItem("热点", null),
                new Os3FloatingBar.TabItem("游戏库", null),
                new Os3FloatingBar.TabItem("我", null)));
        FrameLayout center = new FrameLayout(activity);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        host.addView(center, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        float density = activity.getResources().getDisplayMetrics().density;
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", center);
        setInstallerField("sPlusHidden", false);
        setInstallerField("sDensity", density);
        invokePrivate("layoutOs3Bar",
                new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                host, bar, center);
        assertEquals(bar.getElevation(), center.getElevation(), 0.01f);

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
            assertEquals(40f, bar.getElevation(), 0.01f);
            invokePrivate("layoutOs3Bar",
                    new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                    host, bar, center);
            assertEquals(bar.getElevation(), center.getElevation(), 0.01f);
            assertEquals(40f, center.getElevation(), 0.01f);
        } finally {
            dm.density = oldDensity;
            dm.scaledDensity = oldScaledDensity;
            dm.densityDpi = oldDpi;
        }
    }

    private static void assertPlusCenteredInsideCapsule(
            ViewGroup host, Os3FloatingBar bar, View center) {
        assertTrue(center.getLeft() >= bar.getLeft());
        assertTrue(center.getRight() <= bar.getRight());
        int barCenter2 = bar.getLeft() + bar.getRight();
        int centerCenter2 = center.getLeft() + center.getRight();
        assertTrue(Math.abs(barCenter2 - centerCenter2) <= 2);
        for (int i = 0; i < bar.getTabCount(); i++) {
            View tab = bar.tabViewAt(i);
            assertNotNull(tab);
            int tabLeft = bar.getLeft() + tab.getLeft();
            int tabRight = bar.getLeft() + tab.getRight();
            assertTrue(tabRight <= center.getLeft() || tabLeft >= center.getRight());
        }
    }

    private static Bitmap drawView(View view) {
        Bitmap bitmap = Bitmap.createBitmap(
                view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.TRANSPARENT);
        view.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static void dispatchTap(View host, float x, float y) {
        long downTime = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(
                downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0);
        host.dispatchTouchEvent(down);
        down.recycle();
        MotionEvent up = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0);
        host.dispatchTouchEvent(up);
        up.recycle();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static void dispatchMotion(View host, long downTime, long eventTime,
                                       int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0);
        host.dispatchTouchEvent(event);
        event.recycle();
    }

    private static void dispatchPointers(View host, long downTime, long eventTime,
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
        host.dispatchTouchEvent(event);
        event.recycle();
    }

    private static void assertOs3TabColors(Os3FloatingBar bar, int selected,
                                           int activeColor, int normalColor) {
        for (int i = 0; i < bar.getTabCount(); i++) {
            LinearLayout tab = (LinearLayout) bar.tabViewAt(i);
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

    private static void assertIndicatorAtTab(Os3FloatingBar bar, int index)
            throws Exception {
        View tab = bar.tabViewAt(index);
        assertNotNull(tab);
        Field field = Os3FloatingBar.class.getDeclaredField("mIndicatorRect");
        field.setAccessible(true);
        RectF rect = new RectF((RectF) field.get(bar));
        assertEquals(tab.getLeft(), rect.left, 1f);
        assertEquals(tab.getRight(), rect.right, 1f);
        assertEquals(bar.getPaddingTop(), rect.top, 0.01f);
    }

    private static void assertSettledAtTab(Os3FloatingBar bar, int index)
            throws Exception {
        assertIndicatorAtTab(bar, index);
        Field animatorField =
                Os3FloatingBar.class.getDeclaredField("mIndicatorAnimator");
        animatorField.setAccessible(true);
        assertNull(animatorField.get(bar));
        Field stretchField = Os3FloatingBar.class.getDeclaredField("mDragStretch");
        stretchField.setAccessible(true);
        assertEquals(0f, ((Float) stretchField.get(bar)).floatValue(), 0.0001f);
        Field offsetField = Os3FloatingBar.class.getDeclaredField("mCapsuleOffsetPx");
        offsetField.setAccessible(true);
        assertEquals(0f, ((Float) offsetField.get(bar)).floatValue(), 0.0001f);
        assertEquals(0f, bar.getTranslationX(), 0.0001f);
    }

    private static void dispatchLongPress(View host, float x, float y) {
        long downTime = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(
                downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0);
        host.dispatchTouchEvent(down);
        down.recycle();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                ViewConfiguration.getLongPressTimeout() + 100L,
                TimeUnit.MILLISECONDS);
        MotionEvent up = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0);
        host.dispatchTouchEvent(up);
        up.recycle();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void resetGlassStateRemovesOs3InsetsListener() throws Exception {
        Activity activity = newActivity();
        FrameLayout root = new FrameLayout(activity);
        activity.setContentView(root);
        FrameLayout host = new FrameLayout(activity);
        root.addView(host);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));

        invokePrivate("installOs3InsetsSync",
                new Class<?>[]{ViewGroup.class}, host);
        assertNotNull(getInstallerField("sOs3InsetRoot"));
        assertNotNull(getInstallerField("sOs3InsetListener"));

        invokePrivate("resetGlassState", new Class<?>[]{});
        assertNull(getInstallerField("sOs3InsetRoot"));
        assertNull(getInstallerField("sOs3InsetListener"));
    }

    @Test
    public void searchPanelEntryBindsToSearchTabIndex() throws Exception {
        Activity activity = newActivity();
        FrameLayout content = new FrameLayout(activity);
        activity.setContentView(content);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        bar.setTabs(Arrays.asList(
                new Os3FloatingBar.TabItem("搜索", null),
                new Os3FloatingBar.TabItem("首页", null)));
        content.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        useOs3Mode();
        setInstallerField("sSearchTabIndex", 0);

        invokePrivate("attachPanelEntryToSearchTab",
                new Class<?>[]{View.class, int.class}, bar, 2);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue(hasLongClickListener(bar.tabViewAt(0)));
        assertFalse(hasLongClickListener(bar.tabViewAt(1)));
    }

    @Test
    public void searchLongPressAbandonsGestureAndOnlyOpensPanelOnce() throws Exception {
        Activity activity = newActivity();
        FrameLayout content = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        bar.setTabs(Arrays.asList(
                new Os3FloatingBar.TabItem("搜索", null),
                new Os3FloatingBar.TabItem("首页", null)));
        content.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        activity.setContentView(content);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        if (bar.getWidth() <= 0) {
            bar.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            bar.layout(0, 0, bar.getMeasuredWidth(), bar.getMeasuredHeight());
        }
        useOs3Mode();
        setInstallerField("sSearchTabIndex", 0);
        invokePrivate("attachPanelEntryToSearchTab",
                new Class<?>[]{View.class, int.class}, bar, 2);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AtomicInteger selectedCalls = new AtomicInteger();
        bar.setOnTabSelectedListener(index -> {
            selectedCalls.incrementAndGet();
            bar.setSelectedIndex(index);
        });
        View searchTab = bar.tabViewAt(0);
        View homeTab = bar.tabViewAt(1);
        View.OnLongClickListener original = longClickListener(searchTab);
        assertNotNull(original);
        AtomicInteger panelOpens = new AtomicInteger();
        searchTab.setOnLongClickListener(v -> {
            panelOpens.incrementAndGet();
            return original.onLongClick(v);
        });

        float y = searchTab.getTop() + searchTab.getHeight() / 2f;
        float searchX = searchTab.getLeft() + searchTab.getWidth() / 2f;
        float homeX = homeTab.getLeft() + homeTab.getWidth() / 2f;
        long downTime = SystemClock.uptimeMillis();
        dispatchMotion(bar, downTime, downTime, MotionEvent.ACTION_DOWN,
                searchX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                ViewConfiguration.getLongPressTimeout() + 100L, TimeUnit.MILLISECONDS);
        assertEquals("真实长按应只打开一次面板", 1, panelOpens.get());
        assertNotNull(activity.getWindow().getDecorView()
                .findViewWithTag("betterheybox_glass_sheet"));

        long moveTime = SystemClock.uptimeMillis() + 16L;
        dispatchMotion(bar, downTime, moveTime, MotionEvent.ACTION_MOVE,
                homeX, y);
        dispatchMotion(bar, downTime, moveTime + 16L, MotionEvent.ACTION_UP,
                homeX, y);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(400L, TimeUnit.MILLISECONDS);
        assertEquals("继续横移松手不得再次打开面板", 1, panelOpens.get());
        assertEquals("长按后面板下不得切页", 0, selectedCalls.get());
        assertEquals(0, bar.getSelectedIndex());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void os3BarAppliesCustomOrderFromPrefs() throws Exception {
        Activity activity = newActivity();
        RadioGroup radio = new RadioGroup(activity);
        RadioButton first = new RadioButton(activity);
        first.setId(ID_FIRST);
        first.setText("首页");
        RadioButton second = new RadioButton(activity);
        second.setId(ID_SECOND);
        second.setText("我的");
        radio.addView(first);
        radio.addView(second);
        radio.check(ID_FIRST);

        FrameLayout host = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        host.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        useOs3Mode();
        HeyboxPrefs.setString(App.KEY_GLASS_TAB_ORDER, ID_SECOND + "," + ID_FIRST);
        setInstallerField("sRadioBarRef", new WeakReference<>(radio));
        setInstallerField("sHostRef", host);
        setInstallerField("sTabBarRef", new WeakReference<>(bar));
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", activity.getResources().getDisplayMetrics().density);
        setInstallerField("sPlusHidden", false);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();

        assertTrue((Boolean) invokePrivate("rebuildTabBar",
                new Class<?>[]{View.class}, bar));

        assertEquals(Arrays.asList("我的", "首页"),
                ((LiquidGlassInstaller) INSTALLER).visibleTabLabels());
        assertEquals(1, bar.getSelectedIndex());
    }

    private Activity newActivity() {
        controller = Robolectric.buildActivity(Activity.class).setup();
        return controller.get();
    }

    private static void useOs3Mode() {
        useMiuixMode(true);
    }

    private static void useMiuixClassicMode() {
        useMiuixMode(false);
    }

    private static void useMiuixMode(boolean os3) {
        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, true);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_OS3_FLOATING_BAR, os3);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_SEARCH_IN_BAR, false);
        HeyboxPrefs.setBoolean(App.KEY_HIDE_ADD, false);
        GlassConfig.load(RuntimeEnvironment.getApplication());
    }

    private static void resetPrefs() {
        try {
            Object prefs = singleton(HeyboxPrefs.class);
            setField(HeyboxPrefs.class, prefs, "sPrefs", null);
            setField(HeyboxPrefs.class, prefs, "sContext", null);
            setField(HeyboxPrefs.class, prefs, "diskStamp", -1L);
            setField(HeyboxPrefs.class, prefs, "diskBooleans", null);
            setField(HeyboxPrefs.class, prefs, "lastLocalWriteAt", 0L);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        Application app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences(HeyboxPrefs.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().clear().commit();
        HeyboxPrefs.init(app);
        GlassConfig.resetDefaults();
    }

    private static void resetInstallerState() {
        setInstallerField("sHostRef", null);
        setInstallerField("sCandidateMainRef", null);
        setInstallerField("sCandidateRequestId", 0L);
        setInstallerField("sRequestSeq", 0L);
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sRadioBarRef", new WeakReference<RadioGroup>(null));
        setInstallerField("sTabBarRef", new WeakReference<View>(null));
        setInstallerField("sWrappedListener", null);
        setInstallerField("sOriginalCheckedListener", null);
        setInstallerField("sSyncing", false);
        setInstallerField("sTabBarActive", false);
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", 0f);
        setInstallerField("sPlusHidden", false);
        setInstallerField("sCircleMode", false);
        setInstallerField("sOs3InsetRoot", null);
        setInstallerField("sOs3InsetListener", null);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();
    }

    private static boolean hasLongClickListener(View view) throws Exception {
        return longClickListener(view) != null;
    }

    private static View.OnLongClickListener longClickListener(View view) throws Exception {
        if (view == null) {
            return null;
        }
        Field infoField = View.class.getDeclaredField("mListenerInfo");
        infoField.setAccessible(true);
        Object info = infoField.get(view);
        if (info == null) {
            return null;
        }
        Field listenerField = info.getClass().getDeclaredField("mOnLongClickListener");
        listenerField.setAccessible(true);
        return (View.OnLongClickListener) listenerField.get(info);
    }

    private static void mountRadio(Activity activity, RadioGroup radio) {
        activity.setContentView(radio);
        radio.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST));
        radio.layout(0, 0, radio.getMeasuredWidth(), radio.getMeasuredHeight());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static Bitmap drawDrawable(Drawable drawable, int width, int height) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.TRANSPARENT);
        drawable.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static Drawable.Callback noopCallback() {
        return new Drawable.Callback() {
            @Override
            public void invalidateDrawable(Drawable who) {
            }

            @Override
            public void scheduleDrawable(Drawable who, Runnable what, long when) {
            }

            @Override
            public void unscheduleDrawable(Drawable who, Runnable what) {
            }
        };
    }

    private static final class FixedSizeView extends View {
        private final int width;
        private final int height;

        FixedSizeView(Context context, int width, int height) {
            super(context);
            this.width = width;
            this.height = height;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(width, height);
        }
    }

    private static final class PixelDrawable extends Drawable {
        private final Paint paint = new Paint();
        private ColorStateList tintList;

        PixelDrawable(int color) {
            paint.setColor(color);
        }

        @Override
        public void draw(Canvas canvas) {
            canvas.drawRect(getBounds(), paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public void setTintList(ColorStateList tint) {
            tintList = tint;
        }

        ColorStateList getRecordedTint() {
            return tintList;
        }

        @Override
        public ColorFilter getColorFilter() {
            return paint.getColorFilter();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static Object invokePrivate(String name, Class<?>[] paramTypes, Object... args) {
        try {
            Method method = INSTALLER_CLASS.getDeclaredMethod(name, paramTypes);
            method.setAccessible(true);
            Object target = Modifier.isStatic(method.getModifiers()) ? null : INSTALLER;
            return method.invoke(target, args);
        } catch (ReflectiveOperationException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new AssertionError(cause);
        }
    }

    private static Object getInstallerField(String name) {
        try {
            Field f = INSTALLER_CLASS.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(Modifier.isStatic(f.getModifiers()) ? null : INSTALLER);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void setInstallerField(String name, Object value) {
        try {
            Field f = INSTALLER_CLASS.getDeclaredField(name);
            f.setAccessible(true);
            f.set(Modifier.isStatic(f.getModifiers()) ? null : INSTALLER, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Object singleton(Class<?> cls) {
        try {
            return cls.getField("INSTANCE").get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void setField(Class<?> cls, Object instance, String name, Object value)
            throws ReflectiveOperationException {
        Field f = cls.getDeclaredField(name);
        f.setAccessible(true);
        f.set(instance, value);
    }
}
