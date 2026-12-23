package com.better.heybox.liquidglass.os3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.res.Configuration;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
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
}
