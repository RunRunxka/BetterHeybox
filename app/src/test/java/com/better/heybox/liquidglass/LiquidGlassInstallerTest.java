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
import android.graphics.Insets;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.RelativeLayout;

import com.better.heybox.App;
import com.better.heybox.GlassProvider;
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
import java.util.concurrent.atomic.AtomicInteger;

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
    public void classicSwitch_stopsOnUninstallFailureAndRestoresOnNextEntry() throws Exception {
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
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(activity));
        assertTrue(windowControllerMap("STATES").containsKey(activity));
    }

    @Test
    public void classicRetryViaScheduleInstallKeepsImmersiveFlagsAndRefreshMembership()
            throws Exception {
        useGlassMode(false);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        TestActivity activity = newActivity();
        InstalledFixture fixture = createInstalledFixture(activity);
        activity.registerView(FakeIdResourcesShadow.ID_ROOT, fixture.root);
        activity.registerView(FakeIdResourcesShadow.ID_BAR, fixture.bar);
        fixture.root.failOnce(fixture.bar, true);
        setInstallerField("sSnapshot", fixture.snapshot);
        setInstallerField("sMainRef", new WeakReference<>(activity));
        View decor = activity.getWindow().getDecorView();
        int flagsBefore = decor.getSystemUiVisibility();

        LiquidGlassInstaller.applyGlassEnabled(activity);
        assertSame(fixture.snapshot, getInstallerField("sSnapshot"));
        assertTrue((Boolean) getSnapField(fixture.snapshot, "restoreFailed"));
        assertEquals(flagsBefore, decor.getSystemUiVisibility());

        LiquidGlassInstaller.scheduleInstall(activity);
        shadowOf(Looper.getMainLooper()).idle();

        assertNull(getInstallerField("sSnapshot"));
        assertChildOrder(fixture.root, fixture.bar, fixture.tips, fixture.other);
        assertTrue("回挂成功后应补回沉浸 flags",
                (decor.getSystemUiVisibility()
                        & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(activity));
        assertTrue(windowControllerMap("STATES").containsKey(activity));
        WindowImmersiveController.refresh();
        assertTrue((decor.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
    }

    @Test
    public void classicOwnerSwitchReleasesOldActivityWindowBeforeYield() throws Exception {
        useGlassMode(false);
        TestActivity a = newActivity();
        FrameLayout rootA = new FrameLayout(a);
        FrameLayout barA = new FrameLayout(a);
        rootA.addView(barA, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 180));
        a.setContentView(rootA);
        barA.setPadding(0, 0, 0, 40);
        a.registerView(FakeIdResourcesShadow.ID_ROOT, rootA);
        a.registerView(FakeIdResourcesShadow.ID_BAR, barA);
        setInstallerField("sClassicImmersive", true);
        setInstallerField("sClassicBarHeight", 100);
        setInstallerField("sClassicBarPadBottom", 10);
        setInstallerField("sClassicMidMargin", -1);
        setInstallerField("sClassicBarRef", new WeakReference<ViewGroup>(barA));
        setInstallerField("sClassicMidRef", new WeakReference<View>(null));
        setInstallerField("sClassicOwnerRef", new WeakReference<>(a));
        View decorA = a.getWindow().getDecorView();
        int beforeA = decorA.getSystemUiVisibility();
        WindowImmersiveController.apply(a);
        assertTrue((decorA.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);

        TestActivity b = newActivity();
        FrameLayout rootB = new FrameLayout(b);
        FrameLayout barB = new FrameLayout(b);
        rootB.addView(barB, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 120));
        b.setContentView(rootB);
        barB.setPadding(0, 0, 0, 20);
        b.registerView(FakeIdResourcesShadow.ID_ROOT, rootB);
        b.registerView(FakeIdResourcesShadow.ID_BAR, barB);
        View decorB = b.getWindow().getDecorView();
        int beforeB = decorB.getSystemUiVisibility();
        WindowImmersiveController.apply(b);
        int activeB = decorB.getSystemUiVisibility();
        assertTrue((activeB & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        GlassConfig.immersiveGestureNavigation = false;

        invokePrivate("applyClassicImmersive",
                new Class<?>[]{Activity.class}, b);
        assertFalse((Boolean) getInstallerField("sClassicImmersive"));
        assertEquals(100, barA.getLayoutParams().height);
        assertEquals(10, barA.getPaddingBottom());
        assertEquals(beforeA, decorA.getSystemUiVisibility());
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(a));
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));
        assertEquals(activeB, decorB.getSystemUiVisibility());

        setInstallerField("sMainRef", new WeakReference<>(b));
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.applyGlassStyle(b);
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(b));
        LiquidGlassInstaller.refreshGlass();
        assertEquals(beforeA, decorA.getSystemUiVisibility());
        assertEquals(beforeB, decorB.getSystemUiVisibility());
    }

    @Test
    public void zeroInsetClassicHandoffReleasesOldWindowBeforeHbmodRefresh()
            throws Exception {
        for (int kind = 0; kind < 3; kind++) {
            useGlassMode(false);
            HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
            GlassConfig.immersiveGestureNavigation = true;
            TestActivity a = newActivity();
            if (kind >= 1) {
                FrameLayout rootA = new FrameLayout(a);
                a.registerView(FakeIdResourcesShadow.ID_ROOT, rootA);
                if (kind == 2) {
                    FrameLayout barA = new FrameLayout(a);
                    rootA.addView(barA, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, 180));
                    a.registerView(FakeIdResourcesShadow.ID_BAR, barA);
                }
            }
            View decorA = a.getWindow().getDecorView();
            int beforeA = decorA.getSystemUiVisibility();
            LiquidGlassInstaller.scheduleInstall(a);
            ShadowLooper looper = shadowOf(Looper.getMainLooper());
            looper.idle();
            assertTrue("kind=" + kind + " A 窗口应已应用",
                    (decorA.getSystemUiVisibility()
                            & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
            assertTrue(windowControllerMap("ACTIVITIES").containsKey(a));
            assertFalse((Boolean) getInstallerField("sClassicImmersive"));

            TestActivity b = newActivity();
            FrameLayout rootB = new FrameLayout(b);
            FrameLayout barB = new FrameLayout(b);
            rootB.addView(barB, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 120));
            barB.setPadding(0, 0, 0, 20);
            b.registerView(FakeIdResourcesShadow.ID_ROOT, rootB);
            b.registerView(FakeIdResourcesShadow.ID_BAR, barB);
            View decorB = b.getWindow().getDecorView();
            int beforeB = decorB.getSystemUiVisibility();
            LiquidGlassInstaller.scheduleInstall(b);
            looper.idle();
            assertEquals("kind=" + kind + " 旧 A 窗口应释放",
                    beforeA, decorA.getSystemUiVisibility());
            assertFalse(windowControllerMap("ACTIVITIES").containsKey(a));
            assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));
            int activeB = decorB.getSystemUiVisibility();
            assertTrue((activeB & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);

            looper.idleFor(200, TimeUnit.MILLISECONDS);
            assertEquals(beforeA, decorA.getSystemUiVisibility());
            Object mainRef = getInstallerField("sMainRef");
            assertNotNull(mainRef);
            assertSame(b, ((WeakReference<?>) mainRef).get());

            HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                    GlassProvider.PROVIDER_HBMOD);
            LiquidGlassInstaller.applyGlassStyle(b);
            assertEquals(beforeB, decorB.getSystemUiVisibility());
            assertFalse(windowControllerMap("ACTIVITIES").containsKey(b));
            LiquidGlassInstaller.refreshGlass();
            assertEquals("kind=" + kind + " refresh 不应影响旧 A",
                    beforeA, decorA.getSystemUiVisibility());
            assertEquals(beforeB, decorB.getSystemUiVisibility());
        }
    }

    @Test
    public void invalidNewMainKeepsActiveMainHostWindowAndRefresh() throws Exception {
        for (int kind = 0; kind < 3; kind++) {
            useGlassMode(true);
            InstallableActivity a = createInstallableActivity();
            scheduleAndIdle(a.activity);
            Object snapshotA = getInstallerField("sSnapshot");
            assertNotNull(snapshotA);
            View hostA = (View) getSnapField(snapshotA, "host");
            assertSame(a.root, hostA.getParent());
            View decorA = a.activity.getWindow().getDecorView();
            int activeFlagsA = decorA.getSystemUiVisibility();
            assertTrue((activeFlagsA & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
            Map<?, ?> activities = windowControllerMap("ACTIVITIES");
            Map<?, ?> states = windowControllerMap("STATES");
            assertTrue(activities.containsKey(a.activity));
            assertTrue(states.containsKey(a.activity));

            TestActivity b;
            if (kind == 0) {
                b = newActivity();
                b.finish();
                assertTrue(b.isFinishing());
                LiquidGlassInstaller.scheduleInstall(b);
            } else if (kind == 1) {
                ActivityController<TestActivity> bController =
                        Robolectric.buildActivity(TestActivity.class).setup();
                b = bController.get();
                bController.pause().stop().destroy();
                assertTrue(b.isDestroyed());
                LiquidGlassInstaller.scheduleInstall(b);
            } else {
                b = newActivity();
                LiquidGlassInstaller.scheduleInstall(b);
                shadowOf(Looper.getMainLooper()).idle();
                shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS);
            }

            assertSame("kind=" + kind, snapshotA, getInstallerField("sSnapshot"));
            assertSame(hostA, getSnapField(snapshotA, "host"));
            assertSame(a.root, hostA.getParent());
            assertChildOrder(a.root, hostA);
            assertEquals("kind=" + kind, activeFlagsA, decorA.getSystemUiVisibility());
            assertTrue(activities.containsKey(a.activity));
            assertTrue(states.containsKey(a.activity));
            Object mainRef = getInstallerField("sMainRef");
            assertNotNull(mainRef);
            assertSame(a.activity, ((WeakReference<?>) mainRef).get());
            if (kind == 2) {
                assertNull("重试缺根应清理候选主实例",
                        getInstallerField("sCandidateMainRef"));
                assertFalse(activities.containsKey(b));
                assertFalse(states.containsKey(b));
            }

            restoreOriginalLayout(snapshotA);
            WindowImmersiveController.restore(a.activity);
            if (!b.isDestroyed()) {
                WindowImmersiveController.restore(b);
            }
            setInstallerField("sMainRef", null);
            setInstallerField("sCandidateMainRef", null);
        }
    }

    @Test
    public void foreignTaggedRootKeepsActiveMainHostWindowAndRefresh() throws Exception {
        useGlassMode(true);
        InstallableActivity a = createInstallableActivity();
        scheduleAndIdle(a.activity);
        Object snapshotA = getInstallerField("sSnapshot");
        assertNotNull(snapshotA);
        View hostA = (View) getSnapField(snapshotA, "host");
        assertSame(a.root, hostA.getParent());
        View decorA = a.activity.getWindow().getDecorView();
        int activeFlagsA = decorA.getSystemUiVisibility();
        assertTrue((activeFlagsA & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        Map<?, ?> activities = windowControllerMap("ACTIVITIES");
        Map<?, ?> states = windowControllerMap("STATES");
        assertTrue(activities.containsKey(a.activity));
        assertTrue(states.containsKey(a.activity));

        TestActivity b = newActivity();
        FaultyGroup rootB = attachRoot(b);
        FrameLayout barB = new FrameLayout(b);
        barB.setId(FakeIdResourcesShadow.ID_BAR);
        rootB.addView(barB);
        View staleHost = new View(b);
        staleHost.setTag(glassTag());
        rootB.addView(staleHost);
        b.registerView(FakeIdResourcesShadow.ID_ROOT, rootB);
        b.registerView(FakeIdResourcesShadow.ID_BAR, barB);
        LiquidGlassInstaller.scheduleInstall(b);
        shadowOf(Looper.getMainLooper()).idle();

        assertSame(snapshotA, getInstallerField("sSnapshot"));
        assertSame(hostA, getSnapField(snapshotA, "host"));
        assertSame(a.root, hostA.getParent());
        assertChildOrder(a.root, hostA);
        assertEquals(activeFlagsA, decorA.getSystemUiVisibility());
        assertTrue(activities.containsKey(a.activity));
        assertTrue(states.containsKey(a.activity));
        assertFalse(activities.containsKey(b));
        assertChildOrder(rootB, barB, staleHost);
        Object mainRef = getInstallerField("sMainRef");
        assertNotNull(mainRef);
        assertSame(a.activity, ((WeakReference<?>) mainRef).get());
    }

    @Test
    public void failedHandoffRestoreKeepsOldMainWindowState() throws Exception {
        useGlassMode(true);
        InstallableActivity a = createInstallableActivity();
        scheduleAndIdle(a.activity);
        Object snapshotA = getInstallerField("sSnapshot");
        assertNotNull(snapshotA);
        View decorA = a.activity.getWindow().getDecorView();
        int activeFlagsA = decorA.getSystemUiVisibility();
        assertTrue((activeFlagsA & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        Map<?, ?> activities = windowControllerMap("ACTIVITIES");
        Map<?, ?> states = windowControllerMap("STATES");
        assertTrue(activities.containsKey(a.activity));
        assertTrue(states.containsKey(a.activity));

        InstallableActivity b = createInstallableActivity();
        View decorB = b.activity.getWindow().getDecorView();
        int beforeB = decorB.getSystemUiVisibility();
        a.root.failOnce(a.bar, true);
        LiquidGlassInstaller.scheduleInstall(b.activity);
        shadowOf(Looper.getMainLooper()).idle();

        assertSame(snapshotA, getInstallerField("sSnapshot"));
        assertTrue((Boolean) getSnapField(snapshotA, "restoreFailed"));
        assertEquals(activeFlagsA, decorA.getSystemUiVisibility());
        assertTrue(activities.containsKey(a.activity));
        assertTrue(states.containsKey(a.activity));
        assertFalse(activities.containsKey(b.activity));
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        Object mainRef = getInstallerField("sMainRef");
        assertNotNull(mainRef);
        assertSame(a.activity, ((WeakReference<?>) mainRef).get());
    }

    @Test
    public void crossRootTargetValidationKeepsActiveMainHostWindowAndRefresh()
            throws Exception {
        for (int kind = 0; kind < 3; kind++) {
            useGlassMode(true);
            HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
            GlassConfig.immersiveGestureNavigation = true;
            InstallableActivity a = createInstallableActivity();
            scheduleAndIdle(a.activity);
            Object snapshotA = getInstallerField("sSnapshot");
            assertNotNull(snapshotA);
            View hostA = (View) getSnapField(snapshotA, "host");
            assertSame(a.root, hostA.getParent());
            View decorA = a.activity.getWindow().getDecorView();
            int activeFlagsA = decorA.getSystemUiVisibility();
            assertTrue((activeFlagsA & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
            Map<?, ?> activities = windowControllerMap("ACTIVITIES");
            Map<?, ?> states = windowControllerMap("STATES");
            assertTrue(activities.containsKey(a.activity));
            assertTrue(states.containsKey(a.activity));

            TestActivity b = newActivity();
            FaultyGroup rootB = attachRoot(b);
            b.registerView(FakeIdResourcesShadow.ID_ROOT, rootB);
            if (kind == 1) {
                FrameLayout barB = new FrameLayout(b);
                barB.setId(FakeIdResourcesShadow.ID_BAR);
                FrameLayout wrongParent = new FrameLayout(b);
                wrongParent.addView(barB);
                b.registerView(FakeIdResourcesShadow.ID_BAR, barB);
            } else if (kind == 2) {
                FrameLayout barB = new FrameLayout(b);
                barB.setId(FakeIdResourcesShadow.ID_BAR);
                rootB.addView(barB, new RelativeLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 120));
                barB.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 120));
                b.registerView(FakeIdResourcesShadow.ID_BAR, barB);
            }
            LiquidGlassInstaller.scheduleInstall(b);
            shadowOf(Looper.getMainLooper()).idle();

            assertSame("kind=" + kind, snapshotA, getInstallerField("sSnapshot"));
            assertSame(hostA, getSnapField(snapshotA, "host"));
            assertSame(a.root, hostA.getParent());
            assertChildOrder(a.root, hostA);
            assertEquals(activeFlagsA, decorA.getSystemUiVisibility());
            assertTrue(activities.containsKey(a.activity));
            assertTrue(states.containsKey(a.activity));
            assertFalse(activities.containsKey(b));
            assertFalse(states.containsKey(b));
            assertNull((View) rootB.findViewWithTag(glassTag()));
            assertNull(getInstallerField("sCandidateMainRef"));
            Object mainRef = getInstallerField("sMainRef");
            assertNotNull(mainRef);
            assertSame(a.activity, ((WeakReference<?>) mainRef).get());

            restoreOriginalLayout(snapshotA);
            WindowImmersiveController.restore(a.activity);
            WindowImmersiveController.restore(b);
            setInstallerField("sMainRef", null);
            setInstallerField("sCandidateMainRef", null);
        }
    }

    @Test
    public void firstFrameAttachSurvivesMissingRootCandidateAndResumesOnReturn()
            throws Exception {
        useGlassMode(true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        InstallableActivity a = createInstallableActivity();
        scheduleAndIdle(a.activity);
        Object snapshotA = getInstallerField("sSnapshot");
        assertNotNull(snapshotA);
        View hostA = (View) getSnapField(snapshotA, "host");
        assertNotNull(hostA);
        Field preDrawField = field(hostA.getClass(), "mPreDrawListener");
        assertNull(preDrawField.get(hostA));

        TestActivity b = newActivity();
        LiquidGlassInstaller.scheduleInstall(b);
        ShadowLooper looper = shadowOf(Looper.getMainLooper());
        looper.idle();
        assertSame("有效主实例仍是 A", a.activity,
                ((WeakReference<?>) getInstallerField("sMainRef")).get());

        a.root.getViewTreeObserver().dispatchOnGlobalLayout();
        Object firstListener = preDrawField.get(hostA);
        assertNotNull("A 首帧回调应完成 attach", firstListener);
        assertSame(hostA, getSnapField(snapshotA, "host"));

        LiquidGlassInstaller.scheduleInstall(a.activity);
        looper.idle();
        assertSame("返回 A 不应重复 attach",
                firstListener, preDrawField.get(hostA));
        assertSame(a.activity,
                ((WeakReference<?>) getInstallerField("sMainRef")).get());
        assertNull(getInstallerField("sCandidateMainRef"));
        looper.idleFor(200, TimeUnit.MILLISECONDS);
        assertSame(firstListener, preDrawField.get(hostA));
    }

    @Test
    public void directYieldDuringScheduleCommitsMainAndReleasesOldWindow()
            throws Exception {
        useGlassMode(true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        InstallableActivity a = createInstallableActivity();
        View decorA = a.activity.getWindow().getDecorView();
        int beforeA = decorA.getSystemUiVisibility();
        scheduleAndIdle(a.activity);
        Object snapshotA = getInstallerField("sSnapshot");
        assertNotNull(snapshotA);
        View hostA = (View) getSnapField(snapshotA, "host");
        assertTrue((decorA.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);

        TestActivity b = newActivity();
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.scheduleInstall(b);
        shadowOf(Looper.getMainLooper()).idle();

        assertNull(getInstallerField("sSnapshot"));
        assertNull(hostA.getParent());
        assertEquals(beforeA, decorA.getSystemUiVisibility());
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(a.activity));
        assertFalse(windowControllerMap("STATES").containsKey(a.activity));
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(b));
        assertFalse(windowControllerMap("STATES").containsKey(b));
        assertNull(getInstallerField("sCandidateMainRef"));
        assertSame(b, ((WeakReference<?>) getInstallerField("sMainRef")).get());
    }

    @Test
    public void delayedClassicBarRetryCommitsPreviousMainAndReleasesOldWindow()
            throws Exception {
        useGlassMode(false);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        InstallableActivity a = createInstallableActivity();
        View decorA = a.activity.getWindow().getDecorView();
        int beforeA = decorA.getSystemUiVisibility();
        LiquidGlassInstaller.scheduleInstall(a.activity);
        ShadowLooper looper = shadowOf(Looper.getMainLooper());
        looper.idle();
        assertTrue((decorA.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        Object mainRefA = getInstallerField("sMainRef");
        assertNotNull(mainRefA);
        assertSame("A 应为有效主实例",
                a.activity, ((WeakReference<?>) mainRefA).get());
        assertNull(getInstallerField("sCandidateMainRef"));

        TestActivity b = newActivity();
        FrameLayout rootB = new FrameLayout(b);
        b.registerView(FakeIdResourcesShadow.ID_ROOT, rootB);
        View decorB = b.getWindow().getDecorView();
        LiquidGlassInstaller.scheduleInstall(b);
        looper.idle();
        assertTrue((decorB.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        Map<?, ?> activities = windowControllerMap("ACTIVITIES");
        Map<?, ?> states = windowControllerMap("STATES");
        assertSame("B 补栏前不得替换主实例",
                a.activity,
                ((WeakReference<?>) getInstallerField("sMainRef")).get());
        assertTrue("B 补栏前应保留 A 的窗口", activities.containsKey(a.activity));
        assertTrue("B 补栏前应保留 A 的状态", states.containsKey(a.activity));
        assertTrue(activities.containsKey(b));
        assertTrue(states.containsKey(b));

        FrameLayout barB = new FrameLayout(b);
        barB.setId(FakeIdResourcesShadow.ID_BAR);
        rootB.addView(barB);
        b.registerView(FakeIdResourcesShadow.ID_BAR, barB);
        looper.idleFor(200, TimeUnit.MILLISECONDS);

        assertNull(getInstallerField("sCandidateMainRef"));
        assertFalse(activities.containsKey(a.activity));
        assertFalse(states.containsKey(a.activity));
        assertTrue(activities.containsKey(b));
        assertTrue(states.containsKey(b));
        assertEquals(beforeA, decorA.getSystemUiVisibility());
        assertTrue((decorB.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        Object mainRefB = getInstallerField("sMainRef");
        assertNotNull(mainRefB);
        assertSame("B 补栏成功后应提交为主实例",
                b, ((WeakReference<?>) mainRefB).get());
    }

    @Test
    public void delayedGlassRootRetryCommitsMainAndReleasesOldWindow()
            throws Exception {
        useGlassMode(true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        InstallableActivity a = createInstallableActivity();
        View decorA = a.activity.getWindow().getDecorView();
        int beforeA = decorA.getSystemUiVisibility();
        scheduleAndIdle(a.activity);
        Object snapshotA = getInstallerField("sSnapshot");
        assertNotNull(snapshotA);
        View hostA = (View) getSnapField(snapshotA, "host");

        TestActivity b = newActivity();
        View decorB = b.getWindow().getDecorView();
        LiquidGlassInstaller.scheduleInstall(b);
        ShadowLooper looper = shadowOf(Looper.getMainLooper());
        looper.idle();
        assertTrue((decorB.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(a.activity));
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));

        FrameLayout barB = new FrameLayout(b);
        FaultyGroup rootB = attachRoot(b);
        rootB.addView(barB, new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 120));
        b.registerView(FakeIdResourcesShadow.ID_ROOT, rootB);
        b.registerView(FakeIdResourcesShadow.ID_BAR, barB);
        looper.idleFor(200, TimeUnit.MILLISECONDS);

        Object snapshotB = getInstallerField("sSnapshot");
        assertNotNull(snapshotB);
        assertSame(b, getSnapField(snapshotB, "activity"));
        View hostB = (View) getSnapField(snapshotB, "host");
        assertSame(rootB, hostB.getParent());
        assertNull(hostA.getParent());
        assertEquals(beforeA, decorA.getSystemUiVisibility());
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(a.activity));
        assertFalse(windowControllerMap("STATES").containsKey(a.activity));
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));
        assertTrue(windowControllerMap("STATES").containsKey(b));
        assertNull(getInstallerField("sCandidateMainRef"));
        assertSame(b, ((WeakReference<?>) getInstallerField("sMainRef")).get());
    }

    @Test
    public void repeatedScheduleSameActivityUsesLatestRetryRequest() throws Exception {
        useGlassMode(true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        TestActivity b = newActivity();
        View decorB = b.getWindow().getDecorView();
        ShadowLooper looper = shadowOf(Looper.getMainLooper());

        LiquidGlassInstaller.scheduleInstall(b);
        looper.idle();
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));

        looper.idleFor(100, TimeUnit.MILLISECONDS);
        LiquidGlassInstaller.scheduleInstall(b);
        looper.idle();
        Object currentCandidate = getInstallerField("sCandidateMainRef");
        assertNotNull(currentCandidate);
        assertSame(b, ((WeakReference<?>) currentCandidate).get());
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));

        looper.idleFor(100, TimeUnit.MILLISECONDS);
        assertSame("旧 200ms 重试不得取消或替换新候选",
                currentCandidate, getInstallerField("sCandidateMainRef"));
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));

        FaultyGroup rootB = attachRoot(b);
        FrameLayout barB = new FrameLayout(b);
        rootB.addView(barB, new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 120));
        b.registerView(FakeIdResourcesShadow.ID_ROOT, rootB);
        b.registerView(FakeIdResourcesShadow.ID_BAR, barB);
        looper.idleFor(50, TimeUnit.MILLISECONDS);
        looper.idleFor(50, TimeUnit.MILLISECONDS);

        Object snapshotB = getInstallerField("sSnapshot");
        assertNotNull(snapshotB);
        assertSame(b, getSnapField(snapshotB, "activity"));
        View hostB = (View) getSnapField(snapshotB, "host");
        assertSame(rootB, hostB.getParent());
        assertNull(getInstallerField("sCandidateMainRef"));
        assertSame(b, ((WeakReference<?>) getInstallerField("sMainRef")).get());
        assertTrue((decorB.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));
        assertTrue(windowControllerMap("STATES").containsKey(b));
    }

    @Test
    public void replacedMissingRootCandidatesCleanWindowsAfterBothTimeouts()
            throws Exception {
        useGlassMode(true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        TestActivity a = newActivity();
        TestActivity b = newActivity();
        View decorA = a.getWindow().getDecorView();
        View decorB = b.getWindow().getDecorView();
        int beforeA = decorA.getSystemUiVisibility();
        int beforeB = decorB.getSystemUiVisibility();
        ShadowLooper looper = shadowOf(Looper.getMainLooper());

        LiquidGlassInstaller.scheduleInstall(a);
        looper.idle();
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(a));
        assertTrue(windowControllerMap("STATES").containsKey(a));

        looper.idleFor(100, TimeUnit.MILLISECONDS);
        LiquidGlassInstaller.scheduleInstall(b);
        looper.idle();
        assertEquals("被替代候选 A 的窗口应恢复",
                beforeA, decorA.getSystemUiVisibility());
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(a));
        assertFalse(windowControllerMap("STATES").containsKey(a));
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));
        assertTrue(windowControllerMap("STATES").containsKey(b));

        looper.idleFor(100, TimeUnit.MILLISECONDS);
        Object candidate = getInstallerField("sCandidateMainRef");
        assertNotNull("旧 A 重试不得取消 B 候选", candidate);
        assertSame(b, ((WeakReference<?>) candidate).get());
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));

        looper.idleFor(100, TimeUnit.MILLISECONDS);
        assertNull(getInstallerField("sCandidateMainRef"));
        assertNull(getInstallerField("sMainRef"));
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(b));
        assertFalse(windowControllerMap("STATES").containsKey(b));
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(a));
        assertFalse(windowControllerMap("STATES").containsKey(a));
    }

    @Test
    public void chainedMissingRootCandidatesCleanEachReplacedWindow()
            throws Exception {
        useGlassMode(true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        TestActivity a = newActivity();
        TestActivity b = newActivity();
        TestActivity c = newActivity();
        View decorA = a.getWindow().getDecorView();
        View decorB = b.getWindow().getDecorView();
        View decorC = c.getWindow().getDecorView();
        int beforeA = decorA.getSystemUiVisibility();
        int beforeB = decorB.getSystemUiVisibility();
        int beforeC = decorC.getSystemUiVisibility();
        ShadowLooper looper = shadowOf(Looper.getMainLooper());

        LiquidGlassInstaller.scheduleInstall(a);
        looper.idle();
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(a));

        looper.idleFor(100, TimeUnit.MILLISECONDS);
        LiquidGlassInstaller.scheduleInstall(b);
        looper.idle();
        assertEquals(beforeA, decorA.getSystemUiVisibility());
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(a));
        assertFalse(windowControllerMap("STATES").containsKey(a));
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));

        looper.idleFor(100, TimeUnit.MILLISECONDS);
        LiquidGlassInstaller.scheduleInstall(c);
        looper.idle();
        assertEquals("被替代候选 B 的窗口应恢复",
                beforeB, decorB.getSystemUiVisibility());
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(b));
        assertFalse(windowControllerMap("STATES").containsKey(b));
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(c));
        assertTrue(windowControllerMap("STATES").containsKey(c));
        Object candidate = getInstallerField("sCandidateMainRef");
        assertNotNull(candidate);
        assertSame(c, ((WeakReference<?>) candidate).get());

        looper.idleFor(100, TimeUnit.MILLISECONDS);
        assertSame("旧 B 重试不得取消 C 候选",
                candidate, getInstallerField("sCandidateMainRef"));
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(c));

        looper.idleFor(100, TimeUnit.MILLISECONDS);
        assertNull(getInstallerField("sCandidateMainRef"));
        assertNull(getInstallerField("sMainRef"));
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(a));
        assertFalse(windowControllerMap("STATES").containsKey(a));
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(b));
        assertFalse(windowControllerMap("STATES").containsKey(b));
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(c));
        assertFalse(windowControllerMap("STATES").containsKey(c));
        assertEquals(beforeA, decorA.getSystemUiVisibility());
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        assertEquals(beforeC, decorC.getSystemUiVisibility());
    }

    @Test
    public void classicRetryRejectsForeignGlassRoot() throws Exception {
        useGlassMode(false);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        TestActivity b = newActivity();
        FaultyGroup rootB = attachRoot(b);
        FrameLayout barB = new FrameLayout(b);
        barB.setId(FakeIdResourcesShadow.ID_BAR);
        b.registerView(FakeIdResourcesShadow.ID_ROOT, rootB);
        View decorB = b.getWindow().getDecorView();
        int beforeB = decorB.getSystemUiVisibility();
        ShadowLooper looper = shadowOf(Looper.getMainLooper());

        LiquidGlassInstaller.scheduleInstall(b);
        looper.idle();
        assertNotNull(getInstallerField("sCandidateMainRef"));
        assertTrue(windowControllerMap("ACTIVITIES").containsKey(b));

        View staleHost = new View(b);
        staleHost.setTag(glassTag());
        rootB.addView(staleHost);
        rootB.addView(barB, new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 100));
        barB.setPadding(0, 0, 0, 20);
        b.registerView(FakeIdResourcesShadow.ID_BAR, barB);
        looper.idleFor(200, TimeUnit.MILLISECONDS);

        assertNull(getInstallerField("sCandidateMainRef"));
        assertNull(getInstallerField("sMainRef"));
        assertFalse((Boolean) getInstallerField("sClassicImmersive"));
        assertEquals(100, barB.getLayoutParams().height);
        assertEquals(20, barB.getPaddingBottom());
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        assertFalse(windowControllerMap("ACTIVITIES").containsKey(b));
        assertFalse(windowControllerMap("STATES").containsKey(b));
    }

    @Test
    public void hbmodYieldFailureDoesNotCommitCandidateMain() throws Exception {
        useGlassMode(true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        InstallableActivity a = createInstallableActivity();
        scheduleAndIdle(a.activity);
        Object snapshotA = getInstallerField("sSnapshot");
        assertNotNull(snapshotA);
        View decorA = a.activity.getWindow().getDecorView();
        int activeA = decorA.getSystemUiVisibility();
        assertTrue((activeA & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        Map<?, ?> activities = windowControllerMap("ACTIVITIES");
        Map<?, ?> states = windowControllerMap("STATES");
        assertTrue(activities.containsKey(a.activity));
        assertTrue(states.containsKey(a.activity));

        TestActivity b = newActivity();
        View decorB = b.getWindow().getDecorView();
        int beforeB = decorB.getSystemUiVisibility();
        a.root.failOnce(a.bar, true);
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.scheduleInstall(b);
        shadowOf(Looper.getMainLooper()).idle();

        assertSame(snapshotA, getInstallerField("sSnapshot"));
        assertTrue((Boolean) getSnapField(snapshotA, "restoreFailed"));
        Object mainRef = getInstallerField("sMainRef");
        assertNotNull(mainRef);
        assertSame("Hbmod 让出失败不得提交 B",
                a.activity, ((WeakReference<?>) mainRef).get());
        assertNull(getInstallerField("sCandidateMainRef"));
        assertEquals(activeA, decorA.getSystemUiVisibility());
        assertTrue(activities.containsKey(a.activity));
        assertTrue(states.containsKey(a.activity));
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        assertFalse(activities.containsKey(b));
        assertFalse(states.containsKey(b));
    }

    // ==================== Hbmod 让出控制 ====================

    @Test
    public void hbmodPreferenceRestoresOwnLayoutBeforeYielding() {
        for (int action = 0; action < 3; action++) {
            useGlassMode(true);
            TestActivity activity = newActivity();
            InstalledFixture fixture = createInstalledFixture(activity);
            activity.registerView(FakeIdResourcesShadow.ID_ROOT, fixture.root);
            activity.registerView(FakeIdResourcesShadow.ID_BAR, fixture.bar);
            setInstallerField("sSnapshot", fixture.snapshot);
            setInstallerField("sMainRef", new WeakReference<>(activity));
            HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                    GlassProvider.PROVIDER_HBMOD);
            if (action == 0) {
                LiquidGlassInstaller.applyGlassEnabled(activity);
            } else if (action == 1) {
                LiquidGlassInstaller.applyGlassStyle(activity);
            } else {
                LiquidGlassInstaller.scheduleInstall(activity);
            }

            assertNull("action=" + action + " 应清理快照",
                    getInstallerField("sSnapshot"));
            assertNull("action=" + action + " 应移除自有宿主",
                    fixture.host.getParent());
            assertChildOrder(fixture.root, fixture.bar, fixture.tips, fixture.other);
            assertEquals(View.VISIBLE, fixture.bar.getVisibility());
        }
    }

    @Test
    public void inAppHbmodAndOriginalSwitchRestoresOwnLayout() {
        useGlassMode(true);
        TestActivity hbmodActivity = newActivity();
        InstalledFixture hbmodFixture = createInstalledFixture(hbmodActivity);
        hbmodActivity.registerView(FakeIdResourcesShadow.ID_ROOT, hbmodFixture.root);
        hbmodActivity.registerView(FakeIdResourcesShadow.ID_BAR, hbmodFixture.bar);
        setInstallerField("sSnapshot", hbmodFixture.snapshot);
        setInstallerField("sMainRef", new WeakReference<>(hbmodActivity));
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.applyGlassStyle(hbmodActivity);
        assertRestored(hbmodFixture);

        TestActivity classicActivity = newActivity();
        InstalledFixture classicFixture = createInstalledFixture(classicActivity);
        classicActivity.registerView(FakeIdResourcesShadow.ID_ROOT, classicFixture.root);
        classicActivity.registerView(FakeIdResourcesShadow.ID_BAR, classicFixture.bar);
        setInstallerField("sSnapshot", classicFixture.snapshot);
        setInstallerField("sMainRef", new WeakReference<>(classicActivity));
        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.applyGlassEnabled(classicActivity);
        assertRestored(classicFixture);
    }

    @Test
    public void delayedPostYieldsWhenProviderSwitchesToHbmod() {
        useGlassMode(true);
        TestActivity activity = newActivity();
        InstalledFixture fixture = createInstalledFixture(activity);
        activity.registerView(FakeIdResourcesShadow.ID_ROOT, fixture.root);
        activity.registerView(FakeIdResourcesShadow.ID_BAR, fixture.bar);
        setInstallerField("sSnapshot", fixture.snapshot);
        LiquidGlassInstaller.scheduleInstall(activity);
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        shadowOf(Looper.getMainLooper()).idle();
        assertRestored(fixture);
    }

    @Test
    public void delayedRetryYieldsWhenProviderSwitchesToHbmod() {
        useGlassMode(true);
        TestActivity activity = newActivity();
        InstalledFixture fixture = createInstalledFixture(activity);
        setInstallerField("sSnapshot", fixture.snapshot);
        LiquidGlassInstaller.scheduleInstall(activity);
        ShadowLooper looper = shadowOf(Looper.getMainLooper());
        looper.idle();
        assertSame(fixture.snapshot, getInstallerField("sSnapshot"));

        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        looper.idleFor(200, TimeUnit.MILLISECONDS);
        assertRestored(fixture);
    }

    @Test
    public void classicImmersiveRetryYieldsWhenProviderSwitchesToHbmod() throws Exception {
        useGlassMode(false);
        TestActivity activity = newActivity();
        InstalledFixture fixture = createInstalledFixture(activity);
        setInstallerField("sSnapshot", fixture.snapshot);
        setInstallerField("sMainRef", new WeakReference<>(activity));
        invokePrivate("applyClassicImmersive",
                new Class<?>[]{Activity.class}, activity);
        assertSame(fixture.snapshot, getInstallerField("sSnapshot"));

        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS);
        assertRestored(fixture);
    }

    @Test
    public void hbmodYieldRestoreFailureRetriesOnNextEntry() {
        useGlassMode(true);
        TestActivity activity = newActivity();
        InstalledFixture fixture = createInstalledFixture(activity);
        activity.registerView(FakeIdResourcesShadow.ID_ROOT, fixture.root);
        activity.registerView(FakeIdResourcesShadow.ID_BAR, fixture.bar);
        fixture.root.failOnce(fixture.bar, true);
        setInstallerField("sSnapshot", fixture.snapshot);
        setInstallerField("sMainRef", new WeakReference<>(activity));
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);

        LiquidGlassInstaller.applyGlassStyle(activity);
        assertSame(fixture.snapshot, getInstallerField("sSnapshot"));
        assertTrue((Boolean) getSnapField(fixture.snapshot, "restoreFailed"));
        assertNull(fixture.host.getParent());
        assertChildOrder(fixture.root, fixture.tips, fixture.other);

        LiquidGlassInstaller.applyGlassStyle(activity);
        assertRestored(fixture);
    }

    @Test
    public void uninstallOnNewRootWithoutTagRestoresSnapshotRoot() {
        useGlassMode(true);
        InstallableActivity a = createInstallableActivity();
        scheduleAndIdle(a.activity);
        Object snapshotA = getInstallerField("sSnapshot");
        assertNotNull(snapshotA);
        View hostA = (View) getSnapField(snapshotA, "host");
        assertSame(a.root, hostA.getParent());

        InstallableActivity b = createInstallableActivity();
        setInstallerField("sMainRef", new WeakReference<>(b.activity));
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.applyGlassStyle(b.activity);

        assertNull(getInstallerField("sSnapshot"));
        assertNull(hostA.getParent());
        assertChildOrder(a.root, a.bar);
        assertChildOrder(b.root, b.bar);
    }

    @Test
    public void normalUninstallKeepsOtherRootSnapshotWhenActivityHasNoRoot() {
        useGlassMode(true);
        InstallableActivity b = createInstallableActivity();
        scheduleAndIdle(b.activity);
        Object snapshotB = getInstallerField("sSnapshot");
        assertNotNull(snapshotB);
        View hostB = (View) getSnapField(snapshotB, "host");
        assertSame(b.root, hostB.getParent());

        TestActivity a = newActivity();
        setInstallerField("sMainRef", new WeakReference<>(a));
        LiquidGlassInstaller.applyGlassStyle(a);

        assertSame(snapshotB, getInstallerField("sSnapshot"));
        assertSame(hostB, getSnapField(snapshotB, "host"));
        assertSame(b.root, hostB.getParent());
        assertChildOrder(b.root, hostB);
    }

    @Test
    public void normalUninstallKeepsOtherRootSnapshotWhenActivityRootHasNoTag() {
        useGlassMode(true);
        InstallableActivity b = createInstallableActivity();
        scheduleAndIdle(b.activity);
        Object snapshotB = getInstallerField("sSnapshot");
        assertNotNull(snapshotB);
        View hostB = (View) getSnapField(snapshotB, "host");
        assertSame(b.root, hostB.getParent());

        InstallableActivity a = createInstallableActivity();
        setInstallerField("sMainRef", new WeakReference<>(a.activity));
        LiquidGlassInstaller.applyGlassStyle(a.activity);

        assertSame(snapshotB, getInstallerField("sSnapshot"));
        assertSame(hostB, getSnapField(snapshotB, "host"));
        assertSame(b.root, hostB.getParent());
        assertChildOrder(b.root, hostB);
        assertChildOrder(a.root, a.bar);
    }

    @Test
    public void hbmodYieldDoesNotRestoreForeignSnapshotBehindTaggedRoot() {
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
        setInstallerField("sMainRef", new WeakReference<>(a.activity));
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.applyGlassStyle(a.activity);

        assertSame(snapshotB, getInstallerField("sSnapshot"));
        assertSame(hostB, getSnapField(snapshotB, "host"));
        assertSame(b.root, hostB.getParent());
        assertChildOrder(b.root, hostB);
        assertChildOrder(a.root, staleHost);
        assertNull(a.bar.getParent());
    }

    @Test
    public void staleClassicImmersiveRetryDoesNotYieldNewMainActivity() throws Exception {
        useGlassMode(false);
        TestActivity activityA = newActivity();
        setInstallerField("sMainRef", new WeakReference<>(activityA));
        invokePrivate("applyClassicImmersive",
                new Class<?>[]{Activity.class}, activityA);

        useGlassMode(true);
        InstallableActivity b = createInstallableActivity();
        scheduleAndIdle(b.activity);
        Object snapshotB = getInstallerField("sSnapshot");
        assertNotNull(snapshotB);
        View hostB = (View) getSnapField(snapshotB, "host");
        assertSame(b.root, hostB.getParent());

        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS);

        assertSame(snapshotB, getInstallerField("sSnapshot"));
        assertSame(hostB, getSnapField(snapshotB, "host"));
        assertSame(b.root, hostB.getParent());
        assertChildOrder(b.root, hostB);
    }

    @Test
    public void hbmodYieldRestoresWindowAndPaddingState() throws Exception {
        useGlassMode(true);
        TestActivity activity = newActivity();
        InstalledFixture fixture = createInstalledFixture(activity);
        activity.registerView(FakeIdResourcesShadow.ID_ROOT, fixture.root);
        activity.registerView(FakeIdResourcesShadow.ID_BAR, fixture.bar);
        setSnapField(fixture.snapshot, "barPadLeft", 1);
        setSnapField(fixture.snapshot, "barPadTop", 2);
        setSnapField(fixture.snapshot, "barPadRight", 3);
        setSnapField(fixture.snapshot, "barPadBottom", 4);
        fixture.bar.setPadding(9, 9, 9, 9);
        setInstallerField("sSnapshot", fixture.snapshot);
        setInstallerField("sMainRef", new WeakReference<>(activity));
        invokePrivate("installOs3InsetsSync",
                new Class<?>[]{ViewGroup.class}, fixture.host);
        assertNotNull(getInstallerField("sOs3InsetRoot"));
        assertNotNull(getInstallerField("sOs3InsetListener"));

        View decor = activity.getWindow().getDecorView();
        int visibilityBefore = decor.getSystemUiVisibility();
        GlassConfig.immersiveGestureNavigation = true;
        LiquidGlassInstaller.applyImmersive(activity);
        assertTrue((decor.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);

        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.applyGlassStyle(activity);

        assertRestored(fixture);
        assertEquals(1, fixture.bar.getPaddingLeft());
        assertEquals(2, fixture.bar.getPaddingTop());
        assertEquals(3, fixture.bar.getPaddingRight());
        assertEquals(4, fixture.bar.getPaddingBottom());
        assertNull(getInstallerField("sOs3InsetRoot"));
        assertNull(getInstallerField("sOs3InsetListener"));
        assertEquals(visibilityBefore, decor.getSystemUiVisibility());
        LiquidGlassInstaller.refreshGlass();
        assertEquals(visibilityBefore, decor.getSystemUiVisibility());
    }

    @Test
    public void windowRefreshSeparatesActiveAndReleasedActivities() {
        GlassConfig.immersiveGestureNavigation = true;
        TestActivity a = newActivity();
        TestActivity b = newActivity();
        View decorA = a.getWindow().getDecorView();
        View decorB = b.getWindow().getDecorView();
        int beforeA = decorA.getSystemUiVisibility();
        int beforeB = decorB.getSystemUiVisibility();

        WindowImmersiveController.apply(a);
        int activeA = decorA.getSystemUiVisibility();
        assertTrue((activeA & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        WindowImmersiveController.apply(b);
        assertTrue((decorB.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);

        WindowImmersiveController.restore(b);
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        assertEquals(activeA, decorA.getSystemUiVisibility());
        WindowImmersiveController.refresh();
        assertEquals(activeA, decorA.getSystemUiVisibility());
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        WindowImmersiveController.restore(a);
        assertEquals(beforeA, decorA.getSystemUiVisibility());
    }

    @Test
    public void activityHandoffReleasesOldWindowOwnerBeforeYield() {
        useGlassMode(true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, true);
        GlassConfig.immersiveGestureNavigation = true;
        InstallableActivity a = createInstallableActivity();
        View decorA = a.activity.getWindow().getDecorView();
        int beforeA = decorA.getSystemUiVisibility();
        scheduleAndIdle(a.activity);
        assertTrue((decorA.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);

        InstallableActivity b = createInstallableActivity();
        View decorB = b.activity.getWindow().getDecorView();
        int beforeB = decorB.getSystemUiVisibility();
        scheduleAndIdle(b.activity);
        assertTrue((decorB.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);
        assertEquals("A→B 后应释放旧 A 的窗口状态",
                beforeA, decorA.getSystemUiVisibility());

        setInstallerField("sMainRef", new WeakReference<>(b.activity));
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.applyGlassStyle(b.activity);
        assertEquals(beforeB, decorB.getSystemUiVisibility());
        LiquidGlassInstaller.refreshGlass();
        assertEquals(beforeA, decorA.getSystemUiVisibility());
        assertEquals(beforeB, decorB.getSystemUiVisibility());
    }

    @Test
    public void windowInsetsListenerOwnershipSurvivesApplyTakeoverRefreshRestore() {
        GlassConfig.immersiveGestureNavigation = true;
        TestActivity activity = newActivity();
        activity.setContentView(new FrameLayout(activity));
        View content = activity.getWindow().getDecorView()
                .findViewById(android.R.id.content);
        assertNotNull(content);
        WindowInsets insets = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 48))
                .setInsets(WindowInsets.Type.systemBars(), Insets.of(0, 0, 0, 48))
                .build();
        AtomicInteger originalCalls = new AtomicInteger();
        View.OnApplyWindowInsetsListener original = (v, in) -> {
            originalCalls.incrementAndGet();
            return in;
        };
        content.setOnApplyWindowInsetsListener(original);

        WindowImmersiveController.apply(activity);
        WindowImmersiveController.refresh();
        assertEquals(0, originalCalls.get());
        assertEquals(48, content.dispatchApplyWindowInsets(insets)
                .getInsets(WindowInsets.Type.navigationBars()).bottom);
        assertEquals(1, originalCalls.get());

        AtomicInteger takeoverCalls = new AtomicInteger();
        View.OnApplyWindowInsetsListener takeover = (v, in) -> {
            takeoverCalls.incrementAndGet();
            return in;
        };
        content.setOnApplyWindowInsetsListener(takeover);
        WindowImmersiveController.refresh();
        WindowImmersiveController.restore(activity);
        assertEquals("refresh/restore 不应覆盖接管监听", 0, takeoverCalls.get());
        assertEquals(48, content.dispatchApplyWindowInsets(insets)
                .getInsets(WindowInsets.Type.navigationBars()).bottom);
        assertEquals(1, takeoverCalls.get());
        assertEquals(1, originalCalls.get());
    }

    @Test
    public void classicCompensationRestoredOnUninstallAndYieldWithoutSnapshot() {
        for (int action = 0; action < 2; action++) {
            useGlassMode(action == 1);
            TestActivity activity = newActivity();
            FrameLayout root = new FrameLayout(activity);
            FrameLayout bar = new FrameLayout(activity);
            root.addView(bar, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 180));
            activity.setContentView(root);
            activity.registerView(FakeIdResourcesShadow.ID_ROOT, root);
            activity.registerView(FakeIdResourcesShadow.ID_BAR, bar);
            bar.setPadding(0, 0, 0, 40);
            setInstallerField("sClassicImmersive", true);
            setInstallerField("sClassicBarHeight", 100);
            setInstallerField("sClassicBarPadBottom", 10);
            setInstallerField("sClassicMidMargin", -1);
            setInstallerField("sClassicBarRef", new WeakReference<ViewGroup>(bar));
            setInstallerField("sClassicMidRef", new WeakReference<View>(null));
            setInstallerField("sClassicOwnerRef", new WeakReference<>(activity));
            setInstallerField("sMainRef", new WeakReference<>(activity));
            if (action == 0) {
                HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, false);
                GlassConfig.immersiveGestureNavigation = false;
                LiquidGlassInstaller.applyGlassEnabled(activity);
            } else {
                HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                        GlassProvider.PROVIDER_HBMOD);
                LiquidGlassInstaller.applyGlassStyle(activity);
            }
            assertEquals("action=" + action, 100,
                    bar.getLayoutParams().height);
            assertEquals("action=" + action, 10, bar.getPaddingBottom());
            assertFalse((Boolean) getInstallerField("sClassicImmersive"));
        }
    }

    @Test
    public void discardDestroyedSnapshotCleansWindowStateWithoutSnapshot() throws Exception {
        assertNull(getInstallerField("sSnapshot"));
        GlassConfig.immersiveGestureNavigation = true;
        ActivityController<TestActivity> controller =
                Robolectric.buildActivity(TestActivity.class).setup();
        TestActivity activity = controller.get();
        WindowImmersiveController.apply(activity);
        FrameLayout bar = new FrameLayout(activity);
        setInstallerField("sMainRef", new WeakReference<>(activity));
        setInstallerField("sClassicImmersive", true);
        setInstallerField("sClassicBarRef", new WeakReference<ViewGroup>(bar));
        setInstallerField("sClassicMidRef", new WeakReference<View>(null));
        setInstallerField("sClassicOwnerRef", new WeakReference<>(activity));
        Map<?, ?> states = windowControllerMap("STATES");
        Map<?, ?> activities = windowControllerMap("ACTIVITIES");
        assertTrue(states.containsKey(activity));
        assertTrue(activities.containsKey(activity));

        controller.pause().stop().destroy();
        invokePrivate("discardDestroyedSnapshot", new Class<?>[]{});

        assertNull(getInstallerField("sSnapshot"));
        assertNull(getInstallerField("sMainRef"));
        assertFalse(states.containsKey(activity));
        assertFalse(activities.containsKey(activity));
        assertFalse((Boolean) getInstallerField("sClassicImmersive"));
        assertNull(getInstallerField("sClassicBarRef"));
        assertNull(getInstallerField("sClassicMidRef"));
        assertNull(getInstallerField("sClassicOwnerRef"));
    }

    @Test
    public void classicCompensationOfOtherInstanceIsNotRetractedByNormalUninstall() {
        for (int otherRoot = 0; otherRoot < 2; otherRoot++) {
            useGlassMode(true);
            TestActivity owner = newActivity();
            FrameLayout ownerRoot = new FrameLayout(owner);
            FrameLayout ownerBar = new FrameLayout(owner);
            ownerRoot.addView(ownerBar, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 180));
            owner.setContentView(ownerRoot);
            ownerBar.setPadding(0, 0, 0, 40);
            setInstallerField("sClassicImmersive", true);
            setInstallerField("sClassicBarHeight", 100);
            setInstallerField("sClassicBarPadBottom", 10);
            setInstallerField("sClassicMidMargin", -1);
            setInstallerField("sClassicBarRef", new WeakReference<ViewGroup>(ownerBar));
            setInstallerField("sClassicMidRef", new WeakReference<View>(null));
            setInstallerField("sClassicOwnerRef", new WeakReference<>(owner));
            TestActivity other = newActivity();
            if (otherRoot == 1) {
                FrameLayout otherRootView = new FrameLayout(other);
                FrameLayout otherBar = new FrameLayout(other);
                otherRootView.addView(otherBar, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 130));
                other.setContentView(otherRootView);
                other.registerView(FakeIdResourcesShadow.ID_ROOT, otherRootView);
                other.registerView(FakeIdResourcesShadow.ID_BAR, otherBar);
            }
            setInstallerField("sMainRef", new WeakReference<>(other));
            LiquidGlassInstaller.applyGlassStyle(other);

            assertTrue("otherRoot=" + otherRoot + " 不应撤掉其它实例经典补偿",
                    (Boolean) getInstallerField("sClassicImmersive"));
            assertEquals(180, ownerBar.getLayoutParams().height);
            assertEquals(40, ownerBar.getPaddingBottom());
            setInstallerField("sClassicImmersive", false);
            setInstallerField("sClassicBarRef", null);
            setInstallerField("sClassicMidRef", null);
            setInstallerField("sClassicOwnerRef", null);
        }
    }

    @Test
    public void hbmodYieldRestoresClassicCompensationOwnerAndWindow() {
        useGlassMode(true);
        TestActivity owner = newActivity();
        FrameLayout ownerRoot = new FrameLayout(owner);
        FrameLayout ownerBar = new FrameLayout(owner);
        ownerRoot.addView(ownerBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 180));
        owner.setContentView(ownerRoot);
        ownerBar.setPadding(0, 0, 0, 40);
        setInstallerField("sClassicImmersive", true);
        setInstallerField("sClassicBarHeight", 100);
        setInstallerField("sClassicBarPadBottom", 10);
        setInstallerField("sClassicMidMargin", -1);
        setInstallerField("sClassicBarRef", new WeakReference<ViewGroup>(ownerBar));
        setInstallerField("sClassicMidRef", new WeakReference<View>(null));
        setInstallerField("sClassicOwnerRef", new WeakReference<>(owner));
        View ownerDecor = owner.getWindow().getDecorView();
        int ownerBefore = ownerDecor.getSystemUiVisibility();
        WindowImmersiveController.apply(owner);
        assertTrue((ownerDecor.getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0);

        TestActivity caller = newActivity();
        setInstallerField("sMainRef", new WeakReference<>(caller));
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER,
                GlassProvider.PROVIDER_HBMOD);
        LiquidGlassInstaller.applyGlassStyle(caller);

        assertFalse((Boolean) getInstallerField("sClassicImmersive"));
        assertEquals(100, ownerBar.getLayoutParams().height);
        assertEquals(10, ownerBar.getPaddingBottom());
        assertEquals("显式让出应恢复经典补偿所属窗口",
                ownerBefore, ownerDecor.getSystemUiVisibility());
    }

    @Test
    public void sameOwnerDifferentBarClassicCompensationRestoresOldWithoutOverwrite()
            throws Exception {
        useGlassMode(false);
        TestActivity activity = newActivity();
        FrameLayout root = new FrameLayout(activity);
        FrameLayout oldBar = new FrameLayout(activity);
        oldBar.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 180));
        oldBar.setPadding(0, 0, 0, 40);
        FrameLayout newBar = new FrameLayout(activity);
        newBar.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 120));
        newBar.setPadding(0, 0, 0, 20);
        root.addView(oldBar);
        root.addView(newBar);
        activity.setContentView(root);
        activity.registerView(FakeIdResourcesShadow.ID_ROOT, root);
        activity.registerView(FakeIdResourcesShadow.ID_BAR, newBar);
        setInstallerField("sClassicImmersive", true);
        setInstallerField("sClassicBarHeight", 100);
        setInstallerField("sClassicBarPadBottom", 10);
        setInstallerField("sClassicMidMargin", -1);
        setInstallerField("sClassicBarRef", new WeakReference<ViewGroup>(oldBar));
        setInstallerField("sClassicMidRef", new WeakReference<View>(null));
        setInstallerField("sClassicOwnerRef", new WeakReference<>(activity));
        GlassConfig.immersiveGestureNavigation = false;

        invokePrivate("applyClassicImmersive",
                new Class<?>[]{Activity.class}, activity);
        assertFalse((Boolean) getInstallerField("sClassicImmersive"));
        assertEquals(100, oldBar.getLayoutParams().height);
        assertEquals(10, oldBar.getPaddingBottom());
        assertEquals(120, newBar.getLayoutParams().height);
        assertEquals(20, newBar.getPaddingBottom());

        oldBar.getLayoutParams().height = 180;
        oldBar.setPadding(0, 0, 0, 40);
        setInstallerField("sClassicImmersive", true);
        setInstallerField("sClassicBarHeight", 100);
        setInstallerField("sClassicBarPadBottom", 10);
        setInstallerField("sClassicBarRef", new WeakReference<ViewGroup>(oldBar));
        setInstallerField("sClassicMidRef", new WeakReference<View>(null));
        setInstallerField("sClassicOwnerRef", new WeakReference<>(activity));
        invokePrivate("restoreClassicImmersiveForInstall",
                new Class<?>[]{Activity.class, ViewGroup.class, View.class},
                activity, newBar, null);
        assertFalse((Boolean) getInstallerField("sClassicImmersive"));
        assertEquals(100, oldBar.getLayoutParams().height);
        assertEquals(10, oldBar.getPaddingBottom());
        assertEquals(120, newBar.getLayoutParams().height);
        assertEquals(20, newBar.getPaddingBottom());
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
        setInstallerField("sCandidateMainRef", null);
        setInstallerField("sCandidateRequestId", 0L);
        setInstallerField("sRequestSeq", 0L);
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
        setInstallerField("sClassicBarRef", null);
        setInstallerField("sClassicMidRef", null);
        setInstallerField("sClassicOwnerRef", null);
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

    private static void assertRestored(InstalledFixture fixture) {
        assertNull(getInstallerField("sSnapshot"));
        assertNull(fixture.host.getParent());
        assertChildOrder(fixture.root, fixture.bar, fixture.tips, fixture.other);
        assertEquals(View.VISIBLE, fixture.bar.getVisibility());
    }

    private static Map<?, ?> windowControllerMap(String fieldName) throws Exception {
        Class<?> cls = Class.forName(
                "com.better.heybox.liquidglass.WindowImmersiveController");
        Field instanceField = cls.getDeclaredField("INSTANCE");
        instanceField.setAccessible(true);
        Object instance = instanceField.get(null);
        Field field = cls.getDeclaredField(fieldName);
        field.setAccessible(true);
        return (Map<?, ?>) field.get(instance);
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
