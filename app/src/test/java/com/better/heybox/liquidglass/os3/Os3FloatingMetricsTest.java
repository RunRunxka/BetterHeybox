package com.better.heybox.liquidglass.os3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class Os3FloatingMetricsTest {

    @Test
    public void layout_usesMinTabWidthAndCentersCapsule() {
        Os3FloatingMetrics.Layout layout =
                Os3FloatingMetrics.computeLayout(1000, 4, false, 1f);

        assertEquals(312, layout.barWidthPx);
        assertEquals(344, layout.barLeftPx);
        assertEquals(64, layout.barHeightPx);
        assertEquals(76f, layout.tabWidthPx, 0.001f);
        assertFalse(layout.plusVisible);
    }

    @Test
    public void layout_reservesTrailingPlusSpaceAndCentersGroup() {
        Os3FloatingMetrics.Layout layout =
                Os3FloatingMetrics.computeLayout(1000, 4, true, 1f);

        assertEquals(312, layout.barWidthPx);
        assertEquals(312, layout.barLeftPx);
        assertTrue(layout.plusVisible);
        assertEquals(56, layout.plusSizePx);
        assertEquals(632, layout.plusLeftPx);
        assertEquals(4, layout.plusTopPx);
    }

    @Test
    public void layout_rtlMirrorsCapsuleAndPlusWithoutOverlap() {
        Os3FloatingMetrics.Layout ltr =
                Os3FloatingMetrics.computeLayout(1000, 4, true, 1f, false);
        Os3FloatingMetrics.Layout rtl =
                Os3FloatingMetrics.computeLayout(1000, 4, true, 1f, true);

        assertTrue(ltr.plusLeftPx >= ltr.barLeftPx + ltr.barWidthPx);
        assertTrue(rtl.plusLeftPx + rtl.plusSizePx <= rtl.barLeftPx);
        assertEquals(376, rtl.barLeftPx);
        assertEquals(312, rtl.plusLeftPx);

        Os3FloatingMetrics.Layout narrowLtr =
                Os3FloatingMetrics.computeLayout(360, 4, true, 1f, false);
        Os3FloatingMetrics.Layout narrowRtl =
                Os3FloatingMetrics.computeLayout(360, 4, true, 1f, true);
        assertTrue(narrowLtr.plusLeftPx >= narrowLtr.barLeftPx + narrowLtr.barWidthPx);
        assertTrue(narrowRtl.plusLeftPx + narrowRtl.plusSizePx <= narrowRtl.barLeftPx);
        assertEquals(64, narrowRtl.barLeftPx);
        assertEquals(0, narrowRtl.plusLeftPx);
    }

    @Test
    public void layout_shrinksTabsWhenScreenIsNarrow() {
        Os3FloatingMetrics.Layout layout =
                Os3FloatingMetrics.computeLayout(360, 4, true, 1f);

        assertEquals(296, layout.barWidthPx);
        assertEquals(0, layout.barLeftPx);
        assertEquals(72f, layout.tabWidthPx, 0.001f);
        assertEquals(304, layout.plusLeftPx);
    }

    @Test
    public void layout_scalesWithDensity() {
        Os3FloatingMetrics.Layout layout =
                Os3FloatingMetrics.computeLayout(1080, 4, false, 3f);

        assertEquals(936, layout.barWidthPx);
        assertEquals(72, layout.barLeftPx);
        assertEquals(192, layout.barHeightPx);
        assertEquals(228f, layout.tabWidthPx, 0.001f);
    }

    @Test
    public void bottomPadding_avoidsDoubleCountingNavigationBar() {
        // 非沉浸式：根布局已位于导航栏上方，只保留 12dp 间距。
        assertEquals(12,
                Os3FloatingMetrics.computeBottomPaddingPx(48, 48, 0, 1f));
        // 沉浸式：根布局延伸至屏幕底部，需要叠加导航栏高度。
        assertEquals(60,
                Os3FloatingMetrics.computeBottomPaddingPx(48, 0, 0, 1f));
        // 根布局自身已通过 padding 避让导航栏时，不重复叠加。
        assertEquals(12,
                Os3FloatingMetrics.computeBottomPaddingPx(48, 0, 48, 1f));
        // 根布局已避让超过导航栏高度时，只保留固定 12dp 间距。
        assertEquals(12,
                Os3FloatingMetrics.computeBottomPaddingPx(48, 60, 0, 1f));
        // 无系统导航栏时仍保留固定间距。
        assertEquals(12,
                Os3FloatingMetrics.computeBottomPaddingPx(0, 0, 0, 1f));
    }

    @Test
    public void bottomPadding_usesActualNavigationInsetAndScalesWithDensity() {
        // 不截断 80dp 等较大的真实导航栏/手势条高度。
        assertEquals(92,
                Os3FloatingMetrics.computeBottomPaddingPx(80, 0, 0, 1f));
        assertEquals(112,
                Os3FloatingMetrics.computeBottomPaddingPx(100, 0, 0, 1f));
        assertEquals(24,
                Os3FloatingMetrics.computeBottomPaddingPx(96, 96, 0, 2f));
        assertEquals(120,
                Os3FloatingMetrics.computeBottomPaddingPx(96, 0, 0, 2f));
    }

    @Test
    public void selectedTint_usesFifteenPercentAlpha() {
        int tint = Os3FloatingMetrics.selectedTint(0xFF1677FF);

        assertEquals(38, tint >>> 24);
        assertEquals(0x1677FF, tint & 0x00FFFFFF);
    }
}
