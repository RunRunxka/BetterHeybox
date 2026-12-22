package com.better.heybox.liquidglass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.RelativeLayout;

import com.better.heybox.App;
import com.better.heybox.HeyboxPrefs;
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
import org.robolectric.shadows.ShadowLooper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class,
        shadows = {FakeIdResourcesShadow.class})
public class LiquidGlassInstallerTest {

    private static final Class<?> INSTALLER_CLASS = LiquidGlassInstaller.class;
    private static final Object INSTALLER = singleton(INSTALLER_CLASS);
    private static final Object PREFS = singleton(HeyboxPrefs.class);

    private static final Class<?> CONTROL_CLASS;
    private static final Class<?> SNAPSHOT_CLASS;

    static {
        try {
            CONTROL_CLASS = Class.forName(
                    "com.better.heybox.liquidglass.LiquidGlassInstaller$ControlSnapshot");
            SNAPSHOT_CLASS = Class.forName(
                    "com.better.heybox.liquidglass.LiquidGlassInstaller$BarSnapshot");
        } catch (ClassNotFoundException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final List<ActivityController<TestActivity>> controllers = new ArrayList<>();

    @Before
    public void setUp() {
        resetInstallerState();
        resetPrefs();
    }

    @After
    public void tearDown() {
        for (ActivityController<TestActivity> controller : controllers) {
            try {
                controller.pause().stop().destroy();
            } catch (Throwable ignored) {
            }
        }
        controllers.clear();
        resetInstallerState();
    }

    // ==================== 恢复顺序 ====================

    @Test
    public void restoreOrder_retriesFailedBarAndKeepsOriginalOrder() {
        TestActivity activity = newActivity();
        FaultyGroup root = attachRoot(activity);
        FrameLayout bar = new FrameLayout(activity);
        View tips = new View(activity);
        View other = new View(activity);
        root.addView(bar);
        root.addView(tips);
        root.addView(other);
        Object barControl = newControl(bar, root, 0);
        Object tipsControl = newControl(tips, root, 1);
        detach(barControl, root);
        detach(tipsControl, root);
        Object snapshot = newBarSnapshot(activity, root, barControl, tipsControl, null);
        setInstallerField("sSnapshot", snapshot);
        root.failOnce(bar, true);

        assertFalse(restoreOriginalLayout(snapshot));
        assertSame(snapshot, getInstallerField("sSnapshot"));
        assertTrue((Boolean) getSnapField(snapshot, "restoreFailed"));
        assertChildOrder(root, tips, other);

        assertTrue(restoreOriginalLayout(snapshot));
        assertNull(getInstallerField("sSnapshot"));
        assertChildOrder(root, bar, tips, other);
    }

    @Test
    public void restoreOrder_exceptionAfterInsertDoesNotShiftFollowingIndexes() {
        TestActivity activity = newActivity();
        FaultyGroup root = attachRoot(activity);
        FrameLayout bar = new FrameLayout(activity);
        View tips = new View(activity);
        View other = new View(activity);
        root.addView(bar);
        root.addView(tips);
        root.addView(other);
        Object barControl = newControl(bar, root, 0);
        Object tipsControl = newControl(tips, root, 1);
        detach(barControl, root);
        detach(tipsControl, root);
        Object snapshot = newBarSnapshot(activity, root, barControl, tipsControl, null);
        setInstallerField("sSnapshot", snapshot);
        root.failOnce(bar, false);

        assertFalse(restoreOriginalLayout(snapshot));
        assertSame(snapshot, getInstallerField("sSnapshot"));
        assertTrue((Boolean) getSnapField(snapshot, "restoreFailed"));
        assertChildOrder(root, bar, tips, other);

        assertTrue(restoreOriginalLayout(snapshot));
        assertNull(getInstallerField("sSnapshot"));
        assertChildOrder(root, bar, tips, other);
    }

    // ==================== 原版恢复 ====================

    @Test
    public void classicSwitch_stopsOnUninstallFailureAndRestoresOnNextEntry() {
        useGlassMode(false);
        TestActivity activity = newActivity();
        InstalledFixture fixture = createInstalledFixture(activity);
        activity.registerView(FakeIdResourcesShadow.ID_ROOT, fixture.root);
        fixture.root.failOnce(fixture.bar, true);
        setInstallerField("sSnapshot", fixture.snapshot);
        setInstallerField("sMainRef", new WeakReference<>(activity));

        ShadowLooper looper = shadowOf(Looper.getMainLooper());
        looper.idle();
        Duration nextBefore = looper.getNextScheduledTaskTime();
        Duration lastBefore = looper.getLastScheduledTaskTime();
        View decor = activity.getWindow().getDecorView();
        int flagsBefore = decor.getSystemUiVisibility();

        LiquidGlassInstaller.applyGlassEnabled(activity);

        assertEquals(nextBefore, looper.getNextScheduledTaskTime());
        assertEquals(lastBefore, looper.getLastScheduledTaskTime());
        assertEquals(flagsBefore, decor.getSystemUiVisibility());
        assertSame(fixture.snapshot, getInstallerField("sSnapshot"));
        assertTrue((Boolean) getSnapField(fixture.snapshot, "restoreFailed"));
        assertNull(fixture.host.getParent());
        assertChildOrder(fixture.root, fixture.tips, fixture.other);

        activity.registerView(FakeIdResourcesShadow.ID_BAR, fixture.bar);
        LiquidGlassInstaller.applyGlassEnabled(activity);

        assertNull(getInstallerField("sSnapshot"));
        assertChildOrder(fixture.root, fixture.bar, fixture.tips, fixture.other);
        assertTrue((decor.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
    }

    // ==================== 双实例故障 ====================

    @Test
    public void installOnActivityBDoesNotOverwritePendingSnapshotOfAliveActivityA() {
        useGlassMode(true);
        InstallableActivity a = createInstallableActivity();
        scheduleAndIdle(a.activity);
        Object snapshotA = getInstallerField("sSnapshot");
        assertNotNull(snapshotA);
        assertSame(a.activity, getSnapField(snapshotA, "activity"));

        useGlassMode(false);
        a.root.failOnce(a.bar, true);
        LiquidGlassInstaller.applyGlassEnabled(a.activity);
        assertSame(snapshotA, getInstallerField("sSnapshot"));
        assertTrue((Boolean) getSnapField(snapshotA, "restoreFailed"));

        useGlassMode(true);
        a.root.failOnce(a.bar, true);
        InstallableActivity b = createInstallableActivity();
        scheduleAndIdle(b.activity);

        assertSame(snapshotA, getInstallerField("sSnapshot"));
        assertTrue((Boolean) getSnapField(snapshotA, "restoreFailed"));
        assertChildOrder(b.root, b.bar);
        assertNull(getInstallerField("sHostRef"));
    }

    @Test
    public void returningToActivityADoesNotReuseSnapshotOfActivityB() {
        useGlassMode(true);
        InstallableActivity a = createInstallableActivity();
        scheduleAndIdle(a.activity);
        Object snapshotA = getInstallerField("sSnapshot");
        assertNotNull(snapshotA);

        InstallableActivity b = createInstallableActivity();
        scheduleAndIdle(b.activity);
        Object snapshotB = getInstallerField("sSnapshot");
        assertNotNull(snapshotB);
        assertNotSame(snapshotA, snapshotB);
        assertSame(b.activity, getSnapField(snapshotB, "activity"));
        assertChildOrder(a.root, a.bar);
        View hostB = (View) getSnapField(snapshotB, "host");
        assertSame(b.root, hostB.getParent());

        scheduleAndIdle(a.activity);
        Object snapshotA2 = getInstallerField("sSnapshot");
        assertNotNull(snapshotA2);
        assertNotSame(snapshotB, snapshotA2);
        assertSame(a.activity, getSnapField(snapshotA2, "activity"));
        assertSame(a.root, getSnapField(snapshotA2, "root"));
        assertChildOrder(b.root, b.bar);
        assertNull(hostB.getParent());
        View hostA = (View) getSnapField(snapshotA2, "host");
        assertSame(a.root, hostA.getParent());
        assertSame(a.bar, ((ViewGroup) hostA).getChildAt(0));
    }

    @Test
    public void uninstallActivityAWithStaleGlassHostIsBlockedWhenSnapshotBelongsToB() {
        useGlassMode(true);
        InstallableActivity b = createInstallableActivity();
        scheduleAndIdle(b.activity);
        Object snapshotB = getInstallerField("sSnapshot");
        assertNotNull(snapshotB);
        View hostB = (View) getSnapField(snapshotB, "host");
        assertSame(b.root, hostB.getParent());

        InstallableActivity a = createInstallableActivity();
        a.root.removeView(a.bar);
        View staleHost = new View(a.activity);
        staleHost.setTag(glassTag());
        a.root.addView(staleHost);
        setInstallerField("sMainRef", null);

        LiquidGlassInstaller.applyGlassStyle(a.activity);

        assertSame(snapshotB, getInstallerField("sSnapshot"));
        assertSame(hostB, getSnapField(snapshotB, "host"));
        assertSame(b.root, hostB.getParent());
        assertChildOrder(b.root, hostB);
        assertChildOrder(a.root, staleHost);
        assertNull(a.bar.getParent());
    }

    @Test
    public void staleDelayedRetryFromActivityAKeepsActivityBGlassHost() {
        useGlassMode(true);
        TestActivity activityA = newActivity();
        LiquidGlassInstaller.scheduleInstall(activityA);
        ShadowLooper looper = shadowOf(Looper.getMainLooper());
        looper.idle();

        InstallableActivity b = createInstallableActivity();
        scheduleAndIdle(b.activity);
        Object snapshotB = getInstallerField("sSnapshot");
        assertNotNull(snapshotB);
        View hostB = (View) getSnapField(snapshotB, "host");
        assertNotNull(hostB);
        assertSame(b.root, hostB.getParent());
        assertChildOrder(b.root, hostB);

        FaultyGroup rootA = new FaultyGroup(activityA);
        rootA.setId(FakeIdResourcesShadow.ID_ROOT);
        activityA.registerView(FakeIdResourcesShadow.ID_ROOT, rootA);
        looper.idleFor(200, TimeUnit.MILLISECONDS);

        assertSame(snapshotB, getInstallerField("sSnapshot"));
        assertSame(hostB, getInstallerField("sHostRef"));
        assertSame(b.root, hostB.getParent());
        assertChildOrder(b.root, hostB);
    }

    // ==================== 标签映射一致性 ====================

    @Test
    @SuppressWarnings("unchecked")
    public void setTabsFailureKeepsExistingTabMapping() throws Exception {
        TestActivity activity = newActivity();
        RadioGroup bar = new RadioGroup(activity);
        RadioButton first = new RadioButton(activity);
        first.setId(0x1001);
        first.setText("Home");
        RadioButton second = new RadioButton(activity);
        second.setId(0x1002);
        second.setText("Me");
        bar.addView(first);
        bar.addView(second);

        RadioButton oldButton = new RadioButton(activity);
        oldButton.setId(0x2001);
        setInstallerField("sRadioBarRef", new WeakReference<>(bar));
        setInstallerField("sHostRef", new FrameLayout(activity));
        setInstallerField("sBuildSig", "stale");
        setInstallerField("sSearchTabIndex", 4);
        List<RadioButton> visibleButtons =
                (List<RadioButton>) getInstallerField("sVisibleButtons");
        visibleButtons.clear();
        visibleButtons.add(oldButton);
        List<Integer> appliedOrder =
                (List<Integer>) getInstallerField("sAppliedOrder");
        appliedOrder.clear();
        appliedOrder.add(0x2001);

        LiquidGlassTabBar tabBar = new LiquidGlassTabBar(activity);
        Field tabsRow = LiquidGlassTabBar.class.getDeclaredField("tabsRow");
        tabsRow.setAccessible(true);
        tabsRow.set(tabBar, null);

        Object rebuilt = invokePrivate("rebuildTabBar",
                new Class<?>[]{LiquidGlassTabBar.class}, tabBar);

        assertEquals(Boolean.FALSE, rebuilt);
        assertEquals(1, visibleButtons.size());
        assertSame(oldButton, visibleButtons.get(0));
        assertEquals(Collections.singletonList(0x2001), appliedOrder);
        assertEquals(4, getInstallerField("sSearchTabIndex"));
        assertEquals("", getInstallerField("sBuildSig"));
    }

    // ==================== 测试夹具与工具 ====================

    public static class TestActivity extends Activity {

        private final Map<Integer, View> viewById = new HashMap<>();

        public TestActivity() {
        }

        void registerView(int id, View view) {
            viewById.put(id, view);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T extends View> T findViewById(int id) {
            View view = viewById.get(id);
            return view != null ? (T) view : super.findViewById(id);
        }
    }

    private static final class FaultyGroup extends RelativeLayout {

        private View failView;
        private boolean failBeforeInsert;
        private int failuresLeft;

        FaultyGroup(Context context) {
            super(context);
        }

        void failOnce(View view, boolean beforeInsert) {
            failView = view;
            failBeforeInsert = beforeInsert;
            failuresLeft = 1;
        }

        @Override
        public void addView(View child, int index, ViewGroup.LayoutParams params) {
            if (child == failView && failuresLeft > 0) {
                failuresLeft--;
                if (!failBeforeInsert) {
                    super.addView(child, index, params);
                }
                throw new IllegalStateException("injected addView failure");
            }
            super.addView(child, index, params);
        }
    }

    private static final class InstalledFixture {

        final TestActivity activity;
        final FaultyGroup root;
        final FrameLayout host;
        final FrameLayout bar;
        final View tips;
        final View other;
        final Object snapshot;

        InstalledFixture(TestActivity activity, FaultyGroup root, FrameLayout host,
                         FrameLayout bar, View tips, View other, Object snapshot) {
            this.activity = activity;
            this.root = root;
            this.host = host;
            this.bar = bar;
            this.tips = tips;
            this.other = other;
            this.snapshot = snapshot;
        }
    }

    private static final class InstallableActivity {

        final TestActivity activity;
        final FaultyGroup root;
        final FrameLayout bar;

        InstallableActivity(TestActivity activity, FaultyGroup root, FrameLayout bar) {
            this.activity = activity;
            this.root = root;
            this.bar = bar;
        }
    }

    private TestActivity newActivity() {
        ActivityController<TestActivity> controller =
                Robolectric.buildActivity(TestActivity.class).setup();
        controllers.add(controller);
        return controller.get();
    }

    private InstallableActivity createInstallableActivity() {
        TestActivity activity = newActivity();
        FaultyGroup root = attachRoot(activity);
        FrameLayout bar = new FrameLayout(activity);
        bar.setId(FakeIdResourcesShadow.ID_BAR);
        root.addView(bar);
        activity.registerView(FakeIdResourcesShadow.ID_ROOT, root);
        activity.registerView(FakeIdResourcesShadow.ID_BAR, bar);
        return new InstallableActivity(activity, root, bar);
    }

    private static void scheduleAndIdle(TestActivity activity) {
        LiquidGlassInstaller.scheduleInstall(activity);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static FaultyGroup attachRoot(TestActivity activity) {
        FaultyGroup root = new FaultyGroup(activity);
        root.setId(FakeIdResourcesShadow.ID_ROOT);
        return root;
    }

    private static InstalledFixture createInstalledFixture(TestActivity activity) {
        FaultyGroup root = attachRoot(activity);
        FrameLayout bar = new FrameLayout(activity);
        bar.setId(FakeIdResourcesShadow.ID_BAR);
        View tips = new View(activity);
        View other = new View(activity);
        root.addView(bar);
        root.addView(tips);
        root.addView(other);
        Object barControl = newControl(bar, root, 0);
        Object tipsControl = newControl(tips, root, 1);
        detach(barControl, root);
        detach(tipsControl, root);
        FrameLayout host = new FrameLayout(activity);
        host.addView(bar);
        host.addView(tips);
        root.addView(host);
        Object snapshot = newBarSnapshot(activity, root, barControl, tipsControl, null);
        setSnapField(snapshot, "host", host);
        return new InstalledFixture(activity, root, host, bar, tips, other, snapshot);
    }

    private static void useGlassMode(boolean liquidGlass) {
        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, liquidGlass);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER, "");
        GlassConfig.load(RuntimeEnvironment.getApplication());
    }

    private static void resetPrefs() {
        setField(HeyboxPrefs.class, PREFS, "sPrefs", null);
        setField(HeyboxPrefs.class, PREFS, "sContext", null);
        setField(HeyboxPrefs.class, PREFS, "diskStamp", -1L);
        setField(HeyboxPrefs.class, PREFS, "diskBooleans", null);
        setField(HeyboxPrefs.class, PREFS, "lastLocalWriteAt", 0L);
        Application app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("betterheybox", Context.MODE_PRIVATE)
                .edit().clear().commit();
        HeyboxPrefs.init(app);
        GlassConfig.resetDefaults();
    }

    private static void resetInstallerState() {
        setInstallerField("sMainRef", null);
        setInstallerField("sSnapshot", null);
        setInstallerField("sSyncGen", 0);
        setInstallerField("sHostRef", null);
        setInstallerField("sWrappedListener", null);
        setInstallerField("sOriginalCheckedListener", null);
        setInstallerField("sMidPreDraw", null);
        setInstallerField("sSearchVisibilityListener", null);
        setInstallerField("sSearchVisibilityRoot", new WeakReference<View>(null));
        setInstallerField("sTabBarRef", new WeakReference<View>(null));
        setInstallerField("sRadioBarRef", new WeakReference<RadioGroup>(null));
        setInstallerField("sMidTabRef", new WeakReference<View>(null));
        setInstallerField("sSearchIconRef", new WeakReference<View>(null));
        setInstallerField("sSearchTitleBarRef", new WeakReference<View>(null));
        setInstallerField("sCenterRefStatic", null);
        setInstallerField("sGlassCircleRef", null);
        setInstallerField("sContentViewRef", null);
        setInstallerField("sTabBarActive", false);
        setInstallerField("sSyncing", false);
        setInstallerField("sBuildSig", "");
        setInstallerField("sSearchTabIndex", -1);
        setInstallerField("sLastTabs", -1);
        setInstallerField("sStableTabs", -1);
        setInstallerField("sDensity", 0f);
        setInstallerField("sBasePadBottom", 0);
        setInstallerField("sInstallPadBottom", 0);
        setInstallerField("sNavPad", 0);
        setInstallerField("sPlusHidden", false);
        setInstallerField("sCircleMode", false);
        setInstallerField("sClassicImmersive", false);
        setInstallerField("sClassicBarHeight", -1);
        setInstallerField("sClassicBarPadBottom", -1);
        setInstallerField("sClassicMidMargin", -1);
        setInstallerField("sChromeLight", false);
        setInstallerField("sFitActive", false);
        setInstallerField("sSnapWidthChanges", false);
        setInstallerField("sTabShiftAnimator", null);
        setInstallerField("sBarWidthAnimator", null);
        setInstallerField("sDropletSizeAnimator", null);
        setInstallerField("sCenterAnimator", null);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();
        ((Map<?, ?>) getInstallerField("sHiddenSearchIcons")).clear();
        ((Map<?, ?>) getInstallerField("sRepurposedTitleBars")).clear();
    }

    private static Object newControl(View view, ViewGroup parent, int index) {
        try {
            Constructor<?> constructor = CONTROL_CLASS.getDeclaredConstructor(
                    View.class, ViewGroup.class, int.class, ViewGroup.LayoutParams.class);
            constructor.setAccessible(true);
            return constructor.newInstance(view, parent, index, view.getLayoutParams());
        } catch (ReflectiveOperationException e) {
            throw rethrow(e);
        }
    }

    private static Object newBarSnapshot(Activity activity, ViewGroup root,
                                         Object bar, Object tips, Object midTab) {
        try {
            Constructor<?> constructor = SNAPSHOT_CLASS.getDeclaredConstructor(
                    ViewGroup.class, Activity.class, CONTROL_CLASS, CONTROL_CLASS,
                    CONTROL_CLASS, int[].class);
            constructor.setAccessible(true);
            return constructor.newInstance(root, activity, bar, tips, midTab, null);
        } catch (ReflectiveOperationException e) {
            throw rethrow(e);
        }
    }

    private static void detach(Object control, ViewGroup root) {
        try {
            Method method = CONTROL_CLASS.getDeclaredMethod("detachFrom", ViewGroup.class);
            method.setAccessible(true);
            method.invoke(control, root);
        } catch (ReflectiveOperationException e) {
            throw rethrow(e);
        }
    }

    private static boolean restoreOriginalLayout(Object snapshot) {
        return (Boolean) invokePrivate("restoreOriginalLayout",
                new Class<?>[]{SNAPSHOT_CLASS}, snapshot);
    }

    private static Object invokePrivate(String name, Class<?>[] paramTypes, Object... args) {
        try {
            Method method = INSTALLER_CLASS.getDeclaredMethod(name, paramTypes);
            method.setAccessible(true);
            Object target = Modifier.isStatic(method.getModifiers()) ? null : INSTALLER;
            return method.invoke(target, args);
        } catch (ReflectiveOperationException e) {
            throw rethrow(e);
        }
    }

    private static Object getSnapField(Object snapshot, String name) {
        try {
            return field(SNAPSHOT_CLASS, name).get(snapshot);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static void setSnapField(Object snapshot, String name, Object value) {
        try {
            field(SNAPSHOT_CLASS, name).set(snapshot, value);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static Object getInstallerField(String name) {
        return getField(INSTALLER_CLASS, INSTALLER, name);
    }

    private static void setInstallerField(String name, Object value) {
        setField(INSTALLER_CLASS, INSTALLER, name, value);
    }

    private static Object getField(Class<?> cls, Object instance, String name) {
        try {
            Field f = field(cls, name);
            return f.get(Modifier.isStatic(f.getModifiers()) ? null : instance);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static void setField(Class<?> cls, Object instance, String name, Object value) {
        try {
            Field f = field(cls, name);
            f.set(Modifier.isStatic(f.getModifiers()) ? null : instance, value);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static Field field(Class<?> cls, String name) {
        try {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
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

    private static Object glassTag() {
        try {
            Class<?> cls = Class.forName(
                    "com.better.heybox.liquidglass.LiquidGlassHostLayout");
            Field f = cls.getDeclaredField("GLASS_TAG");
            f.setAccessible(true);
            return f.get(null);
        } catch (ReflectiveOperationException e) {
            throw rethrow(e);
        }
    }

    private static List<View> children(ViewGroup group) {
        List<View> out = new ArrayList<>();
        for (int i = 0; i < group.getChildCount(); i++) {
            out.add(group.getChildAt(i));
        }
        return out;
    }

    private static void assertChildOrder(ViewGroup group, View... expected) {
        assertEquals(Arrays.asList(expected), children(group));
    }

    private static RuntimeException rethrow(Throwable t) {
        Throwable cause = t;
        if (cause instanceof InvocationTargetException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof RuntimeException) {
            return (RuntimeException) cause;
        }
        if (cause instanceof Error) {
            throw (Error) cause;
        }
        throw new AssertionError(cause);
    }
}
