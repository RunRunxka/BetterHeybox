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
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;

import com.better.heybox.App;
import com.better.heybox.HeyboxPrefs;
import com.better.heybox.liquidglass.os3.Os3FloatingBar;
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
    public void layoutOs3BarRespectsRtlAndLtrSpacing() throws Exception {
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
                    new Os3FloatingBar.TabItem("我的", null),
                    new Os3FloatingBar.TabItem("消息", null)));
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
            int gapPx = Math.round(8f * density);
            int widthSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY);
            int heightSpec = View.MeasureSpec.makeMeasureSpec(
                    Math.round(300f * density), View.MeasureSpec.AT_MOST);
            host.measure(widthSpec, heightSpec);
            host.layout(0, 0, widthPx, host.getMeasuredHeight());
            assertEquals(widthPx, host.getWidth());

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
            assertEquals(gapPx, bar.getLeft() - center.getRight());
            assertTrue(bar.getLeft() > center.getRight());

            host.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            assertEquals(View.LAYOUT_DIRECTION_LTR, host.getLayoutDirection());
            invokePrivate("layoutOs3Bar",
                    new Class<?>[]{ViewGroup.class, Os3FloatingBar.class, View.class},
                    host, bar, center);
            host.measure(widthSpec, heightSpec);
            host.layout(0, 0, widthPx, host.getMeasuredHeight());
            assertEquals(gapPx, center.getLeft() - bar.getRight());
            assertTrue(center.getLeft() > bar.getRight());
        } finally {
            appInfo.flags = originalFlags;
            appInfoApp.flags = originalAppFlags;
        }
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
        if (view == null) {
            return false;
        }
        Field infoField = View.class.getDeclaredField("mListenerInfo");
        infoField.setAccessible(true);
        Object info = infoField.get(view);
        if (info == null) {
            return false;
        }
        Field listenerField = info.getClass().getDeclaredField("mOnLongClickListener");
        listenerField.setAccessible(true);
        return listenerField.get(info) != null;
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
