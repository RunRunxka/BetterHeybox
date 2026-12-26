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
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposeShader;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.RelativeLayout;
import android.widget.ScrollView;

import com.better.heybox.App;
import com.better.heybox.HeyboxPrefs;
import com.better.heybox.liquidglass.os3.Os3BackdropGeometry;
import com.better.heybox.liquidglass.os3.Os3FloatingBar;
import com.better.heybox.liquidglass.os3.Os3FloatingColors;
import com.better.heybox.liquidglass.os3.Os3FloatingMetrics;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class,
        shadows = {FakeIdResourcesShadow.class})
public class Os3ContentLayoutTest {

    private static final Class<?> INSTALLER_CLASS = LiquidGlassInstaller.class;
    private static final Object INSTALLER = singleton(INSTALLER_CLASS);
    private static final int ID_FIRST = 0x1001;
    private static final int ID_SECOND = 0x1002;

    private final List<ActivityController<Activity>> controllers = new ArrayList<>();

    @Before
    public void setUp() {
        resetPrefs();
        resetInstallerState();
    }

    @After
    public void tearDown() {
        for (ActivityController<Activity> controller : controllers) {
            try {
                controller.pause().stop().destroy();
            } catch (Throwable ignored) {
            }
        }
        controllers.clear();
        resetInstallerState();
    }

    @Test
    public void os3ContentExtendsBehindCapsuleWithBottomInsetAndRestores() throws Exception {
        Fixture fixture = createFixture(false);
        installAndLayout(fixture);

        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        TrackingScrollView scroll = fixture.scroll;
        ViewGroup host = fixture.host;
        Os3FloatingBar bar = fixture.os3Bar;
        float density = root.getResources().getDisplayMetrics().density;
        int side = (int) Math.ceil(Os3FloatingMetrics.SIDE_MARGIN_DP * density);
        int gap = Math.round(Os3FloatingMetrics.NAV_GAP_DP * density);

        assertNotNull(host);
        assertNull("OS3 宿主不得铺背景", host.getBackground());
        assertNull("OS3 胶囊外不得有整条遮罩", host.getForeground());
        assertEquals(root.getWidth(), host.getWidth());
        assertEquals(root.getHeight(), host.getBottom());
        assertEquals(root.getHeight(), content.getBottom());
        assertEquals("内容应延伸至胶囊与底部栏后方",
                root.getHeight(), content.getHeight() - content.getTop());

        assertNotNull(bar);
        assertTrue("胶囊左侧至少 12dp", bar.getLeft() >= side);
        assertTrue("胶囊右侧至少 12dp",
                bar.getRight() <= root.getWidth() - side);
        assertTrue("发布键隐藏时胶囊仍与宿主同高",
                bar.getHeight() == Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density));
        assertEquals(0, bar.getTop());
        assertTrue("底距至少 12dp", host.getPaddingBottom() >= gap);
        assertEquals("胶囊位于宿主顶部，底部保留避让",
                host.getBottom() - (host.getTop() + bar.getBottom()),
                host.getPaddingBottom());

        int expectedInset = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density)
                + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(expectedInset, scroll.getPaddingBottom());
        assertFalse("滚动内容需穿底显示", scroll.getClipToPadding());
        assertTrue("内容滚动容器应可纵向滚动", scroll.canScrollVertically(1));
        assertTrue(scroll.getChildAt(0).getHeight() > scroll.getHeight());
        assertEquals("末项滚到底时应停在胶囊上方",
                host.getTop() + bar.getTop(),
                scroll.getHeight() - scroll.getPaddingBottom());
        assertTrue("底部避让包含导航栏未避让高度与 12dp 语义",
                scroll.getPaddingBottom() - Math.round(
                        Os3FloatingMetrics.BAR_HEIGHT_DP * density) >= gap);

        // 实际滚动到底（以列表高度与视口高度计算最大距离，避免整数溢出），末项底部应停在胶囊上沿。
        ViewGroup list = (ViewGroup) scroll.getChildAt(0);
        int maxScroll = list.getHeight() + scroll.getPaddingTop()
                + scroll.getPaddingBottom() - scroll.getHeight();
        assertTrue("内容应可纵向滚动", maxScroll > 0);
        scroll.scrollTo(0, maxScroll);
        assertEquals("应滚动到最大可滚动距离", maxScroll, scroll.getScrollY());
        View lastItem = list.getChildAt(list.getChildCount() - 1);
        int lastBottom = topInRoot(lastItem, root) + lastItem.getHeight();
        int capsuleTop = host.getTop() + bar.getTop();
        assertEquals("末项实际滚到底应停在胶囊上方",
                (double) capsuleTop, (double) lastBottom, 1.0);

        int paddingBefore = scroll.getPaddingBottom();
        LiquidGlassInstaller.refreshGlass();
        LiquidGlassInstaller.refreshGlass();
        layoutRoot(root);
        assertEquals("重复刷新不得叠加 inset", paddingBefore, scroll.getPaddingBottom());
        assertEquals(expectedInset, scroll.getPaddingBottom());

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(root);

        assertNull(getInstallerField("sSnapshot"));
        assertNull("卸载后宿主应移除", host.getParent());
        assertEquals(2, root.getChildCount());
        assertSame(content, root.getChildAt(0));
        assertSame(fixture.bar, root.getChildAt(1));
        RelativeLayout.LayoutParams restored =
                (RelativeLayout.LayoutParams) content.getLayoutParams();
        assertEquals(FakeIdResourcesShadow.ID_BAR,
                restored.getRules()[RelativeLayout.ABOVE]);
        assertEquals(0, scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());
    }

    @Test
    public void transparentHostAreaPassesClicksAndScrollsToContent() {
        Fixture fixture = createFixture(false);
        installAndLayout(fixture);

        RelativeLayout root = fixture.root;
        ViewGroup host = fixture.host;
        Os3FloatingBar bar = fixture.os3Bar;
        TrackingScrollView scroll = fixture.scroll;
        RadioGroup radio = fixture.bar;
        int checkedBefore = radio.getCheckedRadioButtonId();
        int selectedBefore = bar.getSelectedIndex();

        float x = host.getLeft() + Math.max(1f, bar.getLeft() / 2f);
        float y = host.getTop() + bar.getTop() + bar.getHeight() / 2f;
        assertTrue("透明点击点应位于宿主内、胶囊外",
                x >= host.getLeft() && x < host.getLeft() + bar.getLeft());
        dispatchTap(root, x, y);
        assertEquals("透明区域点击应落到下方内容", 1, fixture.clicks.get());
        assertEquals("透明点击不得误切页", checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());
        assertTrue(scroll.actionSeen(MotionEvent.ACTION_DOWN));
        assertTrue(scroll.actionSeen(MotionEvent.ACTION_UP));

        // 底部透明避让区同样放行。
        float bottomX = host.getLeft() + host.getPaddingLeft()
                + Math.max(1f, bar.getLeft() / 2f);
        float bottomY = host.getBottom() - Math.max(1f, host.getPaddingBottom() / 2f);
        dispatchTap(root, bottomX, bottomY);
        assertEquals(2, fixture.clicks.get());

        // 从透明区域发起的纵向滑动应由真实内容滚动视图接收；两次递进位移避免首 MOVE 拦截后无位移。
        long downTime = SystemClock.uptimeMillis();
        float step = Math.max(40f, ViewConfiguration.get(root.getContext())
                .getScaledTouchSlop() * 2f);
        float moveY1 = y - step;
        float moveY2 = moveY1 - step;
        dispatchMotion(root, downTime, downTime, MotionEvent.ACTION_DOWN, x, y);
        dispatchMotion(root, downTime, downTime + 16L, MotionEvent.ACTION_MOVE, x, moveY1);
        dispatchMotion(root, downTime, downTime + 32L, MotionEvent.ACTION_MOVE, x, moveY2);
        assertTrue("UP 前内容应已发生滚动", scroll.getScrollY() > 0);
        dispatchMotion(root, downTime, downTime + 48L, MotionEvent.ACTION_UP, x, moveY2);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("透明区域滑动手势应落到内容滚动视图",
                scroll.actionSeen(MotionEvent.ACTION_MOVE));
        assertTrue("内容应实际发生滚动", scroll.getScrollY() > 0);
        assertEquals(checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());

        // 胶囊本体仍正常响应切页。
        View secondTab = bar.tabViewAt(1);
        float tabX = host.getLeft() + bar.getLeft() + secondTab.getLeft()
                + secondTab.getWidth() / 2f;
        float tabY = host.getTop() + bar.getTop() + secondTab.getTop()
                + secondTab.getHeight() / 2f;
        dispatchTap(root, tabX, tabY);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(400L,
                java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(ID_SECOND, radio.getCheckedRadioButtonId());
        assertEquals(1, bar.getSelectedIndex());
    }

    @Test
    public void os3SwitchToClassicMiuixRestoresContentRuleAndScrollInsets() throws Exception {
        Fixture fixture = createFixture(false);
        installAndLayout(fixture);
        ViewGroup oldHost = fixture.host;
        RelativeLayout root = fixture.root;

        HeyboxPrefs.setBoolean(App.KEY_GLASS_OS3_FLOATING_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassStyle(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(root);
        root.getViewTreeObserver().dispatchOnGlobalLayout();
        layoutRoot(root);

        ViewGroup newHost = findHost(root);
        assertNotNull("切回经典 MIUIX 后应安装新的非 OS3 宿主", newHost);
        assertNotSame("OS3 宿主应已移除", oldHost, newHost);
        assertNull(oldHost.getParent());
        assertEquals(0, fixture.scroll.getPaddingBottom());
        assertTrue(fixture.scroll.getClipToPadding());
        RelativeLayout.LayoutParams contentLp =
                (RelativeLayout.LayoutParams) fixture.content.getLayoutParams();
        assertEquals("经典 MIUIX 内容重新约束在新宿主上方",
                newHost.getId(), contentLp.getRules()[RelativeLayout.ABOVE]);
    }

    @Test
    public void os3InstallRollbackRestoresContentRuleAndScrollInsets() throws Exception {
        Fixture fixture = createFixture(true);
        RelativeLayout.LayoutParams original =
                (RelativeLayout.LayoutParams) fixture.content.getLayoutParams();
        assertEquals(FakeIdResourcesShadow.ID_BAR,
                original.getRules()[RelativeLayout.ABOVE]);
        assertEquals(0, fixture.scroll.getPaddingBottom());
        assertTrue(fixture.scroll.getClipToPadding());

        useOs3Mode();
        LiquidGlassInstaller.scheduleInstall(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(fixture.root);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L,
                java.util.concurrent.TimeUnit.MILLISECONDS);
        layoutRoot(fixture.root);

        FailOnOs3RuleContent failed = (FailOnOs3RuleContent) fixture.content;
        assertTrue("注入的约束故障应实际触发", failed.wasTriggered());
        assertEquals("异常发生时 ABOVE 已为 0", 0, failed.triggeredAboveRule());
        assertTrue("异常发生时补偿已生效", failed.triggeredScrollPadding() > 0);
        assertFalse("异常发生时 clipToPadding 已调整",
                failed.triggeredScrollClipToPadding());
        assertNull("安装失败应清理快照", getInstallerField("sSnapshot"));
        assertNull("安装失败应移除宿主", findHost(fixture.root));
        assertEquals(2, fixture.root.getChildCount());
        assertSame(fixture.content, fixture.root.getChildAt(0));
        assertSame(fixture.bar, fixture.root.getChildAt(1));
        RelativeLayout.LayoutParams restored =
                (RelativeLayout.LayoutParams) fixture.content.getLayoutParams();
        assertEquals(FakeIdResourcesShadow.ID_BAR,
                restored.getRules()[RelativeLayout.ABOVE]);
        assertEquals(0, fixture.scroll.getPaddingBottom());
        assertTrue(fixture.scroll.getClipToPadding());
    }

    @Test
    public void os3WithoutSafeVerticalTargetKeepsContentAboveHost() {
        Fixture fixture = createFixture(false);
        fixture.content.removeView(fixture.scroll);
        fixture.content.addView(new View(fixture.activity), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(fixture.root);

        installAndLayout(fixture);

        ViewGroup host = fixture.host;
        RelativeLayout.LayoutParams lp =
                (RelativeLayout.LayoutParams) fixture.content.getLayoutParams();
        assertTrue(host.getId() != 0);
        assertEquals("无安全主纵向视口时保留原有 ABOVE 约束",
                host.getId(), lp.getRules()[RelativeLayout.ABOVE]);
    }

    @Test
    public void os3MainVerticalViewportFindsNestedVerticalListNotHorizontal() {
        Fixture fixture = createFixture(false);
        fixture.content.removeView(fixture.scroll);
        HorizontalScrollView horizontal = new HorizontalScrollView(fixture.activity);
        horizontal.setFillViewport(true);
        FrameLayout page = new FrameLayout(fixture.activity);
        ScrollView vertical = new ScrollView(fixture.activity);
        vertical.setClipToPadding(true);
        vertical.setFillViewport(true);
        int tall = Math.max(200, fixture.root.getHeight() * 2);
        FrameLayout nested = new FrameLayout(fixture.activity);
        ScrollView nestedVertical = new ScrollView(fixture.activity);
        nestedVertical.setClipToPadding(true);
        nested.addView(nestedVertical, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        page.addView(nested, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, tall));
        vertical.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        horizontal.addView(vertical, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        fixture.content.addView(horizontal, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(fixture.root);
        assertTrue(horizontal.getWidth() > 0 && horizontal.getHeight() > 0);
        assertTrue("横向容器子项应有实际宽度", vertical.getWidth() > 0);
        assertTrue("主纵向视口应有实际尺寸", vertical.getHeight() > 0);
        assertNotNull(vertical.getChildAt(0));
        assertTrue(vertical.getChildAt(0).getWidth() > 0);
        assertTrue(vertical.getChildAt(0).getHeight() > 0);
        assertTrue("主纵向视口应实际可滚动", vertical.canScrollVertically(1));

        installAndLayout(fixture);

        float density = fixture.root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + fixture.host.getPaddingBottom()
                - fixture.content.getPaddingBottom();
        assertEquals("应命中主纵向视口", inset, vertical.getPaddingBottom());
        assertFalse(vertical.getClipToPadding());
        assertEquals("横向滚动容器不应被误补偿", 0, horizontal.getPaddingBottom());
        assertTrue(horizontal.getClipToPadding());
        assertEquals("主纵向视口内部嵌套滚动容器不应被误补偿",
                0, nestedVertical.getPaddingBottom());
        assertTrue(nestedVertical.getClipToPadding());
    }

    @Test
    public void os3ContentInsetPreservesRelativePaddingAndHostUpdate() {
        Fixture fixture = createFixture(false);
        fixture.scroll.setPadding(fixture.scroll.getPaddingLeft(),
                fixture.scroll.getPaddingTop(),
                fixture.scroll.getPaddingRight(), 16);
        layoutRoot(fixture.root);
        installAndLayout(fixture);
        float density = fixture.root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + fixture.host.getPaddingBottom()
                - fixture.content.getPaddingBottom();
        int expected = Math.max(16, inset);
        assertEquals("新装按当前 padding 与所需遮挡取安全值", expected,
                fixture.scroll.getPaddingBottom());

        int hostUpdated = expected + 24;
        fixture.scroll.setPadding(fixture.scroll.getPaddingLeft(),
                fixture.scroll.getPaddingTop(),
                fixture.scroll.getPaddingRight(), hostUpdated);
        LiquidGlassInstaller.refreshGlass();
        layoutRoot(fixture.root);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        assertEquals("重扫不得覆盖宿主更新后的 padding",
                hostUpdated, fixture.scroll.getPaddingBottom());

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("宿主绝对写入值作为新基线，卸载保留宿主值",
                hostUpdated, fixture.scroll.getPaddingBottom());
        assertTrue(fixture.scroll.getClipToPadding());
    }

    @Test
    public void os3ContentInsetRestoresOnDetachAndDoesNotStackOnReuse() {
        Fixture fixture = createFixture(false);
        installAndLayout(fixture);
        float density = fixture.root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int expected = capsule + fixture.host.getPaddingBottom()
                - fixture.content.getPaddingBottom();
        assertEquals(expected, fixture.scroll.getPaddingBottom());
        assertFalse(fixture.scroll.getClipToPadding());

        fixture.content.removeView(fixture.scroll);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("离树时应撤销补偿", 0, fixture.scroll.getPaddingBottom());
        assertTrue(fixture.scroll.getClipToPadding());

        FrameLayout other = new FrameLayout(fixture.activity);
        other.addView(fixture.scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        assertEquals("复用到别处不残留补偿", 0, fixture.scroll.getPaddingBottom());
        assertTrue(fixture.scroll.getClipToPadding());

        other.removeView(fixture.scroll);
        fixture.content.addView(fixture.scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(fixture.root);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        LiquidGlassInstaller.refreshGlass();
        layoutRoot(fixture.root);
        assertEquals("重新进入内容树不得重复叠加", expected,
                fixture.scroll.getPaddingBottom());
        assertFalse(fixture.scroll.getClipToPadding());
    }

    @Test
    public void roundedCapsuleCornersPassThroughAndTipsHotspotReceives() {
        ActivityController<Activity> controller =
                Robolectric.buildActivity(Activity.class).setup();
        controllers.add(controller);
        Activity activity = controller.get();
        float density = activity.getResources().getDisplayMetrics().density;
        final int[] contentClicks = {0};
        final int[] tipsClicks = {0};
        final int[] cornerTipLeftClicks = {0};
        final int[] cornerTipRightClicks = {0};

        FrameLayout root = new FrameLayout(activity);
        View content = new View(activity);
        content.setOnClickListener(v -> contentClicks[0]++);
        root.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout sampleRoot = new FrameLayout(activity);
        Os3FloatingBar bar = new Os3FloatingBar(activity);
        bar.setTabs(java.util.Arrays.asList(
                new Os3FloatingBar.TabItem("首页", null),
                new Os3FloatingBar.TabItem("我的", null)));
        bar.setOnTabSelectedListener(index -> bar.setSelectedIndex(index));
        LiquidGlassHostLayout host = new LiquidGlassHostLayout(activity, sampleRoot, bar);
        host.setExternalRendererActive(true);

        int rootWidth = activity.getResources().getDisplayMetrics().widthPixels;
        int barWidth = Math.round(240f * density);
        int barHeight = Math.round(64f * density);
        int barTop = Math.round(20f * density);
        int barLeft = Math.max(0, (rootWidth - barWidth) / 2);
        int tipTargetSize = Math.round(30f * density);
        int cornerTipSize = Math.round(24f * density);

        // 宽透明 tips 容器：仅实际可见/有效子区域为热点；
        // 上方两角可点提示与胶囊圆角重叠，下方两角为不可点/透明背景。
        FrameLayout tips = new FrameLayout(activity);
        View tipTarget = new View(activity);
        tipTarget.setOnClickListener(v -> tipsClicks[0]++);
        View cornerTipLeft = new View(activity);
        cornerTipLeft.setOnClickListener(v -> cornerTipLeftClicks[0]++);
        View cornerTipRight = new View(activity);
        cornerTipRight.setOnClickListener(v -> cornerTipRightClicks[0]++);
        View transparentBottomLeft = new View(activity);
        View transparentBottomRight = new View(activity);
        FrameLayout.LayoutParams tipLp = new FrameLayout.LayoutParams(
                tipTargetSize, tipTargetSize,
                android.view.Gravity.BOTTOM | android.view.Gravity.END);
        tipLp.bottomMargin = Math.round(10f * density);
        tips.addView(tipTarget, tipLp);
        FrameLayout.LayoutParams cornerLeftLp = new FrameLayout.LayoutParams(
                cornerTipSize, cornerTipSize,
                android.view.Gravity.TOP | android.view.Gravity.LEFT);
        cornerLeftLp.leftMargin = barLeft;
        cornerLeftLp.topMargin = barTop;
        tips.addView(cornerTipLeft, cornerLeftLp);
        FrameLayout.LayoutParams cornerRightLp = new FrameLayout.LayoutParams(
                cornerTipSize, cornerTipSize,
                android.view.Gravity.TOP | android.view.Gravity.LEFT);
        cornerRightLp.leftMargin = barLeft + barWidth - cornerTipSize;
        cornerRightLp.topMargin = barTop;
        tips.addView(cornerTipRight, cornerRightLp);
        FrameLayout.LayoutParams transparentLeftLp = new FrameLayout.LayoutParams(
                cornerTipSize, cornerTipSize,
                android.view.Gravity.TOP | android.view.Gravity.LEFT);
        transparentLeftLp.leftMargin = barLeft;
        transparentLeftLp.topMargin = barTop + barHeight - cornerTipSize;
        tips.addView(transparentBottomLeft, transparentLeftLp);
        FrameLayout.LayoutParams transparentRightLp = new FrameLayout.LayoutParams(
                cornerTipSize, cornerTipSize,
                android.view.Gravity.TOP | android.view.Gravity.LEFT);
        transparentRightLp.leftMargin = barLeft + barWidth - cornerTipSize;
        transparentRightLp.topMargin = barTop + barHeight - cornerTipSize;
        tips.addView(transparentBottomRight, transparentRightLp);
        host.setOs3TipsView(tips);

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                barWidth, barHeight, android.view.Gravity.TOP
                | android.view.Gravity.CENTER_HORIZONTAL);
        barLp.topMargin = barTop;
        host.addView(bar, barLp);
        host.addView(tips, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        int hostHeight = Math.round(160f * density);
        FrameLayout.LayoutParams hostLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, hostHeight,
                android.view.Gravity.BOTTOM);
        root.addView(host, hostLp);

        activity.setContentView(root);
        layoutRoot(root);
        host.animate().cancel();
        host.setAlpha(1f);
        host.setScaleX(1f);
        host.setScaleY(1f);

        float tipsX = host.getLeft() + tips.getLeft() + tipTarget.getLeft()
                + tipTarget.getWidth() / 2f;
        float tipsY = host.getTop() + tips.getTop() + tipTarget.getTop()
                + tipTarget.getHeight() / 2f;
        dispatchTap(root, tipsX, tipsY);
        assertEquals("提示层有效热点应可点击", 1, tipsClicks[0]);
        assertEquals(0, contentClicks[0]);
        assertEquals(0, bar.getSelectedIndex());

        // 胶囊左上/右上圆角外与可点 tips 热点重叠：按圆角判定不命中胶囊，
        // 由有效 tips 热点接收（胶囊 elevation 高于 tips 时也需拒收）。
        float overlapCornerLeftX = host.getLeft() + bar.getLeft() + 1f;
        float overlapCornerLeftY = host.getTop() + bar.getTop() + 1f;
        dispatchTap(root, overlapCornerLeftX, overlapCornerLeftY);
        assertEquals("左上圆角外重叠 tips 应由 tips 接收", 1,
                cornerTipLeftClicks[0]);
        assertEquals(0, contentClicks[0]);
        assertEquals(1, tipsClicks[0]);
        assertEquals(0, bar.getSelectedIndex());

        float overlapCornerRightX = host.getLeft() + bar.getRight() - 1f;
        float overlapCornerRightY = host.getTop() + bar.getTop() + 1f;
        dispatchTap(root, overlapCornerRightX, overlapCornerRightY);
        assertEquals("右上圆角外重叠 tips 应由 tips 接收", 1,
                cornerTipRightClicks[0]);
        assertEquals(0, contentClicks[0]);
        assertEquals(1, cornerTipLeftClicks[0]);
        assertEquals(0, bar.getSelectedIndex());

        // 下方两角为不可点/透明背景：胶囊圆角外且 tips 无效，应穿透到下方内容。
        float cornerBottomLeftX = host.getLeft() + bar.getLeft() + 1f;
        float cornerBottomLeftY = host.getTop() + bar.getBottom() - 1f;
        dispatchTap(root, cornerBottomLeftX, cornerBottomLeftY);
        assertEquals("左下透明 tips 不得消费点击", 1, contentClicks[0]);
        float cornerBottomRightX = host.getLeft() + bar.getRight() - 1f;
        float cornerBottomRightY = host.getTop() + bar.getBottom() - 1f;
        dispatchTap(root, cornerBottomRightX, cornerBottomRightY);
        assertEquals("右下透明 tips 不得消费点击", 2, contentClicks[0]);
        assertEquals(0, bar.getSelectedIndex());

        // 宽透明 tips 空白处不应拦截，应穿透到下方内容。
        float blankX = host.getLeft() + Math.round(10f * density);
        float blankY = host.getTop() + bar.getTop() + bar.getHeight()
                + Math.round(10f * density);
        dispatchTap(root, blankX, blankY);
        assertEquals("宽透明 tips 空白处应穿透", 3, contentClicks[0]);
        assertEquals(1, tipsClicks[0]);
        assertEquals(1, cornerTipLeftClicks[0]);
        assertEquals(1, cornerTipRightClicks[0]);

        // 未接管手势时，宿主对透明圆角 DOWN/UP 使用同一命中规则，均不消费。
        float hostCornerX = bar.getLeft() + 1f;
        float hostCornerY = bar.getTop() + bar.getHeight() - 1f;
        MotionEvent hostDown = MotionEvent.obtain(
                SystemClock.uptimeMillis(), SystemClock.uptimeMillis(),
                MotionEvent.ACTION_DOWN, hostCornerX, hostCornerY, 0);
        assertFalse("宿主透明圆角 DOWN 应放行", host.dispatchTouchEvent(hostDown));
        hostDown.recycle();
        MotionEvent hostUp = MotionEvent.obtain(
                SystemClock.uptimeMillis(), SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP, hostCornerX, hostCornerY, 0);
        assertFalse("宿主透明圆角 UP 应与 DOWN 一致放行",
                host.dispatchTouchEvent(hostUp));
        hostUp.recycle();

        // 胶囊本体内部仍正常响应选择。
        View secondTab = bar.tabViewAt(1);
        float tabX = host.getLeft() + bar.getLeft() + secondTab.getLeft()
                + secondTab.getWidth() / 2f;
        float tabY = host.getTop() + bar.getTop() + secondTab.getTop()
                + secondTab.getHeight() / 2f;
        dispatchTap(root, tabX, tabY);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(400L,
                java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(1, bar.getSelectedIndex());
        assertEquals(3, contentClicks[0]);
        assertEquals(1, tipsClicks[0]);
        assertEquals(1, cornerTipLeftClicks[0]);
        assertEquals(1, cornerTipRightClicks[0]);
    }

    @Test
    public void os3CapsuleOffsetSyncsPublishButtonAndResetsOnUninstall() throws Exception {
        Fixture fixture = createFixture(false);
        addMidTab(fixture);
        installAndLayout(fixture);
        RelativeLayout root = fixture.root;
        ViewGroup host = fixture.host;
        Os3FloatingBar bar = fixture.os3Bar;
        RadioGroup radio = fixture.bar;
        View center = (View) getInstallerField("sCenterRefStatic");
        assertNotNull("偶数标签下发布键应可见", center);
        assertEquals(View.VISIBLE, center.getVisibility());
        float density = root.getResources().getDisplayMetrics().density;
        float maxBand = 4f * density;
        int checkedBefore = radio.getCheckedRadioButtonId();
        int selectedBefore = bar.getSelectedIndex();

        View tab0 = bar.tabViewAt(0);
        float downX = host.getLeft() + bar.getLeft() + tab0.getLeft()
                + tab0.getWidth() / 2f;
        float downY = host.getTop() + bar.getTop() + tab0.getTop()
                + tab0.getHeight() / 2f;
        float moveX = downX + 60f * density;
        long downTime = SystemClock.uptimeMillis();
        dispatchMotion(root, downTime, downTime, MotionEvent.ACTION_DOWN, downX, downY);
        dispatchMotion(root, downTime, downTime + 16L, MotionEvent.ACTION_MOVE,
                moveX, downY);
        float offset = bar.getTranslationX();
        assertTrue("整栏牵引应产生可见偏移", offset > 0f);
        assertTrue("整栏牵引不得超过 4dp", offset <= maxBand + 0.01f);
        assertEquals("发布键应随胶囊同步位移",
                offset, center.getTranslationX(), 0.01f);
        float barCenter = host.getLeft() + bar.getLeft() + bar.getWidth() / 2f
                + bar.getTranslationX();
        float plusCenter = host.getLeft() + center.getLeft() + center.getWidth() / 2f
                + center.getTranslationX();
        assertEquals("发布键与胶囊保持相对几何居中", barCenter, plusCenter, 2f);
        assertTrue("胶囊视觉左边界不越出宿主",
                bar.getLeft() + bar.getTranslationX() >= 0f);
        assertTrue("胶囊视觉右边界不越出宿主",
                bar.getRight() + bar.getTranslationX() <= host.getWidth());

        dispatchMotion(root, downTime, downTime + 32L, MotionEvent.ACTION_CANCEL,
                moveX, downY);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(800L,
                java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(0f, bar.getTranslationX(), 0.0001f);
        assertEquals(0f, center.getTranslationX(), 0.0001f);
        assertEquals(checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());

        // 再次拖动产生非零偏移后切回经典模式：卸载与状态重置需清理位移与动画。
        downTime = SystemClock.uptimeMillis();
        dispatchMotion(root, downTime, downTime, MotionEvent.ACTION_DOWN, downX, downY);
        dispatchMotion(root, downTime, downTime + 16L, MotionEvent.ACTION_MOVE,
                moveX, downY);
        assertTrue("第二次牵引应产生偏移", bar.getTranslationX() > 0f);
        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(root);
        assertNull("卸载后宿主应移除", host.getParent());
        assertEquals(0f, bar.getTranslationX(), 0.0001f);
        assertEquals(0f, center.getTranslationX(), 0.0001f);
        assertEquals(0f, getOs3FloatField(bar, "mCapsuleOffsetPx"), 0.0001f);
        assertNull("卸载后动画驱动应停止", getOs3Field(bar, "mIndicatorAnimator"));
    }

    @Test
    public void os3VisiblePlusEdgeReleaseCancelsBothDirections() throws Exception {
        Fixture fixture = createFixture(false);
        addMidTab(fixture);
        installAndLayout(fixture);
        RelativeLayout root = fixture.root;
        ViewGroup host = fixture.host;
        Os3FloatingBar bar = fixture.os3Bar;
        RadioGroup radio = fixture.bar;
        View center = (View) getInstallerField("sCenterRefStatic");
        assertNotNull("偶数标签下发布键应可见", center);
        assertEquals(View.VISIBLE, center.getVisibility());
        float density = root.getResources().getDisplayMetrics().density;
        float maxBand = 4f * density;
        int checkedBefore = radio.getCheckedRadioButtonId();
        int selectedBefore = bar.getSelectedIndex();
        View tab0 = bar.tabViewAt(0);
        View tab1 = bar.tabViewAt(1);
        float gapCenterX = host.getLeft() + center.getLeft() + center.getWidth() / 2f;

        // 右拖：在可见发布槽右缘以内半个偏移量处松手，局部坐标仍在发布槽内。
        float downX = host.getLeft() + bar.getLeft() + tab0.getLeft()
                + tab0.getWidth() / 2f;
        float downY = host.getTop() + bar.getTop() + tab0.getTop()
                + tab0.getHeight() / 2f;
        long downTime = SystemClock.uptimeMillis();
        dispatchMotion(root, downTime, downTime, MotionEvent.ACTION_DOWN, downX, downY);
        dispatchMotion(root, downTime, downTime + 16L, MotionEvent.ACTION_MOVE,
                gapCenterX, downY);
        float rightOffset = bar.getTranslationX();
        assertTrue("右拖应产生正向胶囊偏移",
                rightOffset > 0f && rightOffset <= maxBand + 0.01f);
        float rightReleaseX = host.getLeft() + center.getRight() + rightOffset / 2f;
        dispatchMotion(root, downTime, downTime + 32L, MotionEvent.ACTION_UP,
                rightReleaseX, downY);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1000L,
                java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals("右拖在可见发布槽右缘内半偏移处松手应取消",
                checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());
        assertEquals(0f, bar.getTranslationX(), 0.0001f);
        assertNull(getOs3Field(bar, "mIndicatorAnimator"));

        // 左拖：在可见发布槽左缘以内半个偏移量处松手，局部坐标仍在发布槽内。
        downX = host.getLeft() + bar.getLeft() + tab1.getLeft()
                + tab1.getWidth() / 2f;
        downY = host.getTop() + bar.getTop() + tab1.getTop()
                + tab1.getHeight() / 2f;
        downTime = SystemClock.uptimeMillis();
        dispatchMotion(root, downTime, downTime, MotionEvent.ACTION_DOWN, downX, downY);
        dispatchMotion(root, downTime, downTime + 16L, MotionEvent.ACTION_MOVE,
                gapCenterX, downY);
        float leftOffset = bar.getTranslationX();
        assertTrue("左拖应产生负向胶囊偏移",
                leftOffset < 0f && leftOffset >= -maxBand - 0.01f);
        float leftReleaseX = host.getLeft() + center.getLeft() + leftOffset / 2f;
        dispatchMotion(root, downTime, downTime + 32L, MotionEvent.ACTION_UP,
                leftReleaseX, downY);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1000L,
                java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals("左拖在可见发布槽左缘内半偏移处松手应取消",
                checkedBefore, radio.getCheckedRadioButtonId());
        assertEquals(selectedBefore, bar.getSelectedIndex());
        assertEquals(0f, bar.getTranslationX(), 0.0001f);
        assertNull(getOs3Field(bar, "mIndicatorAnimator"));
    }

    private static void addMidTab(Fixture fixture) {
        FrameLayout midTab = new FrameLayout(fixture.activity);
        midTab.setId(FakeIdResourcesShadow.ID_MID_TAB);
        float density = fixture.activity.getResources().getDisplayMetrics().density;
        int size = Math.round(48f * density);
        RelativeLayout.LayoutParams midLp = new RelativeLayout.LayoutParams(size, size);
        midLp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        fixture.root.addView(midTab, midLp);
    }

    private static Object getOs3Field(Os3FloatingBar bar, String name) throws Exception {
        Field field = Os3FloatingBar.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(bar);
    }

    private static float getOs3FloatField(Os3FloatingBar bar, String name) throws Exception {
        return ((Float) getOs3Field(bar, name)).floatValue();
    }

    @Test
    public void os3ContentBehindSwitchesBothWaysWithCurrentPage() {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        TrackingScrollView scroll = fixture.scroll;
        content.removeView(scroll);
        View staticPage = new View(fixture.activity);
        content.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom()
                - content.getPaddingBottom();

        assertEquals("静态页初始保留 ABOVE=host",
                host.getId(), aboveRule(content));

        content.removeView(staticPage);
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        assertEquals("切到列表页解除 ABOVE", 0, aboveRule(content));
        assertEquals(inset, scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());

        content.removeView(scroll);
        content.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        assertEquals("切回静态页恢复 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals("切回静态页应撤销补偿", 0, scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());

        content.removeView(staticPage);
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        assertEquals("再次切回列表页重新解除 ABOVE", 0, aboveRule(content));
        assertEquals("再次启用不得叠加补偿", inset, scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());
    }

    @Test
    public void os3HiddenOffscreenPartialViewportsDoNotUnlockContent() {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        content.removeView(fixture.scroll);
        int contentHeight = content.getHeight();

        ScrollView hidden = new ScrollView(fixture.activity);
        addTallScrollContent(hidden, contentHeight * 3);
        hidden.setVisibility(View.GONE);
        ScrollView offscreen = new ScrollView(fixture.activity);
        addTallScrollContent(offscreen, contentHeight * 3);
        offscreen.setTranslationX(root.getWidth() + 200f);
        ScrollView partial = new ScrollView(fixture.activity);
        partial.setClipToPadding(true);
        addTallScrollContent(partial, contentHeight * 3);
        FrameLayout.LayoutParams partialLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, contentHeight,
                android.view.Gravity.TOP);
        partialLp.topMargin = contentHeight / 2;

        content.addView(hidden, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(offscreen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(partial, partialLp);
        layoutRoot(root);
        assertTrue("局部列表需真实可滚动", partial.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        assertEquals("隐藏/离屏/局部列表不得解除 ABOVE",
                host.getId(), aboveRule(content));
        for (ScrollView view : new ScrollView[]{hidden, offscreen, partial}) {
            assertEquals(0, view.getPaddingBottom());
            assertTrue(view.getClipToPadding());
        }

        // 移出隐藏/离屏并让局部列表完整可见后，应重新启用穿底与补偿。
        content.removeView(hidden);
        content.removeView(offscreen);
        partial.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom()
                - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, partial.getPaddingBottom());
        assertFalse(partial.getClipToPadding());
    }

    @Test
    public void os3ContentInsetIncludesHostBottomMargin() {
        Fixture fixture = createFixture(false);
        installAndLayout(fixture);
        ViewGroup root = fixture.root;
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int margin = Math.round(18f * density);

        RelativeLayout.LayoutParams hostLp =
                (RelativeLayout.LayoutParams) host.getLayoutParams();
        hostLp.bottomMargin = margin;
        host.setLayoutParams(hostLp);
        reflow(fixture);

        int expected = capsule + host.getPaddingBottom() + margin
                - fixture.content.getPaddingBottom();
        assertEquals("补偿应纳入宿主底 margin",
                expected, fixture.scroll.getPaddingBottom());
    }

    @Test
    public void os3RtlHostShrinksPaddingKeepsCompensationAndRestores() {
        ApplicationInfo appInfoApp = RuntimeEnvironment.getApplication().getApplicationInfo();
        int originalAppFlags = appInfoApp.flags;
        appInfoApp.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        try {
            Fixture fixture = createFixture(false);
            ApplicationInfo appInfo = fixture.activity.getApplicationInfo();
            int originalFlags = appInfo.flags;
            appInfo.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
            try {
                TrackingScrollView scroll = fixture.scroll;
                scroll.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                scroll.setPaddingRelative(12, 0, 24, 16);
                layoutRoot(fixture.root);
                assertEquals("RTL 需实际解析为 RTL",
                        View.LAYOUT_DIRECTION_RTL, scroll.getLayoutDirection());
                installAndLayout(fixture);
                ViewGroup host = fixture.host;
                float density = fixture.root.getResources().getDisplayMetrics().density;
                int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
                int inset = capsule + host.getPaddingBottom()
                        - fixture.content.getPaddingBottom();
                assertEquals(Math.max(16, inset), scroll.getPaddingBottom());
                assertEquals(12, scroll.getPaddingStart());
                assertEquals(24, scroll.getPaddingEnd());
                assertEquals(24, scroll.getPaddingLeft());
                assertEquals(12, scroll.getPaddingRight());

                // 宿主在 RTL 下调小 bottom padding：保留宿主新基线并恢复安全停靠，
                // 不丢补偿、不叠加，且保留相对左右 padding。
                scroll.setPaddingRelative(12, 0, 24, 4);
                reflow(fixture);
                assertEquals("宿主调小 padding 后仍保持必要补偿",
                        Math.max(4, inset), scroll.getPaddingBottom());
                assertEquals(12, scroll.getPaddingStart());
                assertEquals(24, scroll.getPaddingEnd());
                assertEquals(24, scroll.getPaddingLeft());
                assertEquals(12, scroll.getPaddingRight());

                HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
                HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
                GlassConfig.load(fixture.activity);
                LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
                Shadows.shadowOf(Looper.getMainLooper()).idle();
                assertEquals("卸载恢复宿主新基线", 4, scroll.getPaddingBottom());
                assertEquals(12, scroll.getPaddingStart());
                assertEquals(24, scroll.getPaddingEnd());
                assertEquals(24, scroll.getPaddingLeft());
                assertEquals(12, scroll.getPaddingRight());
                assertTrue(scroll.getClipToPadding());
            } finally {
                appInfo.flags = originalFlags;
            }
        } finally {
            appInfoApp.flags = originalAppFlags;
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    public void os3ContentBehindStaysStableAcrossTenLayouts() {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        float density = root.getResources().getDisplayMetrics().density;
        int listHeight = Math.round(190f * density);
        TrackingScrollView topList = new TrackingScrollView(fixture.activity);
        topList.setFillViewport(true);
        addTallScrollContent(topList, Math.max(4000, root.getHeight() * 4));
        content.addView(topList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listHeight,
                android.view.Gravity.TOP));
        layoutRoot(root);
        assertTrue("顶部小列表需真实可滚动", topList.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("第 " + round + " 轮小列表不应解除 ABOVE",
                    host.getId(), aboveRule(content));
            assertEquals("第 " + round + " 轮不应重复写规则",
                    writes, content.layoutParamWrites);
            assertEquals(0, topList.getPaddingBottom());
            assertTrue(topList.getClipToPadding());
        }

        content.removeView(topList);
        content.addView(fixture.scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        layoutOnce(fixture);
        layoutOnce(fixture);
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom()
                - content.getPaddingBottom();
        writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("第 " + round + " 轮主列表应稳定启用", 0,
                    aboveRule(content));
            assertEquals("第 " + round + " 轮补偿不应抖动",
                    inset, fixture.scroll.getPaddingBottom());
            assertEquals("第 " + round + " 轮不应重复写规则",
                    writes, content.layoutParamWrites);
            assertFalse(fixture.scroll.getClipToPadding());
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    public void os3FixedHeightShortViewportWithoutOverlapStaysDocked() {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        float density = root.getResources().getDisplayMetrics().density;
        int fixedHeight = Math.max(1, root.getHeight() - Math.round(76f * density));
        TrackingScrollView fixedView = new TrackingScrollView(fixture.activity);
        fixedView.setFillViewport(true);
        addTallScrollContent(fixedView, 100);
        content.addView(fixedView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, fixedHeight,
                android.view.Gravity.TOP));
        layoutRoot(root);

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("第 " + round + " 轮固定高度无重叠内容保持占位",
                    host.getId(), aboveRule(content));
            assertEquals("第 " + round + " 轮不得反复写规则",
                    writes, content.layoutParamWrites);
            assertEquals(0, fixedView.getPaddingBottom());
            assertTrue(fixedView.getClipToPadding());
        }
    }

    @Test
    public void os3ContentInsetUsesActualOverlapWithFixedBottomSibling() {
        Fixture fixture = createFixture(false);
        FrameLayout content = fixture.content;
        content.removeView(fixture.scroll);
        float density = fixture.root.getResources().getDisplayMetrics().density;
        final int[] fixedClicks = {0};
        int smallFixed = Math.round(4f * density);
        LinearLayout page = new LinearLayout(fixture.activity);
        page.setOrientation(LinearLayout.VERTICAL);
        TrackingScrollView scroll = new TrackingScrollView(fixture.activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(true);
        addTallScrollContent(scroll, Math.max(4000,
                fixture.root.getHeight() * 4));
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        View fixed = new View(fixture.activity);
        fixed.setOnClickListener(v -> fixedClicks[0]++);
        page.addView(fixed, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, smallFixed));
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(fixture.root);
        assertTrue("固定底部兄弟上方列表需真实可滚动",
                scroll.canScrollVertically(1));

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int expected = Math.max(0, capsule + host.getPaddingBottom()
                - smallFixed - content.getPaddingBottom());
        assertTrue(expected > 0);
        assertEquals(0, aboveRule(content));
        assertEquals("固定底栏兄弟应只补偿实际重叠量",
                expected, scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());
        int capsuleTop = host.getTop() + fixture.os3Bar.getTop();
        int capsuleBottom = capsuleTop + fixture.os3Bar.getHeight();
        int fixedCenterY = topInRoot(fixed, fixture.root) + fixed.getHeight() / 2;
        assertFalse("固定底部按钮中心不得落入胶囊",
                fixedCenterY >= capsuleTop && fixedCenterY < capsuleBottom);
        dispatchTap(fixture.root, fixture.root.getWidth() / 2f, fixedCenterY);
        assertEquals("固定底部按钮应可点击", 1, fixedClicks[0]);

        LinearLayout.LayoutParams largeLp =
                (LinearLayout.LayoutParams) fixed.getLayoutParams();
        largeLp.height = Math.round(80f * density);
        fixed.setLayoutParams(largeLp);
        reflow(fixture);
        assertEquals("固定操作区与胶囊重叠时保留 ABOVE 占位",
                host.getId(), aboveRule(content));
        assertEquals("保留占位后撤销列表补偿", 0, scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());
        int fixedCenterY2 = topInRoot(fixed, fixture.root) + fixed.getHeight() / 2;
        int capsuleTop2 = host.getTop() + fixture.os3Bar.getTop();
        int capsuleBottom2 = capsuleTop2 + fixture.os3Bar.getHeight();
        assertFalse("保留占位后固定按钮中心不得落入胶囊",
                fixedCenterY2 >= capsuleTop2 && fixedCenterY2 < capsuleBottom2);
        dispatchTap(fixture.root, fixture.root.getWidth() / 2f, fixedCenterY2);
        assertEquals("保留占位后固定按钮仍可点击", 2, fixedClicks[0]);
    }

    @Test
    public void os3ContentInsetSeparatesHostWritesFromModuleCompensation() {
        int[] hostValues = {0, 40, 79, 80, 120};
        for (int hostValue : hostValues) {
            useOs3Mode();
            Fixture fixture = createFixture(false);
            fixture.scroll.setPadding(fixture.scroll.getPaddingLeft(),
                    fixture.scroll.getPaddingTop(),
                    fixture.scroll.getPaddingRight(), 16);
            layoutRoot(fixture.root);
            installAndLayout(fixture);
            FrameLayout content = fixture.content;
            TrackingScrollView scroll = fixture.scroll;
            ViewGroup host = fixture.host;
            float density = fixture.root.getResources().getDisplayMetrics().density;
            int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
            int inset = capsule + host.getPaddingBottom()
                    - content.getPaddingBottom();
            int initial = Math.max(16, inset);
            assertEquals("初始按当前 padding 与遮挡取安全值", initial,
                    scroll.getPaddingBottom());

            scroll.setPadding(scroll.getPaddingLeft(), scroll.getPaddingTop(),
                    scroll.getPaddingRight(), hostValue);
            reflow(fixture);
            int expectedActive = Math.max(hostValue, inset);
            assertEquals("hostValue=" + hostValue + " 应按宿主值与遮挡取安全值",
                    expectedActive, scroll.getPaddingBottom());

            HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
            HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
            GlassConfig.load(fixture.activity);
            LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals("hostValue=" + hostValue + " 首次卸载应保留宿主值",
                    hostValue, scroll.getPaddingBottom());
            assertTrue(scroll.getClipToPadding());

            useOs3Mode();
            layoutRoot(fixture.root);
            installAndLayout(fixture);
            assertEquals("hostValue=" + hostValue + " 重装应保持同一语义",
                    expectedActive, scroll.getPaddingBottom());
            assertFalse(scroll.getClipToPadding());

            HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
            HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
            GlassConfig.load(fixture.activity);
            LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals("hostValue=" + hostValue + " 二次卸载应保留宿主值",
                    hostValue, scroll.getPaddingBottom());
            assertTrue(scroll.getClipToPadding());
        }
    }

    @Test
    public void os3HostExternalPaddingSurvivesDetachReattachAndUninstall() {
        useOs3Mode();
        Fixture fixture = createFixture(false);
        fixture.scroll.setPadding(fixture.scroll.getPaddingLeft(),
                fixture.scroll.getPaddingTop(),
                fixture.scroll.getPaddingRight(), 16);
        layoutRoot(fixture.root);
        installAndLayout(fixture);
        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        TrackingScrollView scroll = fixture.scroll;
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int required = capsule + host.getPaddingBottom()
                - content.getPaddingBottom();
        int initial = Math.max(16, required);
        assertEquals(initial, scroll.getPaddingBottom());

        int hostValue = initial + 24;
        scroll.setPadding(scroll.getPaddingLeft(), scroll.getPaddingTop(),
                scroll.getPaddingRight(), hostValue);
        reflow(fixture);
        assertEquals("宿主外部写入持续挂载时保留", hostValue,
                scroll.getPaddingBottom());

        content.removeView(scroll);
        assertEquals("宿主写入离树不应回退旧基线", hostValue,
                scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());

        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        layoutOnce(fixture);
        layoutOnce(fixture);
        assertEquals("外部写入离树重挂不得重复叠加", hostValue,
                scroll.getPaddingBottom());

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("卸载仍保留宿主新基线", hostValue,
                scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());
    }

    @Test
    public void os3ContentInsetImmediateDetachRestoresBaseline() {
        Fixture fixture = createFixture(false);
        installAndLayout(fixture);
        FrameLayout content = fixture.content;
        ViewGroup host = fixture.host;
        float density = fixture.root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom()
                - content.getPaddingBottom();
        assertEquals(inset, fixture.scroll.getPaddingBottom());
        content.removeView(fixture.scroll);
        assertEquals("立即脱挂应撤销补偿", 0, fixture.scroll.getPaddingBottom());
        assertTrue(fixture.scroll.getClipToPadding());

        TrackingScrollView late = new TrackingScrollView(fixture.activity);
        late.setFillViewport(true);
        addTallScrollContent(late, Math.max(4000,
                fixture.root.getHeight() * 4));
        content.addView(late, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(fixture.root);
        assertTrue("后挂列表需真实可滚动", late.canScrollVertically(1));
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        assertEquals("附上列表应先完成补偿", inset, late.getPaddingBottom());
        content.removeView(late);
        assertEquals("补偿后立即 detach 应恢复宿主基线", 0,
                late.getPaddingBottom());
        assertTrue(late.getClipToPadding());
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    public void os3WeightedFlexibleViewportDoesNotOscillate() {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        float density = root.getResources().getDisplayMetrics().density;
        LinearLayout page = new LinearLayout(fixture.activity);
        page.setOrientation(LinearLayout.VERTICAL);
        TrackingScrollView list = new TrackingScrollView(fixture.activity);
        list.setFillViewport(true);
        list.setClipToPadding(true);
        addTallScrollContent(list, Math.max(4000, root.getHeight() * 4));
        page.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 983f));
        View bottom = new View(fixture.activity);
        page.addView(bottom, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 17f));
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("多权重列表需真实可滚动", list.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("第 " + round + " 轮多权重预测不应解除 ABOVE",
                    host.getId(), aboveRule(content));
            assertEquals("第 " + round + " 轮多权重不应反复写规则",
                    writes, content.layoutParamWrites);
            assertEquals(0, list.getPaddingBottom());
            assertTrue(list.getClipToPadding());
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    public void os3FrameLayoutDefaultAndTopGravityStayDocked() {
        for (boolean explicitTop : new boolean[]{false, true}) {
            useOs3Mode();
            Fixture fixture = createFixture(false);
            ViewGroup root = fixture.root;
            CountingContent content = (CountingContent) fixture.content;
            content.removeView(fixture.scroll);
            float density = root.getResources().getDisplayMetrics().density;
            int listHeight = Math.round(720f * density);
            TrackingScrollView list = new TrackingScrollView(fixture.activity);
            list.setFillViewport(true);
            list.setClipToPadding(true);
            addTallScrollContent(list, Math.max(4000, root.getHeight() * 4));
            FrameLayout.LayoutParams lp = explicitTop
                    ? new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, listHeight,
                            android.view.Gravity.TOP)
                    : new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, listHeight);
            content.addView(list, lp);
            layoutRoot(root);
            assertTrue("gravity=" + explicitTop + " 列表需真实可滚动",
                    list.canScrollVertically(1));

            installAndLayout(fixture);
            ViewGroup host = fixture.host;
            int writes = content.layoutParamWrites;
            for (int round = 0; round < 10; round++) {
                layoutOnce(fixture);
                assertEquals("explicitTop=" + explicitTop + " 第 " + round
                                + " 轮不应解除 ABOVE",
                        host.getId(), aboveRule(content));
                assertEquals("explicitTop=" + explicitTop + " 第 " + round
                                + " 轮不得反复写规则",
                        writes, content.layoutParamWrites);
                assertEquals(0, list.getPaddingBottom());
                assertTrue(list.getClipToPadding());
            }

            HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
            HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
            GlassConfig.load(fixture.activity);
            LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    public void os3ExplicitWeightSumViewportDoesNotOscillate() {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        float density = root.getResources().getDisplayMetrics().density;
        LinearLayout page = new LinearLayout(fixture.activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setWeightSum(1000f);
        TrackingScrollView list = new TrackingScrollView(fixture.activity);
        list.setFillViewport(true);
        list.setClipToPadding(true);
        addTallScrollContent(list, Math.max(4000, root.getHeight() * 4));
        page.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 984f));
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("显式 weightSum 列表需真实可滚动", list.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("显式 weightSum 第 " + round + " 轮不应解除 ABOVE",
                    host.getId(), aboveRule(content));
            assertEquals("显式 weightSum 第 " + round + " 轮不得反复写规则",
                    writes, content.layoutParamWrites);
            assertEquals(0, list.getPaddingBottom());
            assertTrue(list.getClipToPadding());
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    public void os3NestedWeightedLayoutDoesNotOscillate() {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        float density = root.getResources().getDisplayMetrics().density;
        FrameLayout page = new FrameLayout(fixture.activity);
        LinearLayout inner = new LinearLayout(fixture.activity);
        inner.setOrientation(LinearLayout.VERTICAL);
        TrackingScrollView list = new TrackingScrollView(fixture.activity);
        list.setFillViewport(true);
        list.setClipToPadding(true);
        addTallScrollContent(list, Math.max(4000, root.getHeight() * 4));
        inner.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 983f));
        inner.addView(new View(fixture.activity), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 17f));
        page.addView(inner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("嵌套多权重列表需真实可滚动", list.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("嵌套布局第 " + round + " 轮不应解除 ABOVE",
                    host.getId(), aboveRule(content));
            assertEquals("嵌套布局第 " + round + " 轮不得反复写规则",
                    writes, content.layoutParamWrites);
            assertEquals(0, list.getPaddingBottom());
            assertTrue(list.getClipToPadding());
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    public void os3OverlayFixedButtonBlocksBehind() {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        content.removeView(fixture.scroll);
        float density = root.getResources().getDisplayMetrics().density;
        TrackingScrollView list = new TrackingScrollView(fixture.activity);
        list.setFillViewport(true);
        list.setClipToPadding(true);
        addTallScrollContent(list, Math.max(4000, root.getHeight() * 4));
        content.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        final int[] buttonClicks = {0};
        View button = new View(fixture.activity);
        button.setOnClickListener(v -> buttonClicks[0]++);
        int buttonSize = Math.round(80f * density);
        FrameLayout.LayoutParams buttonLp = new FrameLayout.LayoutParams(
                buttonSize, buttonSize,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        content.addView(button, buttonLp);
        layoutRoot(root);
        assertTrue("叠放列表需真实可滚动", list.canScrollVertically(1));

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        assertEquals("叠放可点按钮落入胶囊范围时保留 ABOVE 占位",
                host.getId(), aboveRule(content));
        assertEquals(0, list.getPaddingBottom());
        assertTrue(list.getClipToPadding());
        int capsuleTop = host.getTop() + fixture.os3Bar.getTop();
        int capsuleBottom = capsuleTop + fixture.os3Bar.getHeight();
        int centerY = topInRoot(button, root) + button.getHeight() / 2;
        assertFalse("叠放按钮中心不得落入胶囊",
                centerY >= capsuleTop && centerY < capsuleBottom);
        dispatchTap(root, root.getWidth() / 2f, centerY);
        assertEquals("叠放按钮应可点击", 1, buttonClicks[0]);
    }

    @Test
    public void os3HostExternalPaddingStableAcrossReinstall() {
        useOs3Mode();
        Fixture fixture = createFixture(false);
        fixture.scroll.setPadding(fixture.scroll.getPaddingLeft(),
                fixture.scroll.getPaddingTop(),
                fixture.scroll.getPaddingRight(), 16);
        layoutRoot(fixture.root);
        installAndLayout(fixture);
        FrameLayout content = fixture.content;
        TrackingScrollView scroll = fixture.scroll;
        ViewGroup host = fixture.host;
        float density = fixture.root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom()
                - content.getPaddingBottom();
        int initial = Math.max(16, inset);
        assertEquals(initial, scroll.getPaddingBottom());
        int hostValue = initial + 24;
        scroll.setPadding(scroll.getPaddingLeft(), scroll.getPaddingTop(),
                scroll.getPaddingRight(), hostValue);
        reflow(fixture);
        assertEquals(hostValue, scroll.getPaddingBottom());

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(hostValue, scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());

        useOs3Mode();
        layoutRoot(fixture.root);
        installAndLayout(fixture);
        assertEquals("重新安装同一实例不得重复叠加上限", hostValue,
                scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("再次卸载仍保留宿主基线", hostValue,
                scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());
    }

    @Test
    public void os3DestroyDiscardUnbindsListenerAndRestoresReusableView() {
        Fixture fixture = createFixture(false);
        TrackingScrollView scroll = fixture.scroll;
        int listenerBaseline = attachListenerCount(scroll);
        installAndLayout(fixture);
        float density = fixture.root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + fixture.host.getPaddingBottom()
                - fixture.content.getPaddingBottom();
        assertEquals(inset, scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());
        assertTrue("安装应新增 attach 监听",
                attachListenerCount(scroll) > listenerBaseline);

        fixture.controller.pause().stop().destroy();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(fixture.activity.isDestroyed());
        invokePrivate("discardDestroyedSnapshot", new Class<?>[0]);

        assertNull(getInstallerField("sSnapshot"));
        assertEquals("销毁丢弃快照应撤销模块补偿", 0, scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());
        assertEquals("销毁丢弃快照应解绑本次 attach 监听", listenerBaseline,
                attachListenerCount(scroll));

        ViewGroup oldParent = (ViewGroup) scroll.getParent();
        if (oldParent != null) {
            oldParent.removeView(scroll);
        }
        ActivityController<Activity> second =
                Robolectric.buildActivity(Activity.class).setup();
        controllers.add(second);
        Activity activity = second.get();
        FrameLayout container = new FrameLayout(activity);
        container.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        activity.setContentView(container);
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        container.measure(
                View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY));
        container.layout(0, 0, dm.widthPixels, dm.heightPixels);
        assertEquals("复用视图不残留补偿", 0, scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());
        assertEquals(listenerBaseline, attachListenerCount(scroll));
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3ProfileHeaderClippedConsecutiveViewportUnlocksAndRestores() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int rootHeight = root.getHeight();
        int headerHeight = Math.max(1, rootHeight / 4);
        int viewportHeight = Math.max(1, rootHeight - headerHeight);
        FrameLayout page = new FrameLayout(activity);
        View header = new View(activity);
        page.addView(header, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight,
                android.view.Gravity.TOP));
        MeConsecutiveLayout viewport = new MeConsecutiveLayout(activity);
        viewport.setClipToPadding(true);
        for (int i = 0; i < 40; i++) {
            View item = new View(activity);
            item.setOnClickListener(v -> fixture.clicks.incrementAndGet());
            viewport.addView(item, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 100));
        }
        FrameLayout.LayoutParams viewportLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, viewportHeight,
                android.view.Gravity.TOP);
        viewportLp.topMargin = headerHeight;
        page.addView(viewport, viewportLp);
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("页头下方自定义联动滚动容器需可纵向滚动",
                viewport.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        Os3FloatingBar bar = fixture.os3Bar;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals("页头裁剪的滚动页应解除 ABOVE", 0, aboveRule(content));
        assertEquals("inset 应落到联动滚动容器",
                inset, viewport.getPaddingBottom());
        assertFalse(viewport.getClipToPadding());

        int writes = content.layoutParamWrites;
        for (int round = 0; round < 5; round++) {
            layoutOnce(fixture);
            assertEquals(0, aboveRule(content));
            assertEquals(inset, viewport.getPaddingBottom());
            assertEquals("逐次布局不得重复写约束", writes,
                    content.layoutParamWrites);
        }

        float x = host.getLeft() + Math.max(1f, bar.getLeft() / 2f);
        float y = host.getTop() + bar.getTop() + bar.getHeight() / 2f;
        dispatchTap(root, x, y);
        assertTrue("透明宿主区域点击应落到页头下方内容",
                fixture.clicks.get() > 0);
        assertEquals(ID_FIRST, fixture.bar.getCheckedRadioButtonId());

        int maxScroll = viewport.getScrollRange();
        assertTrue(maxScroll > 0);
        viewport.scrollTo(0, maxScroll);
        View lastItem = viewport.getChildAt(viewport.getChildCount() - 1);
        int lastBottom = topInRoot(lastItem, root) + lastItem.getHeight();
        int capsuleTop = host.getTop() + bar.getTop();
        assertEquals("实际滚到底时末项应停在胶囊上沿",
                (double) capsuleTop, (double) lastBottom, 1.0);
        viewport.scrollTo(0, 0);

        View staticPage = new View(activity);
        content.removeView(page);
        content.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        assertEquals("切到静态页应恢复 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals("切走应撤销自定义滚动容器补偿",
                0, viewport.getPaddingBottom());
        assertTrue(viewport.getClipToPadding());

        content.removeView(staticPage);
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        assertEquals("切回我的页应重新解除 ABOVE", 0, aboveRule(content));
        assertEquals("切回不得叠加补偿", inset, viewport.getPaddingBottom());
        assertFalse(viewport.getClipToPadding());

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(activity);
        LiquidGlassInstaller.applyGlassEnabled(activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(root);
        assertNull(getInstallerField("sSnapshot"));
        assertNull(host.getParent());
        assertEquals("卸载恢复 ABOVE 原始底栏",
                FakeIdResourcesShadow.ID_BAR, aboveRule(content));
        assertEquals(0, viewport.getPaddingBottom());
        assertTrue(viewport.getClipToPadding());
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HeaderClippedScrollViewPassesTransparentSwipeToContent() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        content.removeView(fixture.scroll);
        int rootHeight = root.getHeight();
        int headerHeight = Math.max(1, rootHeight / 4);
        int viewportHeight = Math.max(1, rootHeight - headerHeight);
        FrameLayout page = new FrameLayout(activity);
        View header = new View(activity);
        page.addView(header, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight,
                android.view.Gravity.TOP));
        TrackingScrollView scroll = new TrackingScrollView(activity);
        scroll.setClipToPadding(true);
        scroll.setFillViewport(true);
        addTallScrollContent(scroll, Math.max(4000, rootHeight * 4));
        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, viewportHeight,
                android.view.Gravity.TOP);
        scrollLp.topMargin = headerHeight;
        page.addView(scroll, scrollLp);
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("页头下方滚动视图需可纵向滚动", scroll.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        Os3FloatingBar bar = fixture.os3Bar;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals("页头裁剪的滚动页应解除 ABOVE", 0, aboveRule(content));
        assertEquals(inset, scroll.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());

        float x = host.getLeft() + Math.max(1f, bar.getLeft() / 2f);
        float y = host.getTop() + bar.getTop() + bar.getHeight() / 2f;
        long downTime = SystemClock.uptimeMillis();
        float step = Math.max(40f, ViewConfiguration.get(root.getContext())
                .getScaledTouchSlop() * 2f);
        float moveY1 = y - step;
        float moveY2 = moveY1 - step;
        dispatchMotion(root, downTime, downTime, MotionEvent.ACTION_DOWN, x, y);
        dispatchMotion(root, downTime, downTime + 16L,
                MotionEvent.ACTION_MOVE, x, moveY1);
        dispatchMotion(root, downTime, downTime + 32L,
                MotionEvent.ACTION_MOVE, x, moveY2);
        dispatchMotion(root, downTime, downTime + 48L,
                MotionEvent.ACTION_UP, x, moveY2);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("透明区域滑动手势应落到内容滚动视图",
                scroll.actionSeen(MotionEvent.ACTION_MOVE));
        assertTrue("内容应实际发生滚动", scroll.getScrollY() > 0);

        ViewGroup list = (ViewGroup) scroll.getChildAt(0);
        int maxScroll = list.getHeight() + scroll.getPaddingTop()
                + scroll.getPaddingBottom() - scroll.getHeight();
        assertTrue(maxScroll > 0);
        scroll.scrollTo(0, maxScroll);
        View lastItem = list.getChildAt(list.getChildCount() - 1);
        int lastBottom = topInRoot(lastItem, root) + lastItem.getHeight();
        int capsuleTop = host.getTop() + bar.getTop();
        assertEquals("实际滚到底时末项应停在胶囊上沿",
                (double) capsuleTop, (double) lastBottom, 1.0);
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3CustomWrapperWithSingleScrollChildUsesInnerViewport() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        content.removeView(fixture.scroll);
        int rootHeight = root.getHeight();
        int headerHeight = Math.max(1, rootHeight / 4);
        int dividerHeight = Math.max(1, rootHeight / 40);
        int scrollTop = headerHeight + dividerHeight;
        int scrollHeight = Math.max(1, rootHeight - scrollTop);
        OuterScrollWrapper wrapper = new OuterScrollWrapper(activity);
        View header = new View(activity);
        wrapper.addView(header, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight,
                android.view.Gravity.TOP));
        View divider = new View(activity);
        FrameLayout.LayoutParams dividerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dividerHeight,
                android.view.Gravity.TOP);
        dividerLp.topMargin = headerHeight;
        wrapper.addView(divider, dividerLp);
        TrackingScrollView scroll = new TrackingScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(true);
        addTallScrollContent(scroll, Math.max(4000, rootHeight * 4));
        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, scrollHeight,
                android.view.Gravity.TOP);
        scrollLp.topMargin = scrollTop;
        wrapper.addView(scroll, scrollLp);
        content.addView(wrapper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("内层滚动视图需可纵向滚动", scroll.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals("带页头分隔的单滚动子项包装仍应解除 ABOVE",
                0, aboveRule(content));
        assertEquals("应使用内层滚动视口，而非单子项包装",
                inset, scroll.getPaddingBottom());
        assertEquals("外层包装不应被当作主滚动容器",
                0, wrapper.getPaddingBottom());
        assertFalse(scroll.getClipToPadding());
        assertTrue("外层包装 clipToPadding 不应被改动",
                wrapper.getClipToPadding());
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3FixedHeightHeaderClippedPageDoesNotOscillate() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int rootHeight = root.getHeight();
        int headerHeight = Math.max(1, rootHeight * 624 / 1920);
        int fixedPageHeight = Math.max(headerHeight + 1,
                rootHeight * 1692 / 1920);
        int listHeight = Math.max(headerHeight + 1,
                rootHeight * 1488 / 1920);
        FrameLayout fixedPage = new FrameLayout(activity);
        View header = new View(activity);
        fixedPage.addView(header, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight,
                android.view.Gravity.TOP));
        TrackingScrollView list = new TrackingScrollView(activity);
        list.setFillViewport(true);
        list.setClipToPadding(true);
        addTallScrollContent(list, Math.max(4000, rootHeight * 4));
        FrameLayout.LayoutParams listLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listHeight,
                android.view.Gravity.TOP);
        listLp.topMargin = headerHeight;
        fixedPage.addView(list, listLp);
        content.addView(fixedPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, fixedPageHeight,
                android.view.Gravity.TOP));
        layoutRoot(root);
        assertTrue("固定页内的列表需可真实滚动",
                list.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        assertEquals("固定高度裁剪页不得解除 ABOVE",
                host.getId(), aboveRule(content));
        assertEquals(0, list.getPaddingBottom());
        assertTrue(list.getClipToPadding());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("第 " + round + " 轮不得来回切换 ABOVE",
                    host.getId(), aboveRule(content));
            assertEquals("第 " + round + " 轮不得写入 inset",
                    0, list.getPaddingBottom());
            assertEquals("第 " + round + " 轮不得反复写约束",
                    writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3SingleScrollWrapperFixedButtonBlocksBehind() {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        content.removeView(fixture.scroll);
        float density = root.getResources().getDisplayMetrics().density;
        OuterScrollWrapper wrapper = new OuterScrollWrapper(fixture.activity);
        TrackingScrollView list = new TrackingScrollView(fixture.activity);
        list.setFillViewport(true);
        list.setClipToPadding(true);
        addTallScrollContent(list, Math.max(4000, root.getHeight() * 4));
        wrapper.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        final int[] clicks = {0};
        View button = new View(fixture.activity);
        button.setOnClickListener(v -> clicks[0]++);
        int buttonSize = Math.round(80f * density);
        wrapper.addView(button, new FrameLayout.LayoutParams(
                buttonSize, buttonSize,
                android.view.Gravity.BOTTOM
                        | android.view.Gravity.CENTER_HORIZONTAL));
        content.addView(wrapper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("包装内列表需可真实滚动", list.canScrollVertically(1));

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        assertEquals("未选中包装内的固定按钮与胶囊重叠时应保留占位",
                host.getId(), aboveRule(content));
        assertEquals(0, list.getPaddingBottom());
        assertTrue(list.getClipToPadding());
        int capsuleTop = host.getTop() + fixture.os3Bar.getTop();
        int capsuleBottom = capsuleTop + fixture.os3Bar.getHeight();
        int centerY = topInRoot(button, root) + button.getHeight() / 2;
        assertFalse("固定按钮中心不得落入胶囊矩形",
                centerY >= capsuleTop && centerY < capsuleBottom);
        dispatchTap(root, root.getWidth() / 2f, centerY);
        assertEquals("固定按钮应可真实点击", 1, clicks[0]);
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3TwoSegmentConsecutiveScrollerUsesUniqueOuterInsetAndLastItemReachable() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        content.removeView(fixture.scroll);
        int rootHeight = root.getHeight();
        MeConsecutiveLayout outer = new MeConsecutiveLayout(activity);
        outer.setClipToPadding(true);
        TrackingScrollView first = new TrackingScrollView(activity);
        first.setFillViewport(true);
        first.setClipToPadding(true);
        addTallScrollContent(first, Math.max(4000, rootHeight * 4));
        TrackingScrollView second = new TrackingScrollView(activity);
        second.setFillViewport(true);
        second.setClipToPadding(true);
        addTallScrollContent(second, Math.max(4000, rootHeight * 4));
        outer.addView(first, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, rootHeight)));
        outer.addView(second, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, rootHeight)));
        content.addView(outer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("第一段列表需可纵向滚动", first.canScrollVertically(1));
        assertTrue("第二段列表需可纵向滚动", second.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        Os3FloatingBar bar = fixture.os3Bar;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals("双段滚动页应解除 ABOVE", 0, aboveRule(content));
        assertEquals("inset 只应落到外层联动容器",
                inset, outer.getPaddingBottom());
        assertFalse(outer.getClipToPadding());
        assertEquals("内层第一段不应被重复 inset", 0, first.getPaddingBottom());
        assertEquals("内层第二段不应被重复 inset", 0, second.getPaddingBottom());
        assertTrue(first.getClipToPadding());
        assertTrue(second.getClipToPadding());

        int maxOuterScroll = outer.getScrollRange();
        assertTrue(maxOuterScroll > 0);
        outer.scrollTo(0, maxOuterScroll);
        ViewGroup secondList = (ViewGroup) second.getChildAt(0);
        int maxInnerScroll = secondList.getHeight() + second.getPaddingTop()
                + second.getPaddingBottom() - second.getHeight();
        assertTrue(maxInnerScroll > 0);
        second.scrollTo(0, maxInnerScroll);
        View lastItem = secondList.getChildAt(secondList.getChildCount() - 1);
        int lastBottom = topInRoot(lastItem, root) + lastItem.getHeight();
        int capsuleTop = host.getTop() + bar.getTop();
        assertEquals("双段滚动末项应停在胶囊上沿",
                (double) capsuleTop, (double) lastBottom, 1.0);
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3FixedHeightListInsideStretchablePageDoesNotOscillate() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int rootHeight = root.getHeight();
        int headerHeight = Math.max(1, rootHeight * 624 / 1920);
        int listHeight = Math.max(1, rootHeight * 1100 / 1920);
        FrameLayout page = new FrameLayout(activity);
        View header = new View(activity);
        page.addView(header, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight,
                android.view.Gravity.TOP));
        TrackingScrollView list = new TrackingScrollView(activity);
        list.setFillViewport(true);
        list.setClipToPadding(true);
        addTallScrollContent(list, Math.max(4000, rootHeight * 4));
        FrameLayout.LayoutParams listLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listHeight,
                android.view.Gravity.TOP);
        listLp.topMargin = headerHeight;
        page.addView(list, listLp);
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("可伸展页内固定高列表需可滚动",
                list.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        assertEquals("固定高列表实际底边不足以覆盖胶囊时不得解除 ABOVE",
                host.getId(), aboveRule(content));
        assertEquals(0, list.getPaddingBottom());
        assertTrue(list.getClipToPadding());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("第 " + round + " 轮保持 ABOVE=host",
                    host.getId(), aboveRule(content));
            assertEquals(0, list.getPaddingBottom());
            assertEquals("第 " + round + " 轮不得反复写约束",
                    writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3WrapContentScrollViewFillingParentDoesNotOscillate() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int topMargin = 100;
        int originalBottomPadding = 96;
        int childContentHeight = 1528;
        TrackingScrollView scroll = new TrackingScrollView(activity);
        scroll.setClipToPadding(true);
        scroll.setFillViewport(true);
        scroll.setPadding(scroll.getPaddingLeft(), scroll.getPaddingTop(),
                scroll.getPaddingRight(), originalBottomPadding);
        addTallScrollContent(scroll, childContentHeight);
        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP);
        scrollLp.topMargin = topMargin;
        content.addView(scroll, scrollLp);
        layoutRoot(root);

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        ViewGroup tallContent = (ViewGroup) scroll.getChildAt(0);
        assertEquals("真实滚动子内容实测高度应为 1528",
                childContentHeight, tallContent.getHeight());
        assertEquals("反例 ScrollView 在占位态应填满可用高度 1592",
                1592, scroll.getHeight());
        scroll.scrollTo(0, 33);
        assertEquals("扣除底部 padding 后应可实际滚动 32px",
                32, scroll.getScrollY());
        scroll.scrollTo(0, 0);
        assertEquals(0, scroll.getScrollY());
        assertEquals("WRAP_CONTENT 自身滚动容器填满父高不得解除 ABOVE",
                host.getId(), aboveRule(content));
        assertEquals("不得改写原始底部 padding",
                originalBottomPadding, scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("第 " + round + " 轮保持 ABOVE=host",
                    host.getId(), aboveRule(content));
            assertEquals(originalBottomPadding,
                    scroll.getPaddingBottom());
            assertTrue(scroll.getClipToPadding());
            assertEquals("第 " + round + " 轮不得反复写约束",
                    writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3NestedWrapFrameLayoutScrollViewDoesNotOscillate() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int topMargin = 100;
        int originalBottomPadding = 96;
        int childContentHeight = 1528;
        FrameLayout outer = new FrameLayout(activity);
        FrameLayout.LayoutParams outerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP);
        outerLp.topMargin = topMargin;
        TrackingScrollView scroll = new TrackingScrollView(activity);
        scroll.setClipToPadding(true);
        scroll.setFillViewport(true);
        scroll.setPadding(scroll.getPaddingLeft(), scroll.getPaddingTop(),
                scroll.getPaddingRight(), originalBottomPadding);
        addTallScrollContent(scroll, childContentHeight);
        outer.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(outer, outerLp);
        layoutRoot(root);

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        ViewGroup tallContent = (ViewGroup) scroll.getChildAt(0);
        assertEquals("嵌套真实滚动子内容实测高度应为 1528",
                childContentHeight, tallContent.getHeight());
        assertEquals("嵌套 ScrollView 占位态应填满可用高度 1592",
                1592, scroll.getHeight());
        assertEquals("外层 FrameLayout 占位态高度应为 1592",
                1592, outer.getHeight());
        scroll.scrollTo(0, 33);
        assertEquals("扣除底部 padding 后嵌套 ScrollView 应可实际滚动 32px",
                32, scroll.getScrollY());
        scroll.scrollTo(0, 0);
        assertEquals(0, scroll.getScrollY());
        assertEquals("普通 FrameLayout 包装内 ScrollView 不得仅凭满高解除 ABOVE",
                host.getId(), aboveRule(content));
        assertEquals("原底部 padding 不应丢失",
                originalBottomPadding, scroll.getPaddingBottom());
        assertTrue(scroll.getClipToPadding());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 10; round++) {
            layoutOnce(fixture);
            assertEquals("第 " + round + " 轮保持 ABOVE=host",
                    host.getId(), aboveRule(content));
            assertEquals(originalBottomPadding,
                    scroll.getPaddingBottom());
            assertTrue(scroll.getClipToPadding());
            assertEquals("第 " + round + " 轮不得反复写约束",
                    writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3FoldedHeaderPageUsesParentGrowthAndStaysStable() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int rootHeight = root.getHeight();
        int collapsedHeader = Math.max(1, rootHeight * 204 / 1920);
        FrameLayout coordinator = new FrameLayout(activity);
        View appbar = new View(activity);
        coordinator.addView(appbar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, collapsedHeader,
                android.view.Gravity.TOP));
        FrameLayout viewPager = new FrameLayout(activity);
        FrameLayout.LayoutParams vpLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.Gravity.TOP);
        vpLp.topMargin = collapsedHeader;
        coordinator.addView(viewPager, vpLp);
        FrameLayout fragmentRoot = new FrameLayout(activity);
        viewPager.addView(fragmentRoot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout multiStatus = new FrameLayout(activity);
        fragmentRoot.addView(multiStatus, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        RefreshLikeWrapper smartRefresh = new RefreshLikeWrapper(activity);
        multiStatus.addView(smartRefresh, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        MeConsecutiveLayout viewport = new MeConsecutiveLayout(activity);
        viewport.setClipToPadding(true);
        for (int i = 0; i < 40; i++) {
            viewport.addView(new View(activity), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 100));
        }
        smartRefresh.addView(viewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(coordinator, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertTrue("折叠态联动滚动容器需可纵向滚动",
                viewport.canScrollVertically(1));
        assertEquals("折叠态页底应为当前页可用高度，不应人为裁剪",
                 multiStatus.getHeight(), smartRefresh.getHeight());
        assertEquals("折叠态占位页底应贴合内容底",
                content.getHeight(),
                topInRoot(viewport, root) + viewport.getHeight());

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        Os3FloatingBar bar = fixture.os3Bar;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals("折叠态页面解除 ABOVE", 0, aboveRule(content));
        assertEquals("折叠态 inset 应落到联动滚动容器",
                inset, viewport.getPaddingBottom());
        assertFalse(viewport.getClipToPadding());
        assertEquals("wrap_content 单子项包装不应被写 inset",
                0, smartRefresh.getPaddingBottom());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(0, aboveRule(content));
            assertEquals(inset, viewport.getPaddingBottom());
            assertEquals(writes, content.layoutParamWrites);
        }

        View staticPage = new View(activity);
        content.removeView(coordinator);
        content.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        assertEquals("折叠态切走应恢复 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals(0, viewport.getPaddingBottom());
        assertTrue(viewport.getClipToPadding());

        content.removeView(staticPage);
        content.addView(coordinator, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        assertEquals("折叠态切回应重新解除 ABOVE", 0, aboveRule(content));
        assertEquals("折叠态切回不得叠加 inset",
                inset, viewport.getPaddingBottom());
        assertFalse(viewport.getClipToPadding());
        int readdWrites = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(0, aboveRule(content));
            assertEquals(inset, viewport.getPaddingBottom());
            assertEquals(readdWrites, content.layoutParamWrites);
        }

        int maxScroll = viewport.getScrollRange();
        assertTrue(maxScroll > 0);
        viewport.scrollTo(0, maxScroll);
        View lastItem = viewport.getChildAt(viewport.getChildCount() - 1);
        int lastBottom = topInRoot(lastItem, root) + lastItem.getHeight();
        int capsuleTop = host.getTop() + bar.getTop();
        assertEquals("折叠态滚到底末项应停在胶囊上沿",
                (double) capsuleTop, (double) lastBottom, 1.0);
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerTransitionKeepsContentBehindCapsuleAndRestores() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);
        int headerHeight = height * 624 / 1920;
        int pageHeight = height * 1716 / 1920;
        int transitionVisibleWidth = width * 312 / 1080;
        int transitionScrollX = width - transitionVisibleWidth;
        assertEquals(768, transitionScrollX);

        FrameLayout coordinator = new FrameLayout(activity);
        View header = new View(activity);
        coordinator.addView(header, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight,
                android.view.Gravity.TOP));
        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout.LayoutParams pagerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pageHeight,
                android.view.Gravity.TOP);
        pagerLp.topMargin = headerHeight;
        coordinator.addView(pager, pagerLp);

        FrameLayout dataPage = new FrameLayout(activity);
        MeConsecutiveLayout dataViewport = new MeConsecutiveLayout(activity);
        dataViewport.setClipToPadding(true);
        View dataHeader = new View(activity);
        dataViewport.addView(dataHeader, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pageHeight + 100));
        TrackingScrollView dataOffscreenList = new TrackingScrollView(activity);
        dataOffscreenList.setClipToPadding(true);
        addTallScrollContent(dataOffscreenList, pageHeight * 2);
        dataViewport.addView(dataOffscreenList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pageHeight));
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pageHeight));

        FrameLayout dynamicPage = new FrameLayout(activity);
        RefreshLikeWrapper dynamicWrapper = new RefreshLikeWrapper(activity);
        TrackingScrollView dynamicViewport = new TrackingScrollView(activity);
        dynamicViewport.setClipToPadding(true);
        dynamicViewport.setFillViewport(true);
        addTallScrollContent(dynamicViewport, pageHeight * 2);
        dynamicWrapper.addView(dynamicViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        dynamicPage.addView(dynamicWrapper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dynamicPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pageHeight));

        content.addView(coordinator, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, pager.getWidth());
        assertEquals(pageHeight, pager.getHeight());
        assertEquals(width, dataPage.getWidth());
        assertEquals(pageHeight, dataPage.getHeight());
        assertEquals(width, dataViewport.getWidth());
        assertEquals(pageHeight, dataViewport.getHeight());
        assertEquals(width, dynamicViewport.getWidth());
        assertEquals(pageHeight, dynamicViewport.getHeight());
        assertTrue("数据页自定义纵向容器需可滚动",
                dataViewport.canScrollVertically(1));
        assertTrue("动态页纵向视口需可滚动",
                dynamicViewport.canScrollVertically(1));
        assertTrue("数据页内部下方列表应处于当前视口外",
                dataOffscreenList.getTop() >= dataViewport.getHeight());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();

        assertEquals("数据页完整可见时应解除 ABOVE", 0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals(0, dynamicViewport.getPaddingBottom());
        assertTrue(dynamicViewport.getClipToPadding());
        assertEquals("视口外内部列表不应被误补偿",
                0, dataOffscreenList.getPaddingBottom());
        assertTrue(dataOffscreenList.getClipToPadding());
        assertEquals("横向分页容器本身不应被写补偿",
                0, pager.getPaddingBottom());
        assertTrue(pager.getClipToPadding());
        assertEquals("横向页面外层包装不应被写补偿",
                0, dynamicWrapper.getPaddingBottom());
        assertTrue(dynamicWrapper.getClipToPadding());

        // 数据 -> 动态中间帧：数据页只露出 312/1080，动态页露出 768/1080。
        pager.scrollTo(transitionScrollX, 0);
        layoutOnce(fixture);
        assertEquals("水平过渡中间帧不得回退 ABOVE", 0, aboveRule(content));
        assertEquals("过渡中数据页补偿不得丢失",
                inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals("过渡中动态页补偿不得叠加或丢失",
                inset, dynamicViewport.getPaddingBottom());
        assertFalse(dynamicViewport.getClipToPadding());
        int transitionWrites = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals("中间帧重复布局保持解除 ABOVE", 0, aboveRule(content));
            assertEquals("中间帧数据页不叠加补偿",
                    inset, dataViewport.getPaddingBottom());
            assertEquals("中间帧动态页不叠加补偿",
                    inset, dynamicViewport.getPaddingBottom());
            assertEquals("中间帧不得反复写 ABOVE 约束",
                    transitionWrites, content.layoutParamWrites);
        }

        // 多轮来回切换：过渡帧始终解锁，稳定后只保留当前页补偿。
        for (int cycle = 0; cycle < 2; cycle++) {
            pager.scrollTo(width, 0);
            layoutOnce(fixture);
            layoutOnce(fixture);
            assertEquals("动态页稳定后解除 ABOVE", 0, aboveRule(content));
            assertEquals("动态页应获得补偿", inset, dynamicViewport.getPaddingBottom());
            assertFalse(dynamicViewport.getClipToPadding());
            assertEquals("离屏数据页应撤销补偿", 0, dataViewport.getPaddingBottom());
            assertTrue(dataViewport.getClipToPadding());

            pager.scrollTo(transitionScrollX, 0);
            layoutOnce(fixture);
            assertEquals("动态 -> 数据中间帧不得回退 ABOVE", 0, aboveRule(content));
            assertEquals(inset, dataViewport.getPaddingBottom());
            assertEquals(inset, dynamicViewport.getPaddingBottom());

            pager.scrollTo(0, 0);
            layoutOnce(fixture);
            layoutOnce(fixture);
            assertEquals("数据页恢复完整可见后解除 ABOVE", 0, aboveRule(content));
            assertEquals(inset, dataViewport.getPaddingBottom());
            assertFalse(dataViewport.getClipToPadding());
            assertEquals("离屏动态页应撤销补偿", 0, dynamicViewport.getPaddingBottom());
            assertTrue(dynamicViewport.getClipToPadding());
        }

        // 过渡到静态页：中间帧不回退，稳定到静态页后恢复 ABOVE=host，再切回数据页恢复。
        pager.removeView(dynamicPage);
        View staticPage = new View(activity);
        pager.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pageHeight));
        pager.scrollTo(transitionScrollX, 0);
        layoutOnce(fixture);
        assertEquals("过渡到静态页中间帧仍不得先回退 ABOVE",
                0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        layoutOnce(fixture);
        assertEquals("静态页稳定后应恢复 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals("静态页稳定后列表补偿应撤销",
                0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());

        pager.scrollTo(transitionScrollX, 0);
        layoutOnce(fixture);
        assertEquals("静态页回数据页过渡中间帧解除 ABOVE",
                0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        pager.scrollTo(0, 0);
        layoutOnce(fixture);
        layoutOnce(fixture);
        assertEquals("切回数据页后保持解除 ABOVE", 0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        int stableWrites = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(0, aboveRule(content));
            assertEquals(inset, dataViewport.getPaddingBottom());
            assertEquals(stableWrites, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3NarrowHorizontalCardNearCapsuleDoesNotUnlockContent() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        for (int i = 0; i < 3; i++) {
            RadioButton extra = new RadioButton(activity);
            extra.setId(ID_FIRST + 2 + i);
            extra.setText("Tab" + i);
            fixture.bar.addView(extra);
        }
        NarrowHorizontalHost narrowHost = new NarrowHorizontalHost(activity);
        FrameLayout.LayoutParams narrowLp = new FrameLayout.LayoutParams(
                600, ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.Gravity.CENTER_HORIZONTAL);
        TrackingScrollView card = new TrackingScrollView(activity);
        card.setClipToPadding(true);
        card.setFillViewport(true);
        addTallScrollContent(card, height * 3);
        card.setTranslationX(-535f);
        narrowHost.addView(card, new FrameLayout.LayoutParams(
                540, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(narrowHost, narrowLp);
        layoutRoot(root);
        assertEquals(240, narrowHost.getLeft());
        assertEquals(600, narrowHost.getWidth());
        assertEquals(540, card.getWidth());
        assertTrue("窄卡片需真实可纵向滚动", card.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        assertTrue("胶囊左缘应覆盖窄卡片露出的5px区域",
                fixture.os3Bar.getLeft() <= 240);
        assertTrue("胶囊右缘应覆盖窄卡片露出的5px区域",
                fixture.os3Bar.getRight() >= 245);
        assertEquals("窄横向容器内窄卡片只露 5px 不得解除 ABOVE",
                host.getId(), aboveRule(content));
        assertEquals("窄卡片不得被写补偿", 0, card.getPaddingBottom());
        assertTrue(card.getClipToPadding());
        assertEquals(0, narrowHost.getPaddingBottom());
        assertTrue(narrowHost.getClipToPadding());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 5; round++) {
            layoutOnce(fixture);
            assertEquals("窄卡片持续保持 ABOVE=host",
                    host.getId(), aboveRule(content));
            assertEquals(0, card.getPaddingBottom());
            assertTrue(card.getClipToPadding());
            assertEquals(writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerScrollEndpointReevaluatesWithoutLayout() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        TrackingScrollView dynamicViewport = new TrackingScrollView(activity);
        dynamicViewport.setClipToPadding(true);
        dynamicViewport.setFillViewport(true);
        addTallScrollContent(dynamicViewport, height * 3);
        View staticPage = new View(activity);
        pager.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dynamicViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, pager.getWidth());
        assertEquals(width, dataViewport.getWidth());
        assertEquals(width, dynamicViewport.getWidth());
        assertTrue(dataViewport.canScrollVertically(1));
        assertTrue(dynamicViewport.canScrollVertically(1));

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        assertNotNull("安装后应注册横向滚动重判监听",
                getInstallerField("sOs3ScrollListener"));
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();

        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertEquals(0, dynamicViewport.getPaddingBottom());

        int transitionScrollX = width - width * 312 / 1080;
        assertEquals(768, transitionScrollX);
        pager.scrollTo(transitionScrollX, 0);
        dispatchScrollFrame(fixture);
        assertEquals("仅滚动中间帧也应解除 ABOVE", 0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertEquals(inset, dynamicViewport.getPaddingBottom());

        // 连续滚动多次后只合帧重判一次：最终停在静态页终点，无需手动布局。
        pager.scrollTo(width, 0);
        dispatchScrollChanged(fixture);
        Runnable firstPending = (Runnable) getInstallerField("sOs3ScrollReapply");
        assertNotNull("第一次滚动应生成合帧重判任务", firstPending);
        pager.scrollTo(width * 2, 0);
        dispatchScrollChanged(fixture);
        assertSame("连续滚动应复用同一个合帧重判任务", firstPending,
                getInstallerField("sOs3ScrollReapply"));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("合帧重判执行后应清理任务",
                getInstallerField("sOs3ScrollReapply"));
        assertEquals("仅滚动到静态页终点应恢复 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals("离开数据页后应撤销 data 补偿",
                0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertEquals("离开动态页后应撤销 dynamic 补偿",
                0, dynamicViewport.getPaddingBottom());
        assertTrue(dynamicViewport.getClipToPadding());

        pager.scrollTo(width, 0);
        dispatchScrollFrame(fixture);
        assertEquals("仅滚动回动态页终点应解除 ABOVE", 0, aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertEquals(inset, dynamicViewport.getPaddingBottom());
        assertFalse(dynamicViewport.getClipToPadding());

        pager.scrollTo(0, 0);
        dispatchScrollFrame(fixture);
        assertEquals("仅滚动回数据页终点应解除 ABOVE", 0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals(0, dynamicViewport.getPaddingBottom());
        assertTrue(dynamicViewport.getClipToPadding());

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(activity);
        LiquidGlassInstaller.applyGlassEnabled(activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("卸载应解绑滚动重判监听",
                getInstallerField("sOs3ScrollListener"));
        assertNull("卸载应清理待执行重判任务",
                getInstallerField("sOs3ScrollReapply"));
        assertNull("卸载应清理横向分页引用",
                getInstallerField("sOs3HorizontalPagerRef"));
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerPaddingAndTranslationTransitionKeepsUnlocked() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);
        content.setPadding(20, 0, 20, 0);
        int contentWidth = width - 40;
        assertEquals(1040, contentWidth);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout dynamicPage = new FrameLayout(activity);
        TrackingScrollView dynamicViewport = new TrackingScrollView(activity);
        dynamicViewport.setClipToPadding(true);
        dynamicViewport.setFillViewport(true);
        addTallScrollContent(dynamicViewport, height * 3);
        dynamicPage.addView(dynamicViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dynamicPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(contentWidth, pager.getWidth());
        assertEquals(contentWidth, dataViewport.getWidth());
        assertEquals(contentWidth, dynamicViewport.getWidth());
        assertTrue(dataViewport.canScrollVertically(1));
        assertTrue(dynamicViewport.canScrollVertically(1));

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertEquals(0, dynamicViewport.getPaddingBottom());

        int transitionScrollX = contentWidth / 2;
        assertEquals(520, transitionScrollX);
        pager.scrollTo(transitionScrollX, 0);
        layoutOnce(fixture);
        assertEquals("带内容 padding 的 scrollX 中间帧不得回退 ABOVE",
                0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals(inset, dynamicViewport.getPaddingBottom());
        assertFalse(dynamicViewport.getClipToPadding());

        // 同一几何改用页面 translationX 模拟平移，scrollX 归零。
        pager.scrollTo(0, 0);
        dataPage.setTranslationX(-transitionScrollX);
        dynamicPage.setTranslationX(-transitionScrollX);
        layoutOnce(fixture);
        assertEquals("带 translationX 平移的中间帧不得回退 ABOVE",
                0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals(inset, dynamicViewport.getPaddingBottom());
        assertFalse(dynamicViewport.getClipToPadding());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(0, aboveRule(content));
            assertEquals(inset, dataViewport.getPaddingBottom());
            assertEquals(inset, dynamicViewport.getPaddingBottom());
            assertEquals(writes, content.layoutParamWrites);
        }

        dataPage.setTranslationX(0f);
        dynamicPage.setTranslationX(0f);
        layoutOnce(fixture);
        assertEquals("平移复位后数据页保持解除 ABOVE", 0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals(0, dynamicViewport.getPaddingBottom());
        assertTrue(dynamicViewport.getClipToPadding());
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPaddedPagerDoesNotRelaxOverflowingPage() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        pager.setPadding(20, 0, 20, 0);
        TrackingScrollView viewport = new TrackingScrollView(activity);
        viewport.setClipToPadding(true);
        viewport.setFillViewport(true);
        addTallScrollContent(viewport, height * 3);
        pager.addView(viewport, new FrameLayout.LayoutParams(
                1080, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(1080, pager.getWidth());
        assertEquals(1080, viewport.getWidth());
        pager.scrollTo(300, 0);
        layoutRoot(root);
        assertTrue(viewport.canScrollVertically(1));

        installAndLayout(fixture);
        ViewGroup host = fixture.host;
        assertEquals("分页容器 padding 后可用宽度小于内容宽度时不得放宽",
                host.getId(), aboveRule(content));
        assertEquals("超宽页不得被写补偿", 0, viewport.getPaddingBottom());
        assertTrue(viewport.getClipToPadding());
        assertEquals(0, pager.getPaddingBottom());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 4; round++) {
            layoutOnce(fixture);
            assertEquals(host.getId(), aboveRule(content));
            assertEquals(0, viewport.getPaddingBottom());
            assertTrue(viewport.getClipToPadding());
            assertEquals(writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerFirstDynamicUnmeasuredKeepsStableInsetUntilReady() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout dynamicPage = new FrameLayout(activity);
        FrameLayout unmeasured = new FrameLayout(activity);
        TrackingScrollView dynamicViewport = new TrackingScrollView(activity);
        dynamicViewport.setClipToPadding(true);
        dynamicViewport.setFillViewport(true);
        addTallScrollContent(dynamicViewport, height * 3);
        unmeasured.addView(dynamicViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        dynamicPage.addView(unmeasured, new FrameLayout.LayoutParams(0, 0));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dynamicPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, pager.getWidth());
        assertEquals(width, dataPage.getWidth());
        assertEquals(width, dynamicPage.getWidth());
        assertTrue(dynamicPage.getHeight() > 0);
        assertEquals(0, unmeasured.getWidth());
        assertEquals(0, unmeasured.getHeight());
        assertEquals(0, dynamicViewport.getWidth());
        assertEquals(0, dynamicViewport.getHeight());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertNotNull("安装后应已跟踪水平分页容器",
                getInstallerField("sOs3HorizontalPagerRef"));

        // fresh 首次动态：scrollX=1072/1080，data 仅露 8px 不与胶囊相交，dynamic 仍 0x0。
        pager.scrollTo(width - 8, 0);
        layoutOnce(fixture);
        assertEquals("尾段 scrollX 未对齐时保持 ABOVE=0", 0, aboveRule(content));
        assertEquals("过渡空窗内旧 data inset 不得丢失",
                inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals(0, dynamicViewport.getPaddingBottom());
        int writes = content.layoutParamWrites;
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertEquals(writes, content.layoutParamWrites);

        // scrollX 到达页边界，但 incoming dynamic 页内部容器仍为 0x0。
        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals("目标页已对齐但未测量完成时继续持有 ABOVE=0",
                0, aboveRule(content));
        assertEquals("目标页未就绪时不得撤销旧 data inset",
                inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals(0, dynamicViewport.getPaddingBottom());
        assertTrue(dynamicViewport.getClipToPadding());
        assertEquals(writes, content.layoutParamWrites);
        assertNotNull("保持时应安排一次性超时复核",
                getInstallerField("sOs3HoldRecheck"));

        // 模拟真实约176ms加载窗口：未超时仍保持，就绪后立即切换并取消复核。
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                176L, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals("176ms加载窗口内仍保持 ABOVE=0", 0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        // 动态页测量就绪：单次布局应切换到 dynamic inset，ABOVE 保持 0。
        unmeasured.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutOnce(fixture);
        assertTrue("动态视口应已测量", dynamicViewport.getWidth() > 0
                && dynamicViewport.getHeight() > 0);
        assertEquals(0, aboveRule(content));
        assertEquals("切换到 dynamic 后撤销旧 data inset",
                0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertEquals("dynamic 视口获得 inset",
                inset, dynamicViewport.getPaddingBottom());
        assertFalse(dynamicViewport.getClipToPadding());
        assertNull("切换完成后应取消保持复核任务",
                getInstallerField("sOs3HoldRecheck"));
        assertEquals(0L, ((Long) getInstallerField("sOs3HoldStartedAt")).longValue());
        assertEquals("保持/切换过程不得反复写 ABOVE 约束",
                writes, content.layoutParamWrites);
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(0, aboveRule(content));
            assertEquals(0, dataViewport.getPaddingBottom());
            assertEquals(inset, dynamicViewport.getPaddingBottom());
            assertEquals(writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerStaticTargetReleasesHoldWhenReady() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout staticPage = new FrameLayout(activity);
        View collapsedTitle = new View(activity);
        staticPage.addView(collapsedTitle, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0));
        FrameLayout emptyPlaceholder = new FrameLayout(activity);
        staticPage.addView(emptyPlaceholder, new FrameLayout.LayoutParams(0, 0));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, pager.getWidth());
        assertEquals(width, collapsedTitle.getWidth());
        assertEquals(0, collapsedTitle.getHeight());
        assertEquals(0, emptyPlaceholder.getWidth());
        assertEquals(0, emptyPlaceholder.getHeight());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        // 过渡尾段 outgoing data 只剩 8px 不与胶囊相交：过渡中暂保持解锁。
        pager.scrollTo(width - 8, 0);
        layoutOnce(fixture);
        assertEquals("静态目标过渡中暂保持 ABOVE=0", 0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        // 静态页已完整布局（无纵向视口/未就绪容器）：正常回退 host.id 并撤销 inset。
        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals("静态目标就绪后应正常回退 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals("静态目标就绪后撤销旧 inset",
                0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(host.getId(), aboveRule(content));
            assertEquals(0, dataViewport.getPaddingBottom());
            assertEquals(writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerUnmeasuredTargetOverlayButtonBlocksHold() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);
        float density = root.getResources().getDisplayMetrics().density;

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout dynamicPage = new FrameLayout(activity);
        FrameLayout unmeasured = new FrameLayout(activity);
        TrackingScrollView dynamicViewport = new TrackingScrollView(activity);
        dynamicViewport.setClipToPadding(true);
        dynamicViewport.setFillViewport(true);
        addTallScrollContent(dynamicViewport, height * 3);
        unmeasured.addView(dynamicViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        dynamicPage.addView(unmeasured, new FrameLayout.LayoutParams(0, 0));
        final int[] buttonClicks = {0};
        View button = new View(activity);
        button.setOnClickListener(v -> buttonClicks[0]++);
        int buttonSize = Math.round(80f * density);
        dynamicPage.addView(button, new FrameLayout.LayoutParams(
                buttonSize, buttonSize,
                android.view.Gravity.BOTTOM
                        | android.view.Gravity.CENTER_HORIZONTAL));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dynamicPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        // scrollX=1072，dynamic 未测量但已叠放可见可点按钮；保持前必须做固定交互检查。
        pager.scrollTo(width - 8, 0);
        layoutOnce(fixture);
        layoutOnce(fixture);
        assertEquals("未测量目标叠放可点按钮时应正常回退 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals("回退后旧 data inset 应撤销",
                0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertEquals(0, dynamicViewport.getPaddingBottom());
        int capsuleTop = host.getTop() + fixture.os3Bar.getTop();
        int capsuleBottom = capsuleTop + fixture.os3Bar.getHeight();
        int centerY = topInRoot(button, root) + button.getHeight() / 2;
        assertFalse("叠放按钮中心不得落入胶囊矩形",
                centerY >= capsuleTop && centerY < capsuleBottom);
        dispatchTap(root, root.getWidth() / 2f, centerY);
        assertEquals("叠放按钮应真实点击命中", 1, buttonClicks[0]);
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerPageGapBoundaryDoesNotHoldForever() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        pager.setPageGap(12);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        View staticPage = new View(activity);
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(1092, staticPage.getLeft());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        pager.scrollTo(1092, 0);
        layoutOnce(fixture);
        assertEquals("带页距的页边界应正常回退 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(host.getId(), aboveRule(content));
            assertEquals(0, dataViewport.getPaddingBottom());
            assertEquals(writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerInvalidOldTargetDoesNotHold() {
        for (int mode = 0; mode < 2; mode++) {
            Fixture fixture = createFixture(false);
            Activity activity = fixture.activity;
            ViewGroup root = fixture.root;
            CountingContent content = (CountingContent) fixture.content;
            content.removeView(fixture.scroll);
            int width = root.getWidth();
            int height = root.getHeight();
            assertEquals(1080, width);
            assertEquals(1920, height);

            HorizontalPagerHost pager = new HorizontalPagerHost(activity);
            FrameLayout dataPage = new FrameLayout(activity);
            TrackingScrollView dataViewport = new TrackingScrollView(activity);
            dataViewport.setClipToPadding(true);
            dataViewport.setFillViewport(true);
            addTallScrollContent(dataViewport, height * 3);
            dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            FrameLayout dynamicPage = new FrameLayout(activity);
            FrameLayout unmeasured = new FrameLayout(activity);
            TrackingScrollView dynamicViewport = new TrackingScrollView(activity);
            dynamicViewport.setClipToPadding(true);
            dynamicViewport.setFillViewport(true);
            addTallScrollContent(dynamicViewport, height * 3);
            unmeasured.addView(dynamicViewport, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            dynamicPage.addView(unmeasured, new FrameLayout.LayoutParams(0, 0));
            pager.addView(dataPage, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            pager.addView(dynamicPage, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            content.addView(pager, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            layoutRoot(root);

            installAndLayout(fixture);
            reflow(fixture);
            ViewGroup host = fixture.host;
            assertEquals(0, aboveRule(content));
            assertTrue(dataViewport.getPaddingBottom() > 0);

            pager.scrollTo(width, 0);
            if (mode == 0) {
                dataPage.setAlpha(0f);
            } else {
                pager.removeView(dataPage);
                pager.scrollTo(0, 0);
            }
            layoutOnce(fixture);
            assertEquals(mode == 0
                            ? "旧页不可见时不得继续保持，应回退 ABOVE=host"
                            : "旧页脱离 pager 时不得继续保持，应回退 ABOVE=host",
                    host.getId(), aboveRule(content));
            assertEquals("新目标页应仍在屏内",
                    mode == 0 ? width : 0, dynamicPage.getLeft());
            assertEquals("新目标视口应落在 pager 视口",
                    mode == 0 ? width : 0, pager.getScrollX());
            assertEquals("无效旧目标应撤销 inset",
                    0, dataViewport.getPaddingBottom());
            assertTrue(dataViewport.getClipToPadding());
            layoutOnce(fixture);
            assertEquals(host.getId(), aboveRule(content));
            assertEquals(0, dataViewport.getPaddingBottom());

            HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
            HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
            GlassConfig.load(activity);
            LiquidGlassInstaller.applyGlassEnabled(activity);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerUnselectedWrapperOverlayButtonBlocksHold() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);
        float density = root.getResources().getDisplayMetrics().density;

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout dynamicPage = new FrameLayout(activity);
        OuterScrollWrapper wrapper = new OuterScrollWrapper(activity);
        FrameLayout.LayoutParams wrapperLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 800,
                android.view.Gravity.TOP);
        wrapperLp.topMargin = 1000;
        final int[] clicks = {0};
        View button = new View(activity);
        button.setOnClickListener(v -> clicks[0]++);
        int buttonSize = Math.round(80f * density);
        wrapper.addView(button, new FrameLayout.LayoutParams(
                buttonSize, buttonSize,
                android.view.Gravity.BOTTOM
                        | android.view.Gravity.CENTER_HORIZONTAL));
        dynamicPage.addView(wrapper, wrapperLp);
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dynamicPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(width, wrapper.getWidth());
        assertEquals(800, wrapper.getHeight());
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        // scrollX=1072：未选中的自定义窄高包装（展开底1800<胶囊底1884）内含按钮，不应被 skip 整树跳过。
        pager.scrollTo(width - 8, 0);
        layoutOnce(fixture);
        layoutOnce(fixture);
        assertEquals("未选包装内叠放按钮与胶囊相交时应回退 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertEquals(0, wrapper.getPaddingBottom());
        assertTrue(wrapper.getClipToPadding());
        int capsuleTop = host.getTop() + fixture.os3Bar.getTop();
        int capsuleBottom = capsuleTop + fixture.os3Bar.getHeight();
        int centerY = topInRoot(button, root) + button.getHeight() / 2;
        assertFalse("未选包装内按钮中心不得落入胶囊矩形",
                centerY >= capsuleTop && centerY < capsuleBottom);
        dispatchTap(root, root.getWidth() / 2f, centerY);
        assertEquals("未选包装内按钮应真实点击命中", 1, clicks[0]);
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerPermanentZeroScrollReleasesOnHoldTimeout() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout staticPage = new FrameLayout(activity);
        ScrollView permanentZeroScroll = new ScrollView(activity);
        staticPage.addView(permanentZeroScroll, new FrameLayout.LayoutParams(0, 0));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, pager.getWidth());
        assertEquals(0, permanentZeroScroll.getWidth());
        assertEquals(0, permanentZeroScroll.getHeight());
        assertEquals(View.VISIBLE, permanentZeroScroll.getVisibility());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals("永久0x0滚动容器初始进入有限保持 ABOVE=0",
                0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertNotNull("应安排一次性超时复核",
                getInstallerField("sOs3HoldRecheck"));
        assertTrue(((Long) getInstallerField("sOs3HoldStartedAt")).longValue() > 0L);

        // 不触发任何布局事件，仅推进虚拟时间超过500ms，应通过一次性复核释放。
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                600L, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals("超时复核后应回退 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertNull(getInstallerField("sOs3HoldRecheck"));
        assertEquals(0L, ((Long) getInstallerField("sOs3HoldStartedAt")).longValue());
        layoutOnce(fixture);
        assertEquals(host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());

        // 重新进入保持后卸载/复位，必须取消一次性复核任务并清零状态。
        pager.scrollTo(0, 0);
        layoutOnce(fixture);
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertNotNull("卸载前应存在待执行复核",
                getInstallerField("sOs3HoldRecheck"));
        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(activity);
        LiquidGlassInstaller.applyGlassEnabled(activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("卸载应取消保持复核任务",
                getInstallerField("sOs3HoldRecheck"));
        assertNull("卸载应清理复核宿主引用",
                getInstallerField("sOs3HoldRecheckHost"));
        assertEquals(0L, ((Long) getInstallerField("sOs3HoldStartedAt")).longValue());
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                600L, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerRightBoundaryZeroWidthSiblingIgnored() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout staticPage = new FrameLayout(activity);
        View zeroWidthSibling = new View(activity);
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(zeroWidthSibling, new FrameLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, staticPage.getLeft());
        assertEquals(width * 2, zeroWidthSibling.getLeft());
        assertEquals(0, zeroWidthSibling.getWidth());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals("右边界零宽兄弟不应延长保持，应正常回退 ABOVE=host",
                host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertNull("不应安排保持复核任务",
                getInstallerField("sOs3HoldRecheck"));
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(host.getId(), aboveRule(content));
            assertEquals(0, dataViewport.getPaddingBottom());
            assertEquals(writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerLoadingHiddenContentScrollViewKeepsStableInsetUntilReady() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout dynamicPage = new FrameLayout(activity);
        FrameLayout loadingView = new FrameLayout(activity);
        FrameLayout.LayoutParams loadingLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1296,
                android.view.Gravity.TOP);
        loadingLp.topMargin = 624;
        dynamicPage.addView(loadingView, loadingLp);
        FrameLayout contentContainer = new FrameLayout(activity);
        contentContainer.setAlpha(0f);
        TrackingScrollView dynamicViewport = new TrackingScrollView(activity);
        dynamicViewport.setClipToPadding(true);
        dynamicViewport.setFillViewport(true);
        addTallScrollContent(dynamicViewport, height * 3);
        contentContainer.addView(dynamicViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        dynamicPage.addView(contentContainer, new FrameLayout.LayoutParams(0, 0));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dynamicPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, loadingView.getWidth());
        assertEquals(1296, loadingView.getHeight());
        assertEquals(View.VISIBLE, loadingView.getVisibility());
        assertEquals(0, contentContainer.getWidth());
        assertEquals(0, contentContainer.getHeight());
        assertEquals(0f, contentContainer.getAlpha(), 0.0001f);
        assertEquals(0, dynamicViewport.getWidth());
        assertEquals(0, dynamicViewport.getHeight());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());

        // 过渡尾段：旧 data 只剩 8px，保持旧解锁。
        pager.scrollTo(width - 8, 0);
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        int writes = content.layoutParamWrites;

        // 对齐后页面仍在 loading：alpha=0 容器内真实列表视口仍 0x0，
        // 不得因中间容器隐藏而漏判未就绪，应继续保持 ABOVE=0/旧 data inset。
        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals("隐藏加载容器内0x0滚动视口应保持 ABOVE=0",
                0, aboveRule(content));
        assertEquals("加载未就绪时不得撤销旧 data inset",
                inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals(0, dynamicViewport.getPaddingBottom());
        assertTrue(dynamicViewport.getClipToPadding());
        assertEquals(writes, content.layoutParamWrites);
        assertNotNull("加载未就绪应安排一次性超时复核",
                getInstallerField("sOs3HoldRecheck"));
        assertTrue(((Long) getInstallerField("sOs3HoldStartedAt")).longValue() > 0L);
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertEquals(writes, content.layoutParamWrites);

        // 内容容器在可用1296px高度(624..1920)显示并测量真实长列表：单次布局切换目标。
        loadingView.setVisibility(View.GONE);
        contentContainer.setAlpha(1f);
        FrameLayout.LayoutParams readyLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1296,
                android.view.Gravity.TOP);
        readyLp.topMargin = 624;
        contentContainer.setLayoutParams(readyLp);
        layoutRoot(fixture.root);
        assertEquals(width, dynamicViewport.getWidth());
        assertEquals(1296, dynamicViewport.getHeight());
        assertTrue("就绪前必须已有真实列表子项",
                dynamicViewport.getChildCount() > 0);
        assertTrue("就绪前真实列表必须可向下滚动",
                dynamicViewport.canScrollVertically(1));
        layoutOnce(fixture);
        assertEquals("动态滚动视口就绪后应切到 ABOVE=0",
                0, aboveRule(content));
        assertEquals("切换到 dynamic 后撤销旧 data inset",
                0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertEquals("dynamic 滚动视口获得 inset",
                inset, dynamicViewport.getPaddingBottom());
        assertFalse(dynamicViewport.getClipToPadding());
        assertNull("切换完成后应取消保持复核任务",
                getInstallerField("sOs3HoldRecheck"));
        assertEquals(0L, ((Long) getInstallerField("sOs3HoldStartedAt")).longValue());
        assertEquals("加载保持/切换不得反复写 ABOVE 约束",
                writes, content.layoutParamWrites);
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(0, aboveRule(content));
            assertEquals(0, dataViewport.getPaddingBottom());
            assertEquals(inset, dynamicViewport.getPaddingBottom());
            assertEquals(writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerMeasuredHiddenOrHorizontalContainersDoNotHold() {
        for (int mode = 0; mode < 3; mode++) {
            Fixture fixture = createFixture(false);
            Activity activity = fixture.activity;
            ViewGroup root = fixture.root;
            CountingContent content = (CountingContent) fixture.content;
            content.removeView(fixture.scroll);
            int width = root.getWidth();
            int height = root.getHeight();
            assertEquals(1080, width);
            assertEquals(1920, height);

            HorizontalPagerHost pager = new HorizontalPagerHost(activity);
            FrameLayout dataPage = new FrameLayout(activity);
            TrackingScrollView dataViewport = new TrackingScrollView(activity);
            dataViewport.setClipToPadding(true);
            dataViewport.setFillViewport(true);
            addTallScrollContent(dataViewport, height * 3);
            dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            FrameLayout staticPage = new FrameLayout(activity);
            TrackingScrollView staticScroll = null;
            HorizontalNestedScrollWrapper horizontalWrapper = null;
            if (mode == 2) {
                horizontalWrapper = new HorizontalNestedScrollWrapper(activity);
                staticPage.addView(horizontalWrapper, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
            } else {
                staticScroll = new TrackingScrollView(activity);
                staticScroll.setClipToPadding(true);
                staticScroll.setFillViewport(true);
                addTallScrollContent(staticScroll, height * 3);
                staticPage.addView(staticScroll, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
            }
            pager.addView(dataPage, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            pager.addView(staticPage, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            content.addView(pager, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            layoutRoot(root);
            if (mode == 0) {
                assertTrue(staticScroll.getWidth() > 0 && staticScroll.getHeight() > 0);
                staticScroll.setVisibility(View.INVISIBLE);
                layoutRoot(root);
                assertEquals(View.INVISIBLE, staticScroll.getVisibility());
                assertTrue("已测量隐藏容器尺寸应保持正值",
                        staticScroll.getWidth() > 0 && staticScroll.getHeight() > 0);
            } else if (mode == 1) {
                assertTrue(staticScroll.getWidth() > 0 && staticScroll.getHeight() > 0);
                staticScroll.setTranslationX(-width);
                assertTrue("已测量容器应平移出屏但仍保持尺寸",
                        staticScroll.getTranslationX() <= -width + 0.0001f
                                && staticScroll.getWidth() > 0
                                && staticScroll.getHeight() > 0);
            } else {
                assertEquals(width, horizontalWrapper.getWidth());
                assertTrue(horizontalWrapper.getHeight() > 0);
                horizontalWrapper.setVisibility(View.INVISIBLE);
                layoutRoot(root);
                assertEquals(View.INVISIBLE, horizontalWrapper.getVisibility());
                assertTrue("已测量隐藏横向容器尺寸应保持正值",
                        horizontalWrapper.getWidth() > 0
                                && horizontalWrapper.getHeight() > 0);
                assertTrue(horizontalWrapper.canScrollHorizontally(1));
                assertFalse(horizontalWrapper.canScrollVertically(1));
            }

            installAndLayout(fixture);
            reflow(fixture);
            ViewGroup host = fixture.host;
            float density = root.getResources().getDisplayMetrics().density;
            int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
            int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
            assertEquals(0, aboveRule(content));
            assertEquals(inset, dataViewport.getPaddingBottom());

            pager.scrollTo(width, 0);
            layoutOnce(fixture);
            assertEquals(mode == 0
                            ? "已测量INVISIBLE ScrollView不得触发保持，应立即回退"
                            : (mode == 1
                            ? "已测量平移出屏ScrollView不得触发保持，应立即回退"
                            : "已测量隐藏横向嵌套滚动容器不得触发保持，应立即回退"),
                    host.getId(), aboveRule(content));
            assertEquals(0, dataViewport.getPaddingBottom());
            assertTrue(dataViewport.getClipToPadding());
            assertNull("负例不应安排保持复核",
                    getInstallerField("sOs3HoldRecheck"));
            int writes = content.layoutParamWrites;
            for (int round = 0; round < 3; round++) {
                layoutOnce(fixture);
                assertEquals(host.getId(), aboveRule(content));
                assertEquals(0, dataViewport.getPaddingBottom());
                assertEquals(writes, content.layoutParamWrites);
            }

            HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
            HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
            GlassConfig.load(activity);
            LiquidGlassInstaller.applyGlassEnabled(activity);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerGoneZeroScrollHeaderDoesNotHold() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout staticPage = new FrameLayout(activity);
        FrameLayout gameCard = new FrameLayout(activity);
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1088,
                android.view.Gravity.TOP);
        staticPage.addView(gameCard, cardLp);
        FrameLayout goneWrap = new FrameLayout(activity);
        goneWrap.setVisibility(View.GONE);
        TrackingScrollView goneZeroScroll = new TrackingScrollView(activity);
        goneWrap.addView(goneZeroScroll, new FrameLayout.LayoutParams(0, 0));
        gameCard.addView(goneWrap, new FrameLayout.LayoutParams(0, 0));
        FrameLayout invisibleWrap = new FrameLayout(activity);
        invisibleWrap.setVisibility(View.INVISIBLE);
        RefreshLikeWrapper hiddenNested = new RefreshLikeWrapper(activity);
        invisibleWrap.addView(hiddenNested, new FrameLayout.LayoutParams(0, 0));
        gameCard.addView(invisibleWrap, new FrameLayout.LayoutParams(0, 0));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, gameCard.getWidth());
        assertEquals(1088, gameCard.getHeight());
        assertEquals(View.VISIBLE, gameCard.getVisibility());
        assertEquals(View.GONE, goneWrap.getVisibility());
        assertEquals(0, goneZeroScroll.getWidth());
        assertEquals(0, goneZeroScroll.getHeight());
        assertEquals(View.INVISIBLE, invisibleWrap.getVisibility());
        assertEquals(0, hiddenNested.getWidth());
        assertEquals(0, hiddenNested.getHeight());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals("GONE/INVISIBLE 头部空占位不得误触发保持，应立即回退",
                host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertNull("不应安排保持复核",
                getInstallerField("sOs3HoldRecheck"));
        int writes = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(host.getId(), aboveRule(content));
            assertEquals(0, dataViewport.getPaddingBottom());
            assertEquals(writes, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerBottomTransientKeepsAndRecoversStableInset() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout otherPage = new FrameLayout(activity);
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(otherPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, dataViewport.getWidth());
        assertTrue("安装前视口应贴合初始 content 高度并已测量",
                dataViewport.getHeight() > 0
                        && dataViewport.getHeight() == content.getHeight());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals("OS3 解锁后视口应占满 root 高度", height, dataViewport.getHeight());

        // 模拟底部滚动/回弹时旧主视口被裁剪：pager 已对齐、旧目标仍可见但 visibleH<viewH。
        dataViewport.setTranslationY(200f);
        layoutOnce(fixture);
        int writes = content.layoutParamWrites;
        assertEquals("底部 transient 应有限保持 ABOVE=0", 0, aboveRule(content));
        assertEquals("底部 transient 不得撤销旧 inset",
                inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertNotNull("应安排一次性超时复核",
                getInstallerField("sOs3HoldRecheck"));
        assertTrue(((Long) getInstallerField("sOs3HoldStartedAt")).longValue() > 0L);
        assertEquals(writes, content.layoutParamWrites);
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertEquals(writes, content.layoutParamWrites);

        // 下一事件几何恢复：正常选中同一视口并取消保持，不进入 fallback。
        dataViewport.setTranslationY(0f);
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertNull("恢复后应取消保持复核",
                getInstallerField("sOs3HoldRecheck"));
        assertEquals(0L, ((Long) getInstallerField("sOs3HoldStartedAt")).longValue());
        assertEquals(writes, content.layoutParamWrites);

        // 若 transient 超过一次性500ms超时：回退后内容缩到1692；
        // 下一事件几何恢复时必须重新选中并解锁 ABOVE=0/恢复旧 inset。
        dataViewport.setTranslationY(200f);
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertNotNull(getInstallerField("sOs3HoldRecheck"));
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                600L, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals("超时后应回退 ABOVE=host", host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertNull(getInstallerField("sOs3HoldRecheck"));
        assertEquals(0L, ((Long) getInstallerField("sOs3HoldStartedAt")).longValue());

        // 模拟真实下一帧布局：ABOVE=host 使内容高度缩到1692；不派发全局布局回调。
        dataViewport.setTranslationY(0f);
        layoutRoot(fixture.root);
        assertEquals(host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertEquals("回退后内容应缩到 host 上沿(1692)",
                host.getTop(), content.getHeight());

        // 仅纵向滚动事件（不调用 layoutOnce/reflow、不派发 globalLayout）：
        // 现有 scrollChanged 合并重判应自动重新解锁 ABOVE=0/恢复旧 inset。
        dispatchScrollChanged(fixture);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("内容缩小后仅纵向滚动事件应重新解锁 ABOVE=0",
                0, aboveRule(content));
        assertEquals("重新解锁后恢复 inset", inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertNull(getInstallerField("sOs3HoldRecheck"));

        // 下一次帧布局（仍不派发 globalLayout）应恢复内容高度1920。
        layoutRoot(fixture.root);
        assertEquals("重新解锁后布局应恢复1920", height, content.getHeight());
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        int stableWrites = content.layoutParamWrites;
        for (int round = 0; round < 3; round++) {
            layoutOnce(fixture);
            assertEquals(0, aboveRule(content));
            assertEquals(inset, dataViewport.getPaddingBottom());
            assertEquals(stableWrites, content.layoutParamWrites);
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerLoadingWithVisibleProgressKeepsInsetUntilReady() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();
        assertEquals(1080, width);
        assertEquals(1920, height);

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout dynamicPage = new FrameLayout(activity);
        FrameLayout loadingView = new FrameLayout(activity);
        FrameLayout.LayoutParams loadingLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1296,
                android.view.Gravity.TOP);
        loadingLp.topMargin = 624;
        dynamicPage.addView(loadingView, loadingLp);
        android.widget.ProgressBar progress = new android.widget.ProgressBar(activity);
        FrameLayout.LayoutParams progressLp = new FrameLayout.LayoutParams(
                164, 164, android.view.Gravity.CENTER);
        loadingView.addView(progress, progressLp);
        FrameLayout contentContainer = new FrameLayout(activity);
        contentContainer.setVisibility(View.GONE);
        TrackingScrollView dynamicViewport = new TrackingScrollView(activity);
        dynamicViewport.setClipToPadding(true);
        dynamicViewport.setFillViewport(true);
        addTallScrollContent(dynamicViewport, height * 3);
        contentContainer.addView(dynamicViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        dynamicPage.addView(contentContainer, new FrameLayout.LayoutParams(0, 0));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(dynamicPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(View.VISIBLE, loadingView.getVisibility());
        assertEquals(View.VISIBLE, progress.getVisibility());
        assertEquals(164, progress.getWidth());
        assertEquals(164, progress.getHeight());
        assertEquals(View.GONE, contentContainer.getVisibility());
        assertEquals(0, dynamicViewport.getWidth());
        assertEquals(0, dynamicViewport.getHeight());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        pager.scrollTo(width - 8, 0);
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        int writes = content.layoutParamWrites;

        // 对齐帧：loading 容器可见指示器(GONE内容容器内0x0 ScrollView)是明确加载信号，保持旧解锁。
        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals("可见加载指示器应支持保持 ABOVE=0", 0, aboveRule(content));
        assertEquals("加载未就绪不得撤销旧 data inset",
                inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
        assertEquals(writes, content.layoutParamWrites);
        assertNotNull("应安排一次性超时复核",
                getInstallerField("sOs3HoldRecheck"));
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        loadingView.setVisibility(View.GONE);
        contentContainer.setVisibility(View.VISIBLE);
        contentContainer.setAlpha(1f);
        FrameLayout.LayoutParams readyLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1296,
                android.view.Gravity.TOP);
        readyLp.topMargin = 624;
        contentContainer.setLayoutParams(readyLp);
        layoutRoot(fixture.root);
        assertEquals(width, dynamicViewport.getWidth());
        assertEquals(1296, dynamicViewport.getHeight());
        assertTrue(dynamicViewport.getChildCount() > 0);
        assertTrue(dynamicViewport.canScrollVertically(1));
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertEquals(inset, dynamicViewport.getPaddingBottom());
        assertFalse(dynamicViewport.getClipToPadding());
        assertNull(getInstallerField("sOs3HoldRecheck"));
        assertEquals(writes, content.layoutParamWrites);
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerStaticGoneZeroWithoutLoadingSignalDoesNotHold() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout staticPage = new FrameLayout(activity);
        FrameLayout gameCard = new FrameLayout(activity);
        staticPage.addView(gameCard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1088,
                android.view.Gravity.TOP));
        FrameLayout goneWrap = new FrameLayout(activity);
        goneWrap.setVisibility(View.GONE);
        TrackingScrollView goneZeroScroll = new TrackingScrollView(activity);
        goneWrap.addView(goneZeroScroll, new FrameLayout.LayoutParams(0, 0));
        gameCard.addView(goneWrap, new FrameLayout.LayoutParams(0, 0));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, gameCard.getWidth());
        assertEquals(1088, gameCard.getHeight());
        assertEquals(View.VISIBLE, gameCard.getVisibility());
        assertEquals(View.GONE, goneWrap.getVisibility());
        assertEquals(0, goneZeroScroll.getWidth());
        assertEquals(0, goneZeroScroll.getHeight());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals("无加载信号的静态页GONE空容器应立即回退",
                host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertTrue(dataViewport.getClipToPadding());
        assertNull(getInstallerField("sOs3HoldRecheck"));
        int writes = content.layoutParamWrites;
        layoutOnce(fixture);
        assertEquals(host.getId(), aboveRule(content));
        assertEquals(writes, content.layoutParamWrites);
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3HorizontalPagerVisibleSizedScrollIgnoresGoneZeroChild() {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        CountingContent content = (CountingContent) fixture.content;
        content.removeView(fixture.scroll);
        int width = root.getWidth();
        int height = root.getHeight();

        HorizontalPagerHost pager = new HorizontalPagerHost(activity);
        FrameLayout dataPage = new FrameLayout(activity);
        TrackingScrollView dataViewport = new TrackingScrollView(activity);
        dataViewport.setClipToPadding(true);
        dataViewport.setFillViewport(true);
        addTallScrollContent(dataViewport, height * 3);
        dataPage.addView(dataViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout staticPage = new FrameLayout(activity);
        TrackingScrollView visibleViewport = new TrackingScrollView(activity);
        staticPage.addView(visibleViewport, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 400,
                android.view.Gravity.TOP));
        FrameLayout gameCard = new FrameLayout(activity);
        visibleViewport.addView(gameCard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1088));
        View cardContent = new View(activity);
        gameCard.addView(cardContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1088));
        android.widget.ProgressBar progress = new android.widget.ProgressBar(activity);
        gameCard.addView(progress, new FrameLayout.LayoutParams(164, 164));
        FrameLayout goneWrap = new FrameLayout(activity);
        goneWrap.setVisibility(View.GONE);
        TrackingScrollView hiddenZeroScroll = new TrackingScrollView(activity);
        goneWrap.addView(hiddenZeroScroll, new FrameLayout.LayoutParams(0, 0));
        gameCard.addView(goneWrap, new FrameLayout.LayoutParams(0, 0));
        pager.addView(dataPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        assertEquals(width, visibleViewport.getWidth());
        assertEquals(400, visibleViewport.getHeight());
        assertEquals(width, gameCard.getWidth());
        assertEquals(1088, gameCard.getHeight());
        assertEquals(width, cardContent.getWidth());
        assertEquals(1088, cardContent.getHeight());
        assertEquals(View.VISIBLE, progress.getVisibility());
        assertEquals(164, progress.getWidth());
        assertEquals(164, progress.getHeight());
        assertEquals(View.GONE, goneWrap.getVisibility());
        assertEquals(0, hiddenZeroScroll.getWidth());
        assertEquals(0, hiddenZeroScroll.getHeight());

        installAndLayout(fixture);
        reflow(fixture);
        ViewGroup host = fixture.host;
        float density = root.getResources().getDisplayMetrics().density;
        int capsule = Math.round(Os3FloatingMetrics.BAR_HEIGHT_DP * density);
        int inset = capsule + host.getPaddingBottom() - content.getPaddingBottom();
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());

        pager.scrollTo(width, 0);
        layoutOnce(fixture);
        assertEquals("可见有尺寸滚动视口内GONE空占位不应触发保持",
                host.getId(), aboveRule(content));
        assertEquals(0, dataViewport.getPaddingBottom());
        assertNull(getInstallerField("sOs3HoldRecheck"));
        int writes = content.layoutParamWrites;
        layoutOnce(fixture);
        assertEquals(host.getId(), aboveRule(content));
        assertEquals(writes, content.layoutParamWrites);

        // 回到数据页应恢复正常选择与补偿，不被隐藏子容器干扰。
        pager.scrollTo(0, 0);
        layoutOnce(fixture);
        assertEquals(0, aboveRule(content));
        assertEquals(inset, dataViewport.getPaddingBottom());
        assertFalse(dataViewport.getClipToPadding());
    }

    // ==================== OS3 胶囊内真实取样与基础模糊 ====================

    @Test
    public void os3BackdropGeometryCoversCapsuleAcrossTranslationBand() {
        float[] densities = {1f, 1.5f, 2f, 3f};
        for (float density : densities) {
            int width = 480;
            int height = 64;
            int slack = Os3BackdropGeometry.maxTranslationPx(density);
            float baseLeft = 300.5f;
            float baseTop = 1692.25f;
            int[] rect = Os3BackdropGeometry.captureRect(
                    baseLeft, baseTop, width, height, density);
            int rootWidth = rect[2] - rect[0];
            int rootHeight = rect[3] - rect[1];
            int bitmapWidth = Os3BackdropGeometry.sampleWidth(rootWidth);
            int bitmapHeight = Os3BackdropGeometry.sampleHeight(rootHeight);
            float scaleX = bitmapWidth / (float) rootWidth;
            float scaleY = bitmapHeight / (float) rootHeight;
            assertTrue(bitmapWidth > 0 && bitmapHeight > 0);
            int radius = Os3BackdropGeometry.blurRadiusPx(density);
            assertTrue(radius >= 1);
            float supportRoot = 3f * radius / Os3BackdropGeometry.SAMPLE_SCALE;
            assertTrue("模糊余量应覆盖三遍模糊核支撑",
                    Os3BackdropGeometry.padPx(density) > supportRoot);
            for (float tx : new float[]{-slack, 0f, slack}) {
                assertTrue("取样矩形应覆盖牵引后胶囊左缘",
                        rect[0] <= baseLeft + tx);
                assertTrue("取样矩形应覆盖牵引后胶囊右缘",
                        rect[2] >= baseLeft + tx + width);
                assertTrue("取样矩形应覆盖胶囊顶边", rect[1] <= baseTop);
                assertTrue("取样矩形应覆盖胶囊底边",
                        rect[3] >= baseTop + height);
                assertTrue("牵引极值左缘仍保留核支撑余量",
                        baseLeft + tx - rect[0] >= supportRoot);
                assertTrue("牵引极值右缘仍保留核支撑余量",
                        rect[2] - (baseLeft + tx + width) >= supportRoot);
                assertTrue("胶囊顶缘仍保留核支撑余量",
                        baseTop - rect[1] >= supportRoot);
                assertTrue("胶囊底缘仍保留核支撑余量",
                        rect[3] - (baseTop + height) >= supportRoot);
                float translate = Os3BackdropGeometry.drawTranslateX(
                        rect[0], baseLeft, tx);
                assertTrue("牵引后映射左上仍在取样位图内",
                        -translate * scaleX >= -1f);
                assertTrue("牵引后映射右下仍在取样位图内",
                        (-translate + width) * scaleX <= bitmapWidth + 1f);
                assertTrue(Os3BackdropGeometry.blurAllowed(tx, 0f, density));
            }
            assertTrue(Os3BackdropGeometry.drawTranslateY(
                    rect[1], baseTop, 0f) <= 0f);
            assertTrue(scaleY > 0f);
        }
        assertFalse(Os3BackdropGeometry.blurAllowed(100f, 0f, 2f));
        assertFalse(Os3BackdropGeometry.blurAllowed(0f, -100f, 2f));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropCaptureAlignsCapsuleRectWithContentCoordinates() throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        int red = Color.rgb(240, 20, 20);
        int blue = Color.rgb(20, 40, 240);
        SplitColorView pattern = new SplitColorView(
                activity, root.getWidth() / 2, red, blue);
        replaceWithPatternScroll(fixture, pattern,
                Math.max(4000, root.getHeight() * 4));
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        assertNotNull(bar);
        drawBarBitmap(bar);
        assertTrue("安全穿底生效时应生成模糊帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));

        float density = root.getResources().getDisplayMetrics().density;
        float baseLeft = rootX(bar, root) - bar.getTranslationX();
        float baseTop = rootY(bar, root) - bar.getTranslationY();
        int[] expected = Os3BackdropGeometry.captureRect(
                baseLeft, baseTop, bar.getWidth(), bar.getHeight(), density);
        assertEquals(expected[0], getOs3Int(bar, "mCaptureLeft"));
        assertEquals(expected[1], getOs3Int(bar, "mCaptureTop"));
        assertEquals(baseLeft, getOs3FloatField(bar, "mCaptureBaseLeft"), 0.01f);
        assertEquals(baseTop, getOs3FloatField(bar, "mCaptureBaseTop"), 0.01f);
        Bitmap frame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(frame);
        assertEquals(Os3BackdropGeometry.sampleWidth(expected[2] - expected[0]),
                frame.getWidth());
        assertEquals(Os3BackdropGeometry.sampleHeight(expected[3] - expected[1]),
                frame.getHeight());

        float scaleX = getOs3FloatField(bar, "mCaptureScaleX");
        float scaleY = getOs3FloatField(bar, "mCaptureScaleY");
        float barLeftRoot = rootX(bar, root);
        float barTopRoot = rootY(bar, root);
        int leftX = Math.round((barLeftRoot + bar.getWidth() * 0.2f
                - expected[0]) * scaleX);
        int rightX = Math.round((barLeftRoot + bar.getWidth() * 0.8f
                - expected[0]) * scaleX);
        int midY = Math.round((barTopRoot + bar.getHeight() * 0.5f
                - expected[1]) * scaleY);
        assertEquals("取样左半应按 root 坐标对齐内容红色", red,
                frame.getPixel(leftX, midY));
        assertEquals("取样右半应按 root 坐标对齐内容蓝色", blue,
                frame.getPixel(rightX, midY));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropDrawAlignsWithWholeBarTranslation() throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        int red = Color.rgb(240, 20, 20);
        int blue = Color.rgb(20, 40, 240);
        SplitColorView pattern = new SplitColorView(
                activity, root.getWidth() / 2, red, blue);
        replaceWithPatternScroll(fixture, pattern,
                Math.max(4000, root.getHeight() * 4));
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawBarBitmap(bar);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));

        float density = root.getResources().getDisplayMetrics().density;
        int maxShift = Os3BackdropGeometry.maxTranslationPx(density);
        assertTrue(maxShift > 0);
        int sampleLocalX = bar.getWidth() / 2
                - Math.max(1, Math.round(maxShift * 0.6f));
        int sampleLocalY = Math.round(10f * density);

        bar.setTranslationX(0f);
        Bitmap rest = drawRootBitmap(root);
        int restX = Math.round(rootX(bar, root) + sampleLocalX);
        int restY = Math.round(rootY(bar, root) + sampleLocalY);
        int restPixel = rest.getPixel(restX, restY);
        assertTrue("胶囊居中时中心左侧应取到红色内容: "
                        + Integer.toHexString(restPixel),
                Color.red(restPixel) > Color.blue(restPixel) + 4);

        bar.setTranslationX(maxShift);
        Bitmap shifted = drawRootBitmap(root);
        int shiftedX = Math.round(rootX(bar, root) + sampleLocalX);
        int shiftedY = Math.round(rootY(bar, root) + sampleLocalY);
        int shiftedPixel = shifted.getPixel(shiftedX, shiftedY);
        assertTrue("整栏牵引后同一局部位置应对齐偏移后的蓝色内容: "
                        + Integer.toHexString(shiftedPixel),
                Color.blue(shiftedPixel) > Color.red(shiftedPixel) + 4);
        bar.setTranslationX(0f);
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropSamplesOnlyContentAndExcludesGlassLayers() throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        int contentColor = Color.rgb(0, 200, 80);
        View solid = new View(activity);
        solid.setBackgroundColor(contentColor);
        replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));

        FrameLayout tips = new FrameLayout(activity);
        tips.setId(FakeIdResourcesShadow.ID_TIPS);
        tips.setBackgroundColor(Color.rgb(255, 0, 255));
        root.addView(tips, new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        float density = root.getResources().getDisplayMetrics().density;
        int midSize = Math.round(48f * density);
        View midTab = new FixedSizeView(activity, midSize, midSize);
        midTab.setId(FakeIdResourcesShadow.ID_MID_TAB);
        midTab.setBackgroundColor(Color.rgb(255, 0, 0));
        root.addView(midTab, new RelativeLayout.LayoutParams(midSize, midSize));

        View video = new View(activity);
        video.setId(FakeIdResourcesShadow.ID_VIDEO_FULL);
        video.setBackgroundColor(Color.rgb(255, 255, 0));
        root.addView(video, new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);

        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        assertSame("视频浮层应保留在宿主之上", root, video.getParent());
        assertSame("提示层应挂入宿主", fixture.host, tips.getParent());
        assertNotNull("发布键应完成挂载", midTab.getParent());
        drawBarBitmap(bar);
        assertTrue("安全穿底生效时应生成模糊帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap frame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(frame);
        int contentPixels = 0;
        for (int y = 0; y < frame.getHeight(); y++) {
            for (int x = 0; x < frame.getWidth(); x++) {
                int pixel = frame.getPixel(x, y);
                assertTrue("取样不得混入胶囊/发布键/提示层/视频浮层/自身反馈: "
                                + Integer.toHexString(pixel),
                        Color.red(pixel) < 20);
                if (Color.green(pixel) >= 150) {
                    contentPixels++;
                }
            }
        }
        assertTrue("真实内容应进入取样", contentPixels > 0);
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropRevokesFrameAndFallsBackToSolidOnFailure() throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        FrameLayout content = fixture.content;
        content.removeView(fixture.scroll);
        View staticPage = new View(activity);
        staticPage.setBackgroundColor(Color.rgb(0, 180, 90));
        content.addView(staticPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        int sampleX = barBackgroundSampleX(bar);
        int sampleY = barBackgroundSampleY(bar);
        int container = Os3FloatingColors.resolve(activity).getContainerColor();
        Bitmap staticBitmap = drawBarBitmap(bar);
        assertFalse("静态页安全穿底未生效不得保留模糊帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        assertEquals("静态页应保持实色 container",
                container, staticBitmap.getPixel(sampleX, sampleY));

        View solid = new View(activity);
        solid.setBackgroundColor(Color.rgb(0, 200, 80));
        content.removeView(staticPage);
        TrackingScrollView scroll = new TrackingScrollView(activity);
        scroll.setClipToPadding(true);
        scroll.setFillViewport(true);
        scroll.addView(solid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(4000, root.getHeight() * 4)));
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        drawBarBitmap(bar);
        assertTrue("切到列表页应重新取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        int activePixel = drawBarBitmap(bar).getPixel(sampleX, sampleY);
        assertTrue("启用取样后应呈现内容模糊而非纯实色: "
                        + Integer.toHexString(activePixel),
                container != activePixel);

        View staticAgain = new View(activity);
        staticAgain.setBackgroundColor(Color.rgb(200, 150, 40));
        content.removeView(scroll);
        content.addView(staticAgain, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        assertFalse("页面切换后必须立即撤销旧模糊帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        assertEquals("页面切换后不得残留旧内容帧",
                container, drawBarBitmap(bar).getPixel(sampleX, sampleY));

        content.removeView(staticAgain);
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        drawBarBitmap(bar);
        assertTrue("返回列表页应恢复取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));

        content.setVisibility(View.GONE);
        layoutOnce(fixture);
        assertFalse("内容源不可见时立即撤销模糊帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        assertEquals("源失效应退回实色",
                container, drawBarBitmap(bar).getPixel(sampleX, sampleY));

        content.setVisibility(View.VISIBLE);
        reflow(fixture);
        drawBarBitmap(bar);
        assertTrue("源恢复后重新取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));

        View throwing = new ThrowingView(activity);
        content.addView(throwing, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        reflow(fixture);
        Bitmap failedCapture = drawBarBitmap(bar);
        assertFalse("取样失败必须撤销模糊帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        assertEquals("取样失败应退回实色",
                container, failedCapture.getPixel(sampleX, sampleY));

        int requestsBefore = getOs3Int(bar, "mBackdropRequestCount");
        content.removeView(throwing);
        dispatchPreDraw(fixture);
        assertTrue("源恢复变化应触发独立重采请求",
                getOs3Int(bar, "mBackdropRequestCount") > requestsBefore);
        assertTrue("VTO 预绘制回调应同步标脏栏", bar.isDirty());
        assertFalse("源恢复事件应先撤销失效帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap recovered = drawBarBitmap(bar);
        assertTrue("取样失败后源变化应自动恢复取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        int recoveredPixel = recovered.getPixel(sampleX, sampleY);
        assertTrue("自动恢复后应重新呈现内容模糊而非实色",
                container != recoveredPixel);
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropBlursInsideCapsuleFollowsScrollAndKeepsOutsideSharp()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        float density = root.getResources().getDisplayMetrics().density;
        int band = Math.max(24, Math.round(40f * density));
        StripePatternView stripes = new StripePatternView(activity, band);
        TrackingScrollView scroll = replaceWithPatternScroll(fixture, stripes,
                Math.max(4000, root.getHeight() * 4));
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        assertTrue(bar.getHeight() > 0);
        float barTopRoot = rootY(bar, root);
        int capsuleCenterY = Math.round(barTopRoot + bar.getHeight() / 2f);
        int contentTop = 0;
        int k = (int) Math.ceil((capsuleCenterY - contentTop) / (double) band);
        int alignScroll = k * band - (capsuleCenterY - contentTop);
        if (alignScroll < 0) {
            alignScroll += band;
        }
        scroll.scrollTo(0, alignScroll);
        dispatchScrollChanged(fixture);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse("内容滚动事件应立即使旧帧失效",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap aligned = drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));

        View tab1 = bar.tabViewAt(1);
        int insideX = Math.round(rootX(bar, root)
                + tab1.getLeft() + Math.max(1, tab1.getWidth() / 4));
        int outsideX = 1;
        int span = Math.max(12, Math.round(12f * density));
        int insideIntermediate = countIntermediate(
                aligned, insideX, capsuleCenterY - span, capsuleCenterY + span);
        int outsideIntermediate = countIntermediate(
                aligned, outsideX, capsuleCenterY - span, capsuleCenterY + span);
        assertTrue("胶囊内条纹应被模糊为渐变过渡: inside=" + insideIntermediate
                        + " outside=" + outsideIntermediate,
                insideIntermediate >= outsideIntermediate + 3
                        && insideIntermediate >= 3);
        assertTrue("胶囊外条纹应保持清晰锐利: outside=" + outsideIntermediate,
                outsideIntermediate <= 2);

        int sampleX = insideX;
        int sampleY = capsuleCenterY - band / 2;
        int before = aligned.getPixel(sampleX, sampleY);
        int prevScroll = scroll.getScrollY();
        scroll.scrollTo(0, prevScroll + band);
        dispatchScrollChanged(fixture);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse("滚动后不得保留旧模糊帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap moved = drawRootBitmap(root);
        assertTrue("重绘后应按新内容重新取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        int after = moved.getPixel(sampleX, sampleY);
        assertTrue("内容移动后胶囊内颜色应随条纹反转: before="
                        + Integer.toHexString(before) + " after="
                        + Integer.toHexString(after),
                Math.abs(luminance(before) - luminance(after)) >= 40);
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void os3BackdropReleasedOnUninstall() throws Exception {
        Fixture fixture = createFixture(false);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawBarBitmap(bar);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap frame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(frame);
        assertNotNull(getOs3Field(bar, "mBackdropSource"));
        assertNotNull(getOs3Field(bar, "mBackdropRoot"));
        assertNotNull(getOs3Field(bar, "mBackdropCanvas"));

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(fixture.root);
        assertNull(getInstallerField("sSnapshot"));
        assertNull("卸载应释放取样位图", getOs3Field(bar, "mBackdropBitmap"));
        assertNull("卸载应释放取样画布", getOs3Field(bar, "mBackdropCanvas"));
        assertNull("卸载应释放内容源引用", getOs3Field(bar, "mBackdropSource"));
        assertNull("卸载应释放根引用", getOs3Field(bar, "mBackdropRoot"));
        assertNull("卸载应释放排除层引用", getOs3Field(bar, "mBackdropExcluded"));
        assertTrue(frame.isRecycled());
        assertFalse("卸载后不得保留有效帧", getOs3Boolean(bar, "mBackdropFrameValid"));
        assertFalse(getOs3Boolean(bar, "mBackdropDirty"));
        assertNull(getOs3Field(bar, "mBlurPixels"));
        assertNull(getOs3Field(bar, "mBlurTemp"));
        dispatchScrollChanged(fixture);
        dispatchPreDraw(fixture);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("卸载后回调不得重新绑源",
                getOs3Field(bar, "mBackdropSource"));
        assertNull(getOs3Field(bar, "mBackdropBitmap"));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void os3BackdropReleasedOnDestroy() throws Exception {
        Fixture fixture = createFixture(false);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawBarBitmap(bar);
        Bitmap frame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(frame);
        fixture.controller.pause().stop().destroy();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(fixture.activity.isDestroyed());
        invokePrivate("discardDestroyedSnapshot", new Class<?>[0]);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(getOs3Field(bar, "mBackdropBitmap"));
        assertNull(getOs3Field(bar, "mBackdropSource"));
        assertNull(getOs3Field(bar, "mBackdropRoot"));
        assertTrue(frame.isRecycled());
        assertFalse(getOs3Boolean(bar, "mBackdropFrameValid"));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void os3BackdropReleasedOnModeSwitch() throws Exception {
        Fixture fixture = createFixture(false);
        installAndLayout(fixture);
        ViewGroup oldHost = fixture.host;
        Os3FloatingBar oldBar = fixture.os3Bar;
        drawBarBitmap(oldBar);
        Bitmap frame = (Bitmap) getOs3Field(oldBar, "mBackdropBitmap");
        assertNotNull(frame);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_OS3_FLOATING_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassStyle(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(fixture.root);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        layoutRoot(fixture.root);
        ViewGroup newHost = findHost(fixture.root);
        assertNotNull("切到经典 MIUIX 应挂载新宿主", newHost);
        assertNotSame(oldHost, newHost);
        assertNull(oldHost.getParent());
        assertNull(getOs3Field(oldBar, "mBackdropBitmap"));
        assertNull(getOs3Field(oldBar, "mBackdropCanvas"));
        assertNull(getOs3Field(oldBar, "mBackdropSource"));
        assertNull(getOs3Field(oldBar, "mBackdropRoot"));
        assertTrue(frame.isRecycled());
        assertFalse(getOs3Boolean(oldBar, "mBackdropFrameValid"));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropRefreshesOnStaticImageReplaceWithoutLayout()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        int colorA = Color.rgb(30, 90, 220);
        int colorB = Color.rgb(230, 120, 30);
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        image.setImageDrawable(new BitmapDrawable(activity.getResources(),
                solidBitmap(8, 8, colorA)));
        replaceWithPatternScroll(fixture, image,
                Math.max(4000, root.getHeight() * 4));
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap initial = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(initial);
        assertEquals(colorA, initial.getPixel(initial.getWidth() / 2,
                initial.getHeight() / 2));
        assertFalse("绘制后源应已清理 dirty", fixture.content.isDirty());

        int requestsBefore = getOs3Int(bar, "mBackdropRequestCount");
        image.setImageDrawable(new BitmapDrawable(activity.getResources(),
                solidBitmap(8, 8, colorB)));
        assertTrue("固定尺寸换图应只标记源内容 dirty",
                fixture.content.isDirty());
        dispatchPreDraw(fixture);
        assertTrue("仅源内容变化应触发合帧更新",
                getOs3Int(bar, "mBackdropRequestCount") > requestsBefore);
        assertTrue("首帧 VTO 预绘制应同步标脏栏显示列表", bar.isDirty());
        assertFalse("合帧更新应撤销旧帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        drawRootBitmap(root);
        assertTrue("合帧后重绘应恢复新帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap replaced = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(replaced);
        assertEquals(colorB, replaced.getPixel(replaced.getWidth() / 2,
                replaced.getHeight() / 2));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropRefreshesOnSameSizePageSwitchWithoutLayout()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        int colorA = Color.rgb(200, 40, 40);
        int colorB = Color.rgb(40, 80, 220);
        int tall = Math.max(4000, root.getHeight() * 4);
        FrameLayout pages = new FrameLayout(activity);
        View pageA = new View(activity);
        pageA.setBackgroundColor(colorA);
        View pageB = new View(activity);
        pageB.setBackgroundColor(colorB);
        pageB.setVisibility(View.INVISIBLE);
        pages.addView(pageA, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pages.addView(pageB, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        TrackingScrollView scroll = replaceWithPatternScroll(fixture, pages, tall);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap first = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertEquals(colorA, first.getPixel(first.getWidth() / 2,
                first.getHeight() / 2));

        int requestsBefore = getOs3Int(bar, "mBackdropRequestCount");
        pageA.setVisibility(View.INVISIBLE);
        pageB.setVisibility(View.VISIBLE);
        assertTrue("同尺寸切页应只标记源内容 dirty",
                fixture.content.isDirty());
        assertTrue("预绘制回调应放行当帧绘制", dispatchPreDraw(fixture));
        assertTrue("同尺寸切页应触发合帧更新",
                getOs3Int(bar, "mBackdropRequestCount") > requestsBefore);
        assertTrue("首帧 VTO 预绘制应同步标脏栏显示列表", bar.isDirty());
        assertFalse(getOs3Boolean(bar, "mBackdropFrameValid"));
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap second = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertEquals(colorB, second.getPixel(second.getWidth() / 2,
                second.getHeight() / 2));
        assertEquals("同尺寸切页不应改变内容几何", tall, pages.getHeight());
        assertEquals(0, scroll.getScrollY());
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropIdleAndCapsuleSelfRedrawDoNotResample()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        View solid = new View(activity);
        solid.setBackgroundColor(Color.rgb(40, 170, 90));
        replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        int captures = getOs3Int(bar, "mBackdropCaptureCount");
        int requests = getOs3Int(bar, "mBackdropRequestCount");
        assertFalse("空闲栏不应处于待重绘状态", bar.isDirty());

        for (int i = 0; i < 3; i++) {
            bar.invalidate();
            dispatchPreDraw(fixture);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(
                    200L, java.util.concurrent.TimeUnit.MILLISECONDS);
            drawRootBitmap(root);
            assertFalse("胶囊自刷新后不应残留待重绘状态", bar.isDirty());
        }
        assertEquals("胶囊自身重绘/空闲不得触发重采样", captures,
                getOs3Int(bar, "mBackdropCaptureCount"));
        assertEquals("胶囊自身重绘/空闲不得产生重采请求", requests,
                getOs3Int(bar, "mBackdropRequestCount"));
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));

        for (int i = 0; i < 3; i++) {
            dispatchPreDraw(fixture);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse("空闲预绘制不得标脏栏", bar.isDirty());
        }
        assertEquals("重复空闲帧不得循环采样", captures,
                getOs3Int(bar, "mBackdropCaptureCount"));
        assertEquals(requests, getOs3Int(bar, "mBackdropRequestCount"));
        assertFalse(getOs3Boolean(bar, "mBackdropDirty"));
        assertFalse(bar.isDirty());
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropSamplesHardwareBitmapContentAndRecoversAfterReplace()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        int colorA = Color.rgb(20, 180, 90);
        int colorB = Color.rgb(220, 60, 30);
        Bitmap hwA = createHardwareBitmap(colorA);
        Bitmap hwB = createHardwareBitmap(colorB);
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        image.setImageDrawable(new BitmapDrawable(activity.getResources(), hwA));
        replaceWithPatternScroll(fixture, image,
                Math.max(4000, root.getHeight() * 4));
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawBarBitmap(bar);
        assertTrue("HARDWARE 位图内容应成功取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap first = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(first);
        assertEquals(colorA, first.getPixel(first.getWidth() / 2,
                first.getHeight() / 2));

        int requestsBefore = getOs3Int(bar, "mBackdropRequestCount");
        image.setImageDrawable(new BitmapDrawable(activity.getResources(), hwB));
        assertTrue("替换 HARDWARE 图应标记源内容 dirty",
                fixture.content.isDirty());
        dispatchPreDraw(fixture);
        assertTrue("替换 HARDWARE 图应触发合帧更新",
                getOs3Int(bar, "mBackdropRequestCount") > requestsBefore);
        assertTrue("首帧 VTO 预绘制应同步标脏栏显示列表", bar.isDirty());
        assertFalse(getOs3Boolean(bar, "mBackdropFrameValid"));
        drawBarBitmap(bar);
        assertTrue("替换 HARDWARE 图后应自动恢复取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap second = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(second);
        assertEquals(colorB, second.getPixel(second.getWidth() / 2,
                second.getHeight() / 2));
        hwA.recycle();
        hwB.recycle();
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropExcludesNestedVideoWithoutMutatingHostVisibility()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        float density = root.getResources().getDisplayMetrics().density;
        int green = Color.rgb(0, 200, 80);
        View solid = new View(activity);
        solid.setBackgroundColor(green);
        replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));
        int bandHeight = Math.max(40, Math.round(32f * density));
        NestedVisibilityVideo video = new NestedVisibilityVideo(activity);
        video.setId(FakeIdResourcesShadow.ID_VIDEO_FULL);
        video.setBackgroundColor(Color.rgb(255, 255, 0));
        FrameLayout.LayoutParams videoLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                bandHeight,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        videoLp.bottomMargin = Math.round(30f * density);
        fixture.content.addView(video, videoLp);
        layoutRoot(root);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        assertSame("嵌套视频应位于内容源内", fixture.content, video.getParent());
        assertEquals(View.VISIBLE, video.getVisibility());
        int visibilityChanges = video.visibilityChanges;
        drawBarBitmap(bar);
        drawBarBitmap(bar);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap frame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(frame);
        assertEquals("取样不得修改嵌套视频可见性",
                View.VISIBLE, video.getVisibility());
        assertEquals("取样不得触发宿主可见性回调",
                visibilityChanges, video.visibilityChanges);
        int greenPixels = 0;
        for (int y = 0; y < frame.getHeight(); y++) {
            for (int x = 0; x < frame.getWidth(); x++) {
                int pixel = frame.getPixel(x, y);
                assertTrue("排除视频后取样不得混入黄色: "
                                + Integer.toHexString(pixel),
                        Color.red(pixel) < 20);
                if (Color.alpha(pixel) == 255 && Color.green(pixel) == 200) {
                    greenPixels++;
                }
            }
        }
        assertTrue("排除视频区域外仍应保留真实内容取样", greenPixels > 0);
        int videoCenterX = Math.round(rootX(video, root)
                + video.getWidth() / 2f);
        int videoCenterY = Math.round(rootY(video, root)
                + video.getHeight() / 2f);
        int[] hole = framePointForRoot(bar, videoCenterX, videoCenterY);
        assertEquals("视频区域应以相邻内容替代而非留下空洞",
                green, frame.getPixel(hole[0], hole[1]));
        int sampleX = barBackgroundSampleX(bar);
        int sampleY = Math.round(videoCenterY - rootY(bar, root));
        int container = Os3FloatingColors.resolve(activity).getContainerColor();
        Bitmap rendered = drawBarBitmap(bar);
        assertTrue("替代内容应参与模糊渲染而非退回实色孔洞",
                container != rendered.getPixel(sampleX, sampleY));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropReusesBitmapAndBlurBuffersAcrossScroll()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        View solid = new View(activity);
        solid.setBackgroundColor(Color.rgb(50, 170, 100));
        TrackingScrollView scroll = replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap firstFrame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        int[] firstPixels = (int[]) getOs3Field(bar, "mBlurPixels");
        int[] firstTemp = (int[]) getOs3Field(bar, "mBlurTemp");
        assertNotNull(firstFrame);
        assertNotNull(firstPixels);
        assertNotNull(firstTemp);
        assertTrue(firstPixels.length >= firstFrame.getWidth()
                * firstFrame.getHeight());
        assertTrue(firstTemp.length >= firstFrame.getWidth()
                * firstFrame.getHeight());
        int captures = getOs3Int(bar, "mBackdropCaptureCount");

        for (int i = 1; i <= 3; i++) {
            scroll.scrollTo(0, scroll.getScrollY() + 24);
            dispatchScrollChanged(fixture);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse(getOs3Boolean(bar, "mBackdropFrameValid"));
            drawRootBitmap(root);
            assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
            assertEquals("每次滚动应只重采一帧", captures + i,
                    getOs3Int(bar, "mBackdropCaptureCount"));
            assertSame("滚动取样应复用位图",
                    firstFrame, getOs3Field(bar, "mBackdropBitmap"));
            assertSame("滚动模糊应复用像素缓冲",
                    firstPixels, getOs3Field(bar, "mBlurPixels"));
            assertSame("滚动模糊应复用临时缓冲",
                    firstTemp, getOs3Field(bar, "mBlurTemp"));
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void os3BackdropDetachCallbackDoesNotRebindAndReattachRecovers()
            throws Exception {
        Fixture fixture = createFixture(false);
        fixture.content.setBackgroundColor(Color.rgb(20, 190, 100));
        ViewGroup root = fixture.root;
        ViewTreeObserver rootObserver = root.getViewTreeObserver();
        int listenersBefore = onPreDrawListenerCount(rootObserver);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        ViewGroup host = fixture.host;
        assertTrue("安装应注册预绘制观察者",
                onPreDrawListenerCount(rootObserver) > listenersBefore);
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap firstFrame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(firstFrame);
        int hostIndex = root.indexOfChild(host);
        assertTrue(hostIndex >= 0);

        root.removeView(host);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(host.getParent());
        assertNull("detach应释放取样位图", getOs3Field(bar, "mBackdropBitmap"));
        assertNull("detach应释放内容源引用", getOs3Field(bar, "mBackdropSource"));
        assertNull("detach应释放根引用", getOs3Field(bar, "mBackdropRoot"));
        assertNull("detach应释放取样画布", getOs3Field(bar, "mBackdropCanvas"));
        assertNull("detach应注销预绘制观察者",
                getOs3Field(bar, "mBackdropListenerObserver"));
        assertEquals("detach后原 observer 不应残留预绘制监听",
                listenersBefore, onPreDrawListenerCount(rootObserver));
        assertTrue(firstFrame.isRecycled());
        assertFalse(getOs3Boolean(bar, "mBackdropFrameValid"));

        dispatchScrollChanged(fixture);
        dispatchPreDraw(fixture);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("脱离后的残留回调不得重新绑源",
                getOs3Field(bar, "mBackdropSource"));
        assertNull(getOs3Field(bar, "mBackdropRoot"));
        assertNull(getOs3Field(bar, "mBackdropBitmap"));
        assertFalse(getOs3Boolean(bar, "mBackdropFrameValid"));

        root.addView(host, hostIndex);
        assertTrue("重挂应恢复预绘制观察者",
                onPreDrawListenerCount(rootObserver) > listenersBefore);
        layoutRoot(root);
        root.getViewTreeObserver().dispatchOnGlobalLayout();
        layoutRoot(root);
        drawRootBitmap(root);
        assertTrue("重挂后应恢复取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap secondFrame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertNotNull(secondFrame);
        assertNotSame("重挂应重新分配位图", firstFrame, secondFrame);
        assertNotNull(getOs3Field(bar, "mBackdropSource"));
        assertNotNull(getOs3Field(bar, "mBackdropRoot"));
        assertNotNull(getOs3Field(bar, "mBackdropCanvas"));

        int requestsBefore = getOs3Int(bar, "mBackdropRequestCount");
        int newColor = Color.rgb(230, 70, 40);
        fixture.content.setBackgroundColor(newColor);
        dispatchPreDraw(fixture);
        assertTrue("观察者重挂后源变化应触发新请求",
                getOs3Int(bar, "mBackdropRequestCount") > requestsBefore);
        assertTrue("观察者重挂后预绘制应同步标脏栏", bar.isDirty());
        drawBarBitmap(bar);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap thirdFrame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        assertEquals("重挂后的观察者应驱动首帧重采",
                newColor, thirdFrame.getPixel(
                        thirdFrame.getWidth() / 2, thirdFrame.getHeight() / 2));

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(root);
        assertNull(getInstallerField("sSnapshot"));
        assertNull(getOs3Field(bar, "mBackdropSource"));
        assertNull(getOs3Field(bar, "mBlurPixels"));
        assertNull(getOs3Field(bar, "mBlurTemp"));
        dispatchScrollChanged(fixture);
        dispatchPreDraw(fixture);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("卸载后回调不得重新绑源",
                getOs3Field(bar, "mBackdropSource"));
        assertNull(getOs3Field(bar, "mBackdropBitmap"));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropSourceAlphaChangeRevokesSameFrameAndRecovers()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        View solid = new View(activity);
        solid.setBackgroundColor(Color.rgb(40, 170, 90));
        replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        int captures = getOs3Int(bar, "mBackdropCaptureCount");
        int requests = getOs3Int(bar, "mBackdropRequestCount");
        int sampleX = barBackgroundSampleX(bar);
        int sampleY = barBackgroundSampleY(bar);
        int container = Os3FloatingColors.resolve(activity).getContainerColor();
        assertTrue(container != drawBarBitmap(bar).getPixel(sampleX, sampleY));

        fixture.content.setAlpha(0f);
        dispatchPreDraw(fixture);
        assertTrue("alpha=0 源变化应同步标脏栏", bar.isDirty());
        assertFalse(getOs3Boolean(bar, "mBackdropFrameValid"));
        assertEquals("alpha=0 当帧应撤回实色",
                container, drawBarBitmap(bar).getPixel(sampleX, sampleY));
        assertEquals("alpha=0 不应额外请求采样", requests,
                getOs3Int(bar, "mBackdropRequestCount"));
        assertEquals("alpha=0 不应额外采样", captures,
                getOs3Int(bar, "mBackdropCaptureCount"));

        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNotNull("alpha=0 全局布局不得解绑内容源",
                getOs3Field(bar, "mBackdropSource"));
        assertNotNull("alpha=0 全局布局不得移除源观察者",
                getOs3Field(bar, "mBackdropListenerObserver"));
        assertNotNull(getOs3Field(bar, "mBackdropCanvas"));
        dispatchPreDraw(fixture);
        assertFalse(getOs3Boolean(bar, "mBackdropFrameValid"));
        assertEquals("alpha=0 全局布局后仍为实色",
                container, drawBarBitmap(bar).getPixel(sampleX, sampleY));

        fixture.content.setAlpha(1f);
        dispatchPreDraw(fixture);
        assertTrue("仅恢复 alpha 后预绘制应同步标脏栏", bar.isDirty());
        Bitmap restored = drawBarBitmap(bar);
        assertTrue("仅恢复 alpha 后首帧应重新取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        assertTrue("alpha 恢复应重新呈现内容模糊",
                container != restored.getPixel(sampleX, sampleY));
        assertTrue(getOs3Int(bar, "mBackdropRequestCount") > requests);

        fixture.content.setAlpha(0.5f);
        dispatchPreDraw(fixture);
        assertTrue("alpha 变化应同步标脏栏", bar.isDirty());
        drawBarBitmap(bar);
        assertTrue("部分 alpha 应重新取样",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap partial = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        int alpha = Color.alpha(partial.getPixel(
                partial.getWidth() / 2, partial.getHeight() / 2));
        assertTrue("捕获应遵循源 alpha: " + alpha,
                alpha > 0 && alpha < 255);
        fixture.content.setAlpha(1f);
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropSkipsHardwareBitmapShaderAndTiledDrawable()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        float density = root.getResources().getDisplayMetrics().density;
        int green = Color.rgb(0, 200, 80);
        View solid = new View(activity);
        solid.setBackgroundColor(green);
        replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));
        int bandHeight = Math.max(40, Math.round(28f * density));
        Bitmap hwYellow = createHardwareBitmap(
                8, 8, Color.rgb(255, 255, 0));
        Bitmap hwBlue = createHardwareBitmap(
                8, 8, Color.rgb(30, 60, 255));
        ImageView tiled = new ImageView(activity);
        tiled.setScaleType(ImageView.ScaleType.FIT_XY);
        tiled.setImageDrawable(tiledDrawable(activity, hwYellow));
        FrameLayout.LayoutParams tiledLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, bandHeight,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        tiledLp.bottomMargin = Math.round(48f * density);
        fixture.content.addView(tiled, tiledLp);
        ShaderRectView shaderView = new ShaderRectView(activity, hwBlue);
        FrameLayout.LayoutParams shaderLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, bandHeight,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        shaderLp.bottomMargin = Math.round(18f * density);
        fixture.content.addView(shaderView, shaderLp);
        ComposeShaderRectView composeView = new ComposeShaderRectView(
                activity, hwBlue, hwYellow);
        FrameLayout.LayoutParams composeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, bandHeight,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        composeLp.bottomMargin = Math.round(18f * density);
        fixture.content.addView(composeView, composeLp);
        layoutRoot(root);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawBarBitmap(bar);
        assertTrue("HARDWARE shader 不得导致整帧退回",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap frame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        int greenPixels = 0;
        for (int y = 0; y < frame.getHeight(); y++) {
            for (int x = 0; x < frame.getWidth(); x++) {
                int pixel = frame.getPixel(x, y);
                assertTrue("跳过 HARDWARE shader 后不得混入着色: "
                                + Integer.toHexString(pixel),
                        Color.red(pixel) < 20 && Color.blue(pixel) < 120);
                if (Color.alpha(pixel) == 255 && Color.green(pixel) == 200) {
                    greenPixels++;
                }
            }
        }
        assertTrue("跳过 shader 绘制应保留其余真实内容", greenPixels > 0);

        Bitmap swCyan = solidBitmap(8, 8, Color.rgb(0, 220, 240));
        tiled.setImageDrawable(tiledDrawable(activity, swCyan));
        shaderView.setPlainColor(Color.rgb(240, 20, 20));
        assertTrue(fixture.content.isDirty());
        dispatchPreDraw(fixture);
        assertTrue("软件着色替换应同步标脏栏", bar.isDirty());
        drawBarBitmap(bar);
        assertTrue("替换软件内容后应恢复有效帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap updated = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        boolean hasRed = false;
        boolean hasCyan = false;
        for (int y = 0; y < updated.getHeight(); y++) {
            for (int x = 0; x < updated.getWidth(); x++) {
                int pixel = updated.getPixel(x, y);
                if (Color.red(pixel) > 120
                        && Color.red(pixel) > Color.green(pixel) + 30) {
                    hasRed = true;
                }
                if (Color.blue(pixel) > 120
                        && Color.green(pixel) > 100
                        && Color.red(pixel) < 80) {
                    hasCyan = true;
                }
            }
        }
        assertTrue("替换后软件纯色/平铺内容应恢复绘制",
                hasRed && hasCyan);
        hwYellow.recycle();
        hwBlue.recycle();
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropDrawsSoftwareTiledAndBitmapShaderNormally()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        float density = root.getResources().getDisplayMetrics().density;
        View solid = new View(activity);
        solid.setBackgroundColor(Color.rgb(0, 200, 80));
        replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));
        int bandHeight = Math.max(40, Math.round(28f * density));
        Bitmap swYellow = solidBitmap(8, 8, Color.rgb(255, 220, 0));
        Bitmap swBlue = solidBitmap(8, 8, Color.rgb(0, 80, 255));
        ImageView tiled = new ImageView(activity);
        tiled.setScaleType(ImageView.ScaleType.FIT_XY);
        tiled.setImageDrawable(tiledDrawable(activity, swYellow));
        FrameLayout.LayoutParams tiledLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, bandHeight,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        tiledLp.bottomMargin = Math.round(48f * density);
        fixture.content.addView(tiled, tiledLp);
        ShaderRectView shaderView = new ShaderRectView(activity, swBlue);
        FrameLayout.LayoutParams shaderLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, bandHeight,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        shaderLp.bottomMargin = Math.round(18f * density);
        fixture.content.addView(shaderView, shaderLp);
        layoutRoot(root);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawBarBitmap(bar);
        assertTrue("软件 BitmapShader 正常绘制不得整帧失败",
                getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap frame = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        boolean hasYellow = false;
        boolean hasBlue = false;
        for (int y = 0; y < frame.getHeight(); y++) {
            for (int x = 0; x < frame.getWidth(); x++) {
                int pixel = frame.getPixel(x, y);
                if (Color.red(pixel) > 170 && Color.green(pixel) > 150
                        && Color.blue(pixel) < 80) {
                    hasYellow = true;
                }
                if (Color.blue(pixel) > 150 && Color.red(pixel) < 80) {
                    hasBlue = true;
                }
            }
        }
        assertTrue("软件平铺 BitmapDrawable 应正常显示", hasYellow);
        assertTrue("软件 BitmapShader 应正常显示", hasBlue);
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropHardwareCopyRespectsSizeAndTotalBudget()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        View solid = new View(activity);
        solid.setBackgroundColor(Color.rgb(0, 200, 80));
        replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));
        HardwareDrawView drawView = new HardwareDrawView(activity);
        fixture.content.addView(drawView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawBarBitmap(bar);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Object canvas = getOs3Field(bar, "mBackdropCanvas");
        assertNotNull(canvas);
        Canvas backdropCanvas = (Canvas) canvas;

        Bitmap oversized = createHardwareBitmap(800, 800, Color.rgb(255, 0, 0));
        drawView.setBitmaps(java.util.Arrays.asList(oversized));
        fixture.content.invalidate();
        dispatchPreDraw(fixture);
        drawBarBitmap(bar);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        assertEquals("超过单图上限应跳过复制", 0L,
                longField(backdropCanvas, "mCacheBytes"));
        assertEquals("超过单图上限不应分配副本", 0L,
                longField(backdropCanvas, "mCopyCount"));

        Bitmap a = createHardwareBitmap(600, 600, Color.rgb(220, 40, 40));
        Bitmap b = createHardwareBitmap(600, 600, Color.rgb(40, 80, 220));
        Bitmap c = createHardwareBitmap(600, 600, Color.rgb(40, 200, 80));
        drawView.setBitmaps(java.util.Arrays.asList(a, b, c));
        fixture.content.invalidate();
        dispatchPreDraw(fixture);
        drawBarBitmap(bar);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        long bytes = longField(backdropCanvas, "mCacheBytes");
        assertTrue("缓存总字节应受预算约束: " + bytes,
                bytes > 0L && bytes <= 4L * 1024L * 1024L);
        Object copies = objectField(backdropCanvas, "mHardwareCopies");
        Object order = objectField(backdropCanvas, "mCacheOrder");
        assertTrue(copies instanceof java.util.Map
                && ((java.util.Map<?, ?>) copies).size() <= 2);
        assertTrue(order instanceof List
                && ((List<?>) order).size() <= 2);
        long copyCount = longField(backdropCanvas, "mCopyCount");
        assertTrue("4MiB预算下三张同序图最多复制两张: " + copyCount,
                copyCount > 0L && copyCount <= 2L);
        for (int round = 0; round < 3; round++) {
            fixture.content.invalidate();
            dispatchPreDraw(fixture);
            drawBarBitmap(bar);
            assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
            assertEquals("多轮同序采样不得重复分配副本",
                    copyCount, longField(backdropCanvas, "mCopyCount"));
            assertEquals("多轮同序采样缓存字节应稳定",
                    bytes, longField(backdropCanvas, "mCacheBytes"));
            assertTrue(((java.util.Map<?, ?>) copies).size() <= 2);
        }
        oversized.recycle();
        a.recycle();
        b.recycle();
        c.recycle();
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void os3BackdropSourceDetachUnregistersOriginalObserver()
            throws Exception {
        Fixture fixture = createFixture(false);
        ViewGroup root = fixture.root;
        ViewTreeObserver rootObserver = root.getViewTreeObserver();
        int listenersBefore = onPreDrawListenerCount(rootObserver);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        assertTrue("安装应注册源变化 PreDrawListener",
                onPreDrawListenerCount(rootObserver) > listenersBefore);

        View content = fixture.content;
        root.removeView(content);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        ViewTreeObserver detachedObserver = content.getViewTreeObserver();
        assertNotSame(rootObserver, detachedObserver);

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        GlassConfig.load(fixture.activity);
        LiquidGlassInstaller.applyGlassEnabled(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(root);
        assertNull(getInstallerField("sSnapshot"));
        assertEquals("源先脱窗时卸载必须从原注册 observer 注销",
                listenersBefore, onPreDrawListenerCount(rootObserver));
        assertEquals("不得向源的新 observer 误注册",
                0, onPreDrawListenerCount(detachedObserver));
        assertNull(getOs3Field(bar, "mBackdropListenerObserver"));
        assertNull(getOs3Field(bar, "mBackdropListenerSource"));
        assertNull(getOs3Field(bar, "mBackdropSource"));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropVideoExclusionTracksTransformAndKeepsUnderlyingContent()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        float density = root.getResources().getDisplayMetrics().density;
        int green = Color.rgb(0, 200, 80);
        View solid = new View(activity);
        solid.setBackgroundColor(green);
        replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));
        int videoWidth = Math.round(160f * density);
        int videoHeight = Math.max(40, Math.round(24f * density));
        NestedVisibilityVideo video = new NestedVisibilityVideo(activity);
        video.setId(FakeIdResourcesShadow.ID_VIDEO_FULL);
        video.setBackgroundColor(Color.rgb(255, 255, 0));
        FrameLayout videoContainer = new FrameLayout(activity);
        videoContainer.addView(video, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                videoWidth, videoHeight,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Math.round(30f * density);
        fixture.content.addView(videoContainer, lp);
        layoutRoot(root);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        assertTrue("视频应位于嵌套祖先内", isDescendantOfView(video, videoContainer));

        videoContainer.setScaleX(1.2f);
        videoContainer.setScaleY(1.2f);
        videoContainer.setTranslationX(Math.round(80f * density));
        videoContainer.setTranslationY(-Math.round(6f * density));
        video.setScaleX(1.4f);
        video.setScaleY(1.4f);
        video.setTranslationX(Math.round(30f * density));
        dispatchPreDraw(fixture);
        assertTrue(bar.isDirty());
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap transformed = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        int greenPixels = 0;
        for (int y = 0; y < transformed.getHeight(); y++) {
            for (int x = 0; x < transformed.getWidth(); x++) {
                int pixel = transformed.getPixel(x, y);
                assertTrue("嵌套祖先与自身缩放/平移后视频仍须排除并越过源边缘安全裁切: "
                                + Integer.toHexString(pixel),
                        Color.red(pixel) < 20);
                if (Color.alpha(pixel) == 255 && Color.green(pixel) == 200) {
                    greenPixels++;
                }
            }
        }
        assertTrue("嵌套变换后其余内容应保留", greenPixels > 0);

        videoContainer.setTranslationX(0f);
        videoContainer.setTranslationY(0f);
        videoContainer.setScaleX(0.5f);
        videoContainer.setScaleY(0.5f);
        video.setScaleX(1f);
        video.setScaleY(1f);
        video.setTranslationX(0f);
        dispatchPreDraw(fixture);
        assertTrue(bar.isDirty());
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        Bitmap shrunk = (Bitmap) getOs3Field(bar, "mBackdropBitmap");
        int originalLeft = Math.round(rootX(videoContainer, root));
        int centerY = Math.round(rootY(videoContainer, root)
                + videoContainer.getHeight() / 2f);
        int probeRootX = originalLeft + Math.round(4f * density);
        int[] probe = framePointForRoot(bar, probeRootX, centerY);
        assertEquals("祖先缩小时不得误删视频实际区域外的下方内容",
                green, shrunk.getPixel(probe[0], probe[1]));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropIgnoresUnrelatedWindowScroll() throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        float density = root.getResources().getDisplayMetrics().density;
        View solid = new View(activity);
        solid.setBackgroundColor(Color.rgb(40, 170, 90));
        replaceWithPatternScroll(fixture, solid,
                Math.max(4000, root.getHeight() * 4));
        TrackingScrollView extra = new TrackingScrollView(activity);
        extra.setFillViewport(true);
        extra.addView(new View(activity), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(2000, root.getHeight() * 3)));
        int extraSize = Math.round(60f * density);
        root.addView(extra, new RelativeLayout.LayoutParams(extraSize, extraSize));
        layoutRoot(root);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        assertTrue("无关滚动容器需可滚动", extra.canScrollVertically(1));
        int captures = getOs3Int(bar, "mBackdropCaptureCount");
        int requests = getOs3Int(bar, "mBackdropRequestCount");

        extra.scrollTo(0, Math.max(10, Math.round(20f * density)));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        dispatchScrollChanged(fixture);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(extra.getScrollY() > 0);
        assertEquals("无关滚动不得触发重采请求", requests,
                getOs3Int(bar, "mBackdropRequestCount"));
        assertEquals("无关滚动不得触发重采样", captures,
                getOs3Int(bar, "mBackdropCaptureCount"));
        assertTrue("无关滚动不得撤销现有帧",
                getOs3Boolean(bar, "mBackdropFrameValid"));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    public void os3BackdropRefreshesOnRecyclerViewLikeScrollViaPreDraw()
            throws Exception {
        Fixture fixture = createFixture(false);
        Activity activity = fixture.activity;
        ViewGroup root = fixture.root;
        float density = root.getResources().getDisplayMetrics().density;
        int band = Math.max(24, Math.round(40f * density));
        StripePatternView stripes = new StripePatternView(activity, band);
        int tall = Math.max(4000, root.getHeight() * 4);
        RecyclerLikeView recycler = new RecyclerLikeView(activity, stripes, tall);
        fixture.content.removeView(fixture.scroll);
        fixture.content.addView(recycler, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(root);
        installAndLayout(fixture);
        Os3FloatingBar bar = fixture.os3Bar;
        Bitmap initial = drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        assertTrue("模拟 RecyclerView 滚动容器需可纵向滚动",
                recycler.canScrollVertically(1));
        assertEquals("初始不得使用 View.scrollY", 0, recycler.getScrollY());
        int captures = getOs3Int(bar, "mBackdropCaptureCount");
        int requests = getOs3Int(bar, "mBackdropRequestCount");

        View tab1 = bar.tabViewAt(1);
        int sampleX = Math.round(rootX(bar, root)
                + tab1.getLeft() + Math.max(1, tab1.getWidth() / 4));
        int sampleY = Math.round(rootY(bar, root) + bar.getHeight() / 2f);
        int beforeLum = luminance(initial.getPixel(sampleX, sampleY));

        assertTrue("RecyclerView 式滚动应移动内容",
                recycler.scrollByOffset(band));
        assertEquals("RecyclerView 式滚动不改 View.scrollY",
                0, recycler.getScrollY());
        assertTrue("滚动后源内容应处于 dirty",
                fixture.content.isDirty());
        dispatchPreDraw(fixture);
        assertTrue("预绘制应捕获滚动产生的源变化",
                getOs3Int(bar, "mBackdropRequestCount") > requests);
        assertTrue("预绘制应同步标脏栏", bar.isDirty());
        Bitmap after = drawRootBitmap(root);
        assertTrue(getOs3Boolean(bar, "mBackdropFrameValid"));
        assertEquals("首帧应只重采一次", captures + 1,
                getOs3Int(bar, "mBackdropCaptureCount"));
        int afterLum = luminance(after.getPixel(sampleX, sampleY));
        assertTrue("RecyclerView 式滚动后胶囊内画面应随之变化: "
                        + beforeLum + " -> " + afterLum,
                Math.abs(beforeLum - afterLum) >= 40);
    }

    private static Bitmap solidBitmap(int width, int height, int color) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        return bitmap;
    }

    private static Bitmap createHardwareBitmap(int color) {
        return createHardwareBitmap(8, 8, color);
    }

    private static Bitmap createHardwareBitmap(int width, int height, int color) {
        Bitmap software = solidBitmap(width, height, color);
        Bitmap hardware = null;
        try {
            hardware = software.copy(Bitmap.Config.HARDWARE, false);
        } catch (Throwable ignored) {
        }
        if (hardware == null || hardware.getConfig() != Bitmap.Config.HARDWARE) {
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                software.compress(Bitmap.CompressFormat.PNG, 100, out);
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inPreferredConfig = Bitmap.Config.HARDWARE;
                options.inScaled = false;
                hardware = BitmapFactory.decodeByteArray(
                        out.toByteArray(), 0, out.size(), options);
            } catch (Throwable ignored) {
            }
        }
        software.recycle();
        assertNotNull("测试需创建真实 HARDWARE 位图", hardware);
        assertEquals("测试需使用真实 HARDWARE 位图",
                Bitmap.Config.HARDWARE, hardware.getConfig());
        return hardware;
    }

    private static BitmapDrawable tiledDrawable(Activity activity, Bitmap bitmap) {
        BitmapDrawable drawable = new BitmapDrawable(
                activity.getResources(), bitmap);
        drawable.setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        return drawable;
    }

    private static int[] framePointForRoot(
            Os3FloatingBar bar, float rootX, float rootY) throws Exception {
        int left = getOs3Int(bar, "mCaptureLeft");
        int top = getOs3Int(bar, "mCaptureTop");
        float scaleX = getOs3FloatField(bar, "mCaptureScaleX");
        float scaleY = getOs3FloatField(bar, "mCaptureScaleY");
        return new int[]{
                Math.round((rootX - left) * scaleX),
                Math.round((rootY - top) * scaleY)
        };
    }

    private static int onPreDrawListenerCount(ViewTreeObserver observer)
            throws Exception {
        Object listeners = getField(
                ViewTreeObserver.class, observer, "mOnPreDrawListeners");
        if (listeners == null) {
            return 0;
        }
        Object data = getField(listeners.getClass(), listeners, "mData");
        if (data == null && listeners.getClass().getName().contains("CopyOnWrite")) {
            Method method = listeners.getClass().getDeclaredMethod("getArray");
            method.setAccessible(true);
            data = method.invoke(listeners);
        }
        return data instanceof List ? ((List<?>) data).size() : 0;
    }

    private static boolean isDescendantOfView(View view, View ancestor) {
        ViewParent parent = view == null ? null : view.getParent();
        while (parent instanceof View) {
            if (parent == ancestor) {
                return true;
            }
            parent = ((View) parent).getParent();
        }
        return false;
    }

    private static Object objectField(Object target, String name)
            throws Exception {
        return getField(target.getClass(), target, name);
    }

    private static long longField(Object target, String name)
            throws Exception {
        return ((Long) objectField(target, name)).longValue();
    }

    private static boolean getOs3Boolean(Os3FloatingBar bar, String name) throws Exception {
        return ((Boolean) getOs3Field(bar, name)).booleanValue();
    }

    private static int getOs3Int(Os3FloatingBar bar, String name) throws Exception {
        return ((Integer) getOs3Field(bar, name)).intValue();
    }

    private static Bitmap drawBarBitmap(Os3FloatingBar bar) {
        int width = Math.max(1, bar.getWidth());
        int height = Math.max(1, bar.getHeight());
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.TRANSPARENT);
        bar.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static Bitmap drawRootBitmap(ViewGroup root) {
        int width = Math.max(1, root.getWidth());
        int height = Math.max(1, root.getHeight());
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.TRANSPARENT);
        root.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static float rootX(View view, View root) {
        float x = 0f;
        View current = view;
        while (current != null && current != root) {
            x += current.getLeft() + current.getTranslationX();
            ViewParent parent = current.getParent();
            if (!(parent instanceof View)) {
                break;
            }
            View parentView = (View) parent;
            x -= parentView.getScrollX();
            current = parentView;
        }
        return x;
    }

    private static float rootY(View view, View root) {
        float y = 0f;
        View current = view;
        while (current != null && current != root) {
            y += current.getTop() + current.getTranslationY();
            ViewParent parent = current.getParent();
            if (!(parent instanceof View)) {
                break;
            }
            View parentView = (View) parent;
            y -= parentView.getScrollY();
            current = parentView;
        }
        return y;
    }

    private static TrackingScrollView replaceWithPatternScroll(
            Fixture fixture, View tallChild, int tallHeight) {
        FrameLayout content = fixture.content;
        content.removeView(fixture.scroll);
        TrackingScrollView scroll = new TrackingScrollView(fixture.activity);
        scroll.setClipToPadding(true);
        scroll.setFillViewport(true);
        scroll.addView(tallChild, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, tallHeight));
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layoutRoot(fixture.root);
        return scroll;
    }

    private static int barBackgroundSampleX(Os3FloatingBar bar) {
        View tab = bar.tabViewAt(1);
        return tab.getLeft() + Math.max(1, tab.getWidth() / 4);
    }

    private static int barBackgroundSampleY(Os3FloatingBar bar) {
        float density = bar.getResources().getDisplayMetrics().density;
        return Math.round(10f * density);
    }

    private static int luminance(int color) {
        return Math.round(0.299f * Color.red(color)
                + 0.587f * Color.green(color)
                + 0.114f * Color.blue(color));
    }

    private static int countIntermediate(Bitmap bitmap, int x, int y0, int y1) {
        int top = Math.max(0, y0);
        int bottom = Math.min(bitmap.getHeight() - 1, y1);
        if (x < 0 || x >= bitmap.getWidth() || bottom <= top) {
            return 0;
        }
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int y = top; y <= bottom; y++) {
            int lum = luminance(bitmap.getPixel(x, y));
            if (lum < min) {
                min = lum;
            }
            if (lum > max) {
                max = lum;
            }
        }
        int range = max - min;
        if (range <= 0) {
            return 0;
        }
        int low = min + Math.round(range * 0.15f);
        int high = max - Math.round(range * 0.15f);
        int count = 0;
        for (int y = top; y <= bottom; y++) {
            int lum = luminance(bitmap.getPixel(x, y));
            if (lum > low && lum < high) {
                count++;
            }
        }
        return count;
    }

    private static final class SplitColorView extends View {
        private final int mSplitX;
        private final int mLeftColor;
        private final int mRightColor;
        private final Paint mPaint = new Paint();

        SplitColorView(Context context, int splitX, int leftColor, int rightColor) {
            super(context);
            mSplitX = splitX;
            mLeftColor = leftColor;
            mRightColor = rightColor;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int width = getWidth();
            int height = getHeight();
            int split = Math.max(0, Math.min(mSplitX, width));
            mPaint.setColor(mLeftColor);
            canvas.drawRect(0, 0, split, height, mPaint);
            mPaint.setColor(mRightColor);
            canvas.drawRect(split, 0, width, height, mPaint);
        }
    }

    private static final class StripePatternView extends View {
        private final int mBandHeight;
        private final Paint mPaint = new Paint();

        StripePatternView(Context context, int bandHeight) {
            super(context);
            mBandHeight = Math.max(1, bandHeight);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int width = getWidth();
            int height = getHeight();
            int index = 0;
            for (int top = 0; top < height; top += mBandHeight) {
                int bottom = Math.min(height, top + mBandHeight);
                mPaint.setColor((index & 1) == 0 ? Color.BLACK : Color.WHITE);
                canvas.drawRect(0, top, width, bottom, mPaint);
                index++;
            }
        }
    }

    private static final class FixedSizeView extends View {
        private final int mWidth;
        private final int mHeight;

        FixedSizeView(Context context, int width, int height) {
            super(context);
            mWidth = width;
            mHeight = height;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(mWidth, mHeight);
        }
    }

    private static final class HardwareDrawView extends View {
        private final Paint mPaint = new Paint();
        private List<Bitmap> mBitmaps = new ArrayList<>();

        HardwareDrawView(Context context) {
            super(context);
        }

        void setBitmaps(List<Bitmap> bitmaps) {
            mBitmaps = bitmaps;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            for (Bitmap bitmap : mBitmaps) {
                if (bitmap == null || bitmap.isRecycled()) {
                    continue;
                }
                canvas.drawBitmap(bitmap, 0f, 0f, mPaint);
            }
        }
    }

    private static final class ShaderRectView extends View {
        private final Paint mPaint = new Paint();

        ShaderRectView(Context context, Bitmap bitmap) {
            super(context);
            mPaint.setShader(new BitmapShader(
                    bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        }

        void setPlainColor(int color) {
            mPaint.setShader(null);
            mPaint.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawRect(0f, 0f, getWidth(), getHeight(), mPaint);
        }
    }

    private static final class RecyclerLikeView extends ViewGroup {
        private final View mContent;
        private final int mContentHeight;
        private int mOffset;

        RecyclerLikeView(Context context, View content, int contentHeight) {
            super(context);
            mContent = content;
            mContentHeight = Math.max(1, contentHeight);
            addView(content);
        }

        boolean scrollByOffset(int dy) {
            int max = Math.max(0, mContentHeight - Math.max(0, getHeight()));
            int next = Math.max(0, Math.min(max, mOffset + dy));
            if (next == mOffset) {
                return false;
            }
            mOffset = next;
            mContent.layout(0, -mOffset, getWidth(), -mOffset + mContentHeight);
            invalidate();
            return true;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            int height = MeasureSpec.getSize(heightMeasureSpec);
            setMeasuredDimension(
                    resolveSize(width, widthMeasureSpec),
                    resolveSize(height, heightMeasureSpec));
            mContent.measure(
                    MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(mContentHeight, MeasureSpec.EXACTLY));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            mContent.layout(0, -mOffset, getWidth(), -mOffset + mContentHeight);
        }

        @Override
        public boolean canScrollVertically(int direction) {
            int max = Math.max(0, mContentHeight - Math.max(0, getHeight()));
            if (direction > 0) {
                return mOffset < max;
            }
            if (direction < 0) {
                return mOffset > 0;
            }
            return false;
        }

        @Override
        public int computeVerticalScrollOffset() {
            return mOffset;
        }

        @Override
        public int computeVerticalScrollRange() {
            return mContentHeight;
        }

        @Override
        public int computeVerticalScrollExtent() {
            return Math.max(0, getHeight());
        }
    }

    private static final class ComposeShaderRectView extends View {
        private final Paint mPaint = new Paint();

        ComposeShaderRectView(Context context, Bitmap first, Bitmap second) {
            super(context);
            mPaint.setShader(new ComposeShader(
                    new BitmapShader(first, Shader.TileMode.REPEAT,
                            Shader.TileMode.REPEAT),
                    new BitmapShader(second, Shader.TileMode.REPEAT,
                            Shader.TileMode.REPEAT),
                    PorterDuff.Mode.SRC_OVER));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawRect(0f, 0f, getWidth(), getHeight(), mPaint);
        }
    }

    private static final class NestedVisibilityVideo extends View {
        int visibilityChanges;

        NestedVisibilityVideo(Context context) {
            super(context);
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            visibilityChanges++;
        }
    }

    private static final class ThrowingView extends View {
        ThrowingView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            throw new IllegalStateException("injected backdrop draw failure");
        }
    }

    // ==================== 夹具与工具 ====================

    private static final class Fixture {
        ActivityController<Activity> controller;
        Activity activity;
        RelativeLayout root;
        FrameLayout content;
        TrackingScrollView scroll;
        RadioGroup bar;
        ViewGroup host;
        Os3FloatingBar os3Bar;
        final java.util.concurrent.atomic.AtomicInteger clicks =
                new java.util.concurrent.atomic.AtomicInteger();
    }

    private static final class CountingContent extends FrameLayout {
        int layoutParamWrites;

        CountingContent(Context context) {
            super(context);
        }

        @Override
        public void setLayoutParams(ViewGroup.LayoutParams params) {
            layoutParamWrites++;
            super.setLayoutParams(params);
        }
    }

    private static void addTallScrollContent(ScrollView scroll, int contentHeight) {
        LinearLayout list = new LinearLayout(scroll.getContext());
        list.setOrientation(LinearLayout.VERTICAL);
        View item = new View(scroll.getContext());
        list.addView(item, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, contentHeight));
        scroll.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static final class TrackingScrollView extends ScrollView {
        private final List<Integer> actions = new ArrayList<>();

        TrackingScrollView(Context context) {
            super(context);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            actions.add(ev.getActionMasked());
            return super.dispatchTouchEvent(ev);
        }

        boolean actionSeen(int action) {
            return actions.contains(action);
        }
    }

    private static final class RefreshLikeWrapper extends FrameLayout {
        RefreshLikeWrapper(Context context) {
            super(context);
        }

        public boolean onStartNestedScroll(View child, View target, int axes) {
            return false;
        }

        public void onNestedPreScroll(View target, int dx, int dy, int[] consumed) {
        }
    }

    private static final class OuterScrollWrapper extends FrameLayout {
        OuterScrollWrapper(Context context) {
            super(context);
        }

        @Override
        public boolean canScrollVertically(int direction) {
            return direction != 0;
        }
    }

    /**
     * 单元测试类路径不含 AndroidX RecyclerView；用同样声明嵌套滚动回调且仅横向可滚的
     * 已测量隐藏容器覆盖横向 RecyclerView 命中潜在纵向容器判定的等价路径。
     */
    private static final class HorizontalNestedScrollWrapper extends FrameLayout {
        HorizontalNestedScrollWrapper(Context context) {
            super(context);
        }

        public boolean onStartNestedScroll(View child, View target, int axes) {
            return false;
        }

        public void onNestedPreScroll(View target, int dx, int dy, int[] consumed) {
        }

        @Override
        public boolean canScrollHorizontally(int direction) {
            return direction != 0;
        }

        @Override
        public boolean canScrollVertically(int direction) {
            return false;
        }
    }

    private static final class NarrowHorizontalHost extends FrameLayout {
        NarrowHorizontalHost(Context context) {
            super(context);
        }

        @Override
        public boolean canScrollHorizontally(int direction) {
            return true;
        }
    }

    private static final class HorizontalPagerHost extends FrameLayout {
        private int mPageGap;

        HorizontalPagerHost(Context context) {
            super(context);
        }

        void setPageGap(int gap) {
            mPageGap = Math.max(0, gap);
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int cursor = getPaddingLeft();
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child == null || child.getVisibility() == View.GONE) {
                    continue;
                }
                int childWidth = child.getMeasuredWidth();
                int childHeight = child.getMeasuredHeight();
                child.layout(cursor, getPaddingTop(),
                        cursor + childWidth, getPaddingTop() + childHeight);
                cursor += childWidth + mPageGap;
            }
        }

        @Override
        public boolean canScrollHorizontally(int direction) {
            return getChildCount() > 1 && getWidth() > 0;
        }
    }

    /**
     * 模拟我的页 HBConsecutiveScrollerLayout：非标准滚动类，仅实现纵向滚动能力，
     * 并像 ConsecutiveScrollerLayout 一样把 paddingBottom 计入可滚动范围。
     */
    private static final class MeConsecutiveLayout extends LinearLayout {
        MeConsecutiveLayout(Context context) {
            super(context);
            setOrientation(VERTICAL);
        }

        int getScrollRange() {
            int contentHeight = getPaddingTop() + getPaddingBottom();
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == View.VISIBLE) {
                    contentHeight += child.getHeight();
                }
            }
            return Math.max(0, contentHeight - getHeight());
        }

        @Override
        public boolean canScrollVertically(int direction) {
            if (direction > 0) {
                return getScrollY() < getScrollRange();
            }
            if (direction < 0) {
                return getScrollY() > 0;
            }
            return false;
        }
    }

    private static final class FailOnOs3RuleContent extends FrameLayout {
        private boolean failOnce;
        private boolean triggered;
        private int triggeredAbove;
        private int triggeredScrollPadding;
        private boolean triggeredScrollClipToPadding = true;

        FailOnOs3RuleContent(Context context, boolean failOnce) {
            super(context);
            this.failOnce = failOnce;
        }

        boolean wasTriggered() {
            return triggered;
        }

        int triggeredAboveRule() {
            return triggeredAbove;
        }

        int triggeredScrollPadding() {
            return triggeredScrollPadding;
        }

        boolean triggeredScrollClipToPadding() {
            return triggeredScrollClipToPadding;
        }

        @Override
        public void setLayoutParams(ViewGroup.LayoutParams params) {
            if (failOnce && params instanceof RelativeLayout.LayoutParams) {
                int above = ((RelativeLayout.LayoutParams) params)
                        .getRules()[RelativeLayout.ABOVE];
                if (above != FakeIdResourcesShadow.ID_BAR) {
                    failOnce = false;
                    triggered = true;
                    triggeredAbove = above;
                    if (getChildCount() > 0 && getChildAt(0) instanceof ScrollView) {
                        ScrollView child = (ScrollView) getChildAt(0);
                        triggeredScrollPadding = child.getPaddingBottom();
                        triggeredScrollClipToPadding = child.getClipToPadding();
                    }
                    throw new IllegalStateException(
                            "injected content constraint failure after OS3 inset");
                }
            }
            super.setLayoutParams(params);
        }
    }

    private Fixture createFixture(boolean failContentConstraint) {
        ActivityController<Activity> controller =
                Robolectric.buildActivity(Activity.class).setup();
        controllers.add(controller);
        Activity activity = controller.get();

        RelativeLayout root = new RelativeLayout(activity);
        root.setId(FakeIdResourcesShadow.ID_ROOT);

        FrameLayout content = failContentConstraint
                ? new FailOnOs3RuleContent(activity, true)
                : new CountingContent(activity);
        content.setId(FakeIdResourcesShadow.ID_CONTENT);

        TrackingScrollView scroll = new TrackingScrollView(activity);
        scroll.setClipToPadding(true);
        scroll.setFillViewport(true);
        Fixture fixture = new Fixture();
        fixture.controller = controller;
        fixture.activity = activity;
        fixture.root = root;
        fixture.content = content;
        fixture.scroll = scroll;
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 40; i++) {
            View item = new View(activity);
            item.setOnClickListener(v -> fixture.clicks.incrementAndGet());
            list.addView(item, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 100));
        }
        scroll.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        RadioGroup bar = new RadioGroup(activity);
        bar.setId(FakeIdResourcesShadow.ID_BAR);
        RadioButton first = new RadioButton(activity);
        first.setId(ID_FIRST);
        first.setText("首页");
        RadioButton second = new RadioButton(activity);
        second.setId(ID_SECOND);
        second.setText("我的");
        bar.addView(first);
        bar.addView(second);
        bar.check(ID_FIRST);
        fixture.bar = bar;

        RelativeLayout.LayoutParams contentLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        contentLp.addRule(RelativeLayout.ABOVE, FakeIdResourcesShadow.ID_BAR);
        root.addView(content, contentLp);
        RelativeLayout.LayoutParams barLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        root.addView(bar, barLp);

        activity.setContentView(root);
        layoutRoot(root);
        return fixture;
    }

    private static void installAndLayout(Fixture fixture) {
        useOs3Mode();
        LiquidGlassInstaller.scheduleInstall(fixture.activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRoot(fixture.root);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(500L,
                java.util.concurrent.TimeUnit.MILLISECONDS);
        layoutRoot(fixture.root);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        layoutRoot(fixture.root);

        Object snapshot = getInstallerField("sSnapshot");
        assertNotNull("OS3 应完成安装", snapshot);
        ViewGroup host = findHost(fixture.root);
        assertNotNull("OS3 宿主应挂到根布局", host);
        assertTrue("OS3 宿主应挂窗", host.isAttachedToWindow());
        fixture.host = host;
        fixture.os3Bar = null;
        for (int i = 0; i < host.getChildCount(); i++) {
            View child = host.getChildAt(i);
            if (child instanceof Os3FloatingBar) {
                fixture.os3Bar = (Os3FloatingBar) child;
                break;
            }
        }
        assertNotNull("OS3 胶囊应挂到宿主", fixture.os3Bar);
        host.animate().cancel();
        host.setAlpha(1f);
        host.setScaleX(1f);
        host.setScaleY(1f);
        assertEquals(FakeIdResourcesShadow.ID_ROOT, fixture.root.getId());
    }

    private static ViewGroup findHost(ViewGroup root) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child instanceof ViewGroup
                    && child.getClass().getName().endsWith("LiquidGlassHostLayout")) {
                return (ViewGroup) child;
            }
        }
        return null;
    }

    private static int attachListenerCount(View view) {
        try {
            Field infoField = View.class.getDeclaredField("mListenerInfo");
            infoField.setAccessible(true);
            Object info = infoField.get(view);
            if (info == null) {
                return 0;
            }
            Field listenersField =
                    info.getClass().getDeclaredField("mOnAttachStateChangeListeners");
            listenersField.setAccessible(true);
            Object listeners = listenersField.get(info);
            if (listeners == null) {
                return 0;
            }
            if (listeners instanceof java.util.Collection) {
                return ((java.util.Collection<?>) listeners).size();
            }
            if (listeners.getClass().isArray()) {
                return java.lang.reflect.Array.getLength(listeners);
            }
            return 0;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static Object invokePrivate(String name, Class<?>[] paramTypes, Object... args) {
        try {
            Method method = INSTALLER_CLASS.getDeclaredMethod(name, paramTypes);
            method.setAccessible(true);
            return method.invoke(INSTALLER, args);
        } catch (ReflectiveOperationException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new AssertionError(cause);
        }
    }

    private static void layoutOnce(Fixture fixture) {
        layoutRoot(fixture.root);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
    }

    private static boolean dispatchPreDraw(Fixture fixture) {
        try {
            ViewTreeObserver observer = fixture.root.getViewTreeObserver();
            Method method = ViewTreeObserver.class
                    .getDeclaredMethod("dispatchOnPreDraw");
            method.setAccessible(true);
            Object result = method.invoke(observer);
            return !(result instanceof Boolean) || ((Boolean) result).booleanValue();
        } catch (Throwable t) {
            throw new AssertionError("dispatchOnPreDraw failed", t);
        }
    }

    private static void dispatchScrollChanged(Fixture fixture) {
        try {
            ViewTreeObserver observer = fixture.root.getViewTreeObserver();
            Method method = ViewTreeObserver.class
                    .getDeclaredMethod("dispatchOnScrollChanged");
            method.setAccessible(true);
            method.invoke(observer);
        } catch (Throwable t) {
            throw new AssertionError("dispatchOnScrollChanged failed", t);
        }
    }

    private static void dispatchScrollFrame(Fixture fixture) {
        dispatchScrollChanged(fixture);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static void reflow(Fixture fixture) {
        layoutRoot(fixture.root);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        layoutRoot(fixture.root);
        fixture.root.getViewTreeObserver().dispatchOnGlobalLayout();
        layoutRoot(fixture.root);
    }

    private static int aboveRule(View content) {
        RelativeLayout.LayoutParams lp =
                (RelativeLayout.LayoutParams) content.getLayoutParams();
        return lp.getRules()[RelativeLayout.ABOVE];
    }

    private static int topInRoot(View view, View root) {
        int y = 0;
        View current = view;
        while (current != null && current != root) {
            y += current.getTop();
            ViewParent parent = current.getParent();
            if (!(parent instanceof View)) {
                break;
            }
            View parentView = (View) parent;
            y -= parentView.getScrollY();
            current = parentView;
        }
        return y;
    }

    private static void layoutRoot(ViewGroup root) {
        DisplayMetrics dm = root.getResources().getDisplayMetrics();
        int width = dm.widthPixels;
        int height = dm.heightPixels;
        root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, height);
    }

    private static void dispatchTap(View root, float x, float y) {
        long downTime = SystemClock.uptimeMillis();
        dispatchMotion(root, downTime, downTime, MotionEvent.ACTION_DOWN, x, y);
        dispatchMotion(root, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static void dispatchMotion(View root, long downTime, long eventTime,
                                       int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0);
        root.dispatchTouchEvent(event);
        event.recycle();
    }

    private static void useOs3Mode() {
        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, true);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_OS3_FLOATING_BAR, true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_SEARCH_IN_BAR, false);
        HeyboxPrefs.setBoolean(App.KEY_HIDE_ADD, false);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_IMMERSIVE, false);
        HeyboxPrefs.setString(App.KEY_GLASS_PROVIDER, "");
        GlassConfig.load(RuntimeEnvironment.getApplication());
    }

    private static void resetPrefs() {
        Object prefs = singleton(HeyboxPrefs.class);
        setField(HeyboxPrefs.class, prefs, "sPrefs", null);
        setField(HeyboxPrefs.class, prefs, "sContext", null);
        setField(HeyboxPrefs.class, prefs, "diskStamp", -1L);
        setField(HeyboxPrefs.class, prefs, "diskBooleans", null);
        setField(HeyboxPrefs.class, prefs, "lastLocalWriteAt", 0L);
        Application app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences(HeyboxPrefs.PREFS_NAME, Context.MODE_PRIVATE)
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
        setInstallerField("sOs3ScrollListener", null);
        setInstallerField("sOs3ScrollReapply", null);
        setInstallerField("sOs3ScrollReapplyHost", new WeakReference<ViewGroup>(null));
        setInstallerField("sOs3HorizontalPagerRef", new WeakReference<View>(null));
        setInstallerField("sOs3HorizontalPagerScrollX", Integer.MIN_VALUE);
        setInstallerField("sOs3HoldStartedAt", 0L);
        setInstallerField("sOs3HoldRecheck", null);
        setInstallerField("sOs3HoldRecheckHost", new WeakReference<ViewGroup>(null));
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
        setInstallerField("sOs3InsetRoot", null);
        setInstallerField("sOs3InsetListener", null);
        ((List<?>) getInstallerField("sVisibleButtons")).clear();
        ((List<?>) getInstallerField("sAppliedOrder")).clear();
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
}
