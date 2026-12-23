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
        assertEquals(76f, layout.leftTabWidthPx, 0.001f);
        assertEquals(76f, layout.rightTabWidthPx, 0.001f);
        assertFalse(layout.plusVisible);
    }

    @Test
    public void layout_centersPlusSlotInsideCapsuleWithoutTrailingReserve() {
        Os3FloatingMetrics.Layout layout =
                Os3FloatingMetrics.computeLayout(1000, 4, true, 1f);

        assertEquals(388, layout.barWidthPx);
        assertEquals(306, layout.barLeftPx);
        assertTrue(layout.plusVisible);
        assertEquals(76f, layout.leftTabWidthPx, 0.001f);
        assertEquals(76f, layout.rightTabWidthPx, 0.001f);
        assertEquals(76, layout.plusWidthPx);
        assertEquals(64, layout.plusHeightPx);
        assertEquals(0, layout.plusTopPx);
        assertEquals(462, layout.plusLeftPx);
        assertEquals(layout.barLeftPx + layout.barWidthPx / 2,
                layout.plusLeftPx + layout.plusWidthPx / 2);

        Os3FloatingMetrics.Slots slots =
                Os3FloatingMetrics.computeSlots(layout.barWidthPx, 4, true, 1f, false);
        assertEquals(2, slots.gapIndex);
        assertEquals(slots.gapLeftPx, layout.plusLeftPx - layout.barLeftPx);
        assertEquals(slots.gapRightPx - slots.gapLeftPx, layout.plusWidthPx);
        assertTrue(slots.tabBounds[1][1] <= slots.gapLeftPx);
        assertTrue(slots.tabBounds[2][0] >= slots.gapRightPx);
    }

    @Test
    public void layout_hidesPlusWithoutLeavingEmptySlot() {
        Os3FloatingMetrics.Layout hidden =
                Os3FloatingMetrics.computeLayout(1000, 4, false, 1f);

        assertFalse(hidden.plusVisible);
        assertEquals(0, hidden.plusWidthPx);
        assertEquals(0, hidden.plusHeightPx);
        assertEquals(312, hidden.barWidthPx);
        Os3FloatingMetrics.Slots slots =
                Os3FloatingMetrics.computeSlots(hidden.barWidthPx, 4, false, 1f, false);
        assertEquals(-1, slots.gapIndex);
        assertEquals(0, slots.gapLeftPx);
        assertEquals(0, slots.gapRightPx);
        for (int i = 0; i < 4; i++) {
            assertEquals(76, slots.tabBounds[i][1] - slots.tabBounds[i][0]);
        }
    }

    @Test
    public void layout_rtlKeepsPlusCenteredAndMirrorsTabs() {
        Os3FloatingMetrics.Layout ltr =
                Os3FloatingMetrics.computeLayout(1000, 4, true, 1f, false);
        Os3FloatingMetrics.Layout rtl =
                Os3FloatingMetrics.computeLayout(1000, 4, true, 1f, true);

        assertEquals(ltr.barWidthPx, rtl.barWidthPx);
        assertEquals(ltr.barLeftPx, rtl.barLeftPx);
        assertEquals(ltr.plusLeftPx, rtl.plusLeftPx);
        assertEquals(rtl.barLeftPx + rtl.barWidthPx / 2,
                rtl.plusLeftPx + rtl.plusWidthPx / 2);

        Os3FloatingMetrics.Slots slots =
                Os3FloatingMetrics.computeSlots(rtl.barWidthPx, 4, true, 1f, true);
        assertEquals(slots.gapLeftPx, rtl.plusLeftPx - rtl.barLeftPx);
        assertTrue(slots.tabBounds[0][0] > slots.tabBounds[3][0]);
        for (int i = 0; i < 4; i++) {
            int[] bounds = slots.tabBounds[i];
            assertTrue(bounds[1] <= slots.gapLeftPx || bounds[0] >= slots.gapRightPx);
        }
    }

    @Test
    public void layout_shrinksTabsAndCenterSlotProportionallyWhenNarrow() {
        Os3FloatingMetrics.Layout layout =
                Os3FloatingMetrics.computeLayout(360, 4, true, 1f);

        assertEquals(336, layout.barWidthPx);
        assertEquals(12, layout.barLeftPx);
        assertEquals(65.5f, layout.leftTabWidthPx, 0.001f);
        assertEquals(65.5f, layout.rightTabWidthPx, 0.001f);
        assertEquals(66, layout.plusWidthPx);
        assertEquals(layout.barLeftPx + layout.barWidthPx / 2,
                layout.plusLeftPx + layout.plusWidthPx / 2);
        assertEquals(12, layout.barLeftPx);
        assertEquals(360, layout.barLeftPx + layout.barWidthPx + 12);

        Os3FloatingMetrics.Layout narrow =
                Os3FloatingMetrics.computeLayout(320, 4, true, 1f);
        assertEquals(296, narrow.barWidthPx);
        assertEquals(12, narrow.barLeftPx);
        assertEquals(57.5f, narrow.leftTabWidthPx, 0.001f);
        assertEquals(57.5f, narrow.rightTabWidthPx, 0.001f);
        assertEquals(58, narrow.plusWidthPx);
        assertEquals(narrow.barLeftPx + narrow.barWidthPx / 2,
                narrow.plusLeftPx + narrow.plusWidthPx / 2);

        Os3FloatingMetrics.Layout hidden =
                Os3FloatingMetrics.computeLayout(360, 4, false, 1f);
        assertEquals(312, hidden.barWidthPx);
        assertEquals(24, hidden.barLeftPx);
        assertEquals(76f, hidden.leftTabWidthPx, 0.001f);
        assertEquals(76f, hidden.rightTabWidthPx, 0.001f);

        Os3FloatingMetrics.Layout narrowHidden =
                Os3FloatingMetrics.computeLayout(320, 4, false, 1f);
        assertEquals(296, narrowHidden.barWidthPx);
        assertEquals(12, narrowHidden.barLeftPx);
        assertEquals(72f, narrowHidden.leftTabWidthPx, 0.001f);
        assertEquals(72f, narrowHidden.rightTabWidthPx, 0.001f);
        assertFalse(narrowHidden.plusVisible);
    }

    @Test
    public void layout_sideMarginRoundsUpForFractionalDensity() {
        float[] densities = {2.1f, 2.6f, 2.75f, 3.5f};
        for (float density : densities) {
            int available = Math.round(320f * density);
            Os3FloatingMetrics.Layout layout =
                    Os3FloatingMetrics.computeLayout(available, 4, true, density);
            int side = (int) Math.ceil(Os3FloatingMetrics.SIDE_MARGIN_DP * density);
            assertEquals("density=" + density, side, layout.barLeftPx);
            assertEquals("density=" + density, available - side,
                    layout.barLeftPx + layout.barWidthPx);
            assertTrue(layout.plusVisible);
            assertEquals(layout.barLeftPx + layout.barWidthPx / 2,
                    layout.plusLeftPx + layout.plusWidthPx / 2);
        }
    }

    @Test
    public void layout_twoTabsWithPlusStillCentersSlot() {
        Os3FloatingMetrics.Layout layout =
                Os3FloatingMetrics.computeLayout(1000, 2, true, 1f);

        assertEquals(236, layout.barWidthPx);
        assertEquals(382, layout.barLeftPx);
        assertEquals(layout.barLeftPx + layout.barWidthPx / 2,
                layout.plusLeftPx + layout.plusWidthPx / 2);
    }

    @Test
    public void layout_searchItemAtFirstMiddleLastKeepsCenterSlotCentered() {
        int[] realCounts = {2, 4, 6};
        int[] availableWidths = {1000, 360, 320};
        boolean[] rtlModes = {false, true};
        int sideMargin = (int) Math.ceil(Os3FloatingMetrics.SIDE_MARGIN_DP);
        for (int realCount : realCounts) {
            int total = realCount + 1;
            int[] searchPositions = {0, total / 2, total - 1};
            for (int searchIndex : searchPositions) {
                for (int available : availableWidths) {
                    for (boolean rtl : rtlModes) {
                        Os3FloatingMetrics.Layout layout =
                                Os3FloatingMetrics.computeLayout(
                                        available, total, true, 1f, rtl);
                        int expectedDesired = (total + 1) * 76 + 8;
                        assertEquals(Math.min(expectedDesired,
                                        available - sideMargin * 2),
                                layout.barWidthPx);
                        assertTrue(layout.barLeftPx >= sideMargin);
                        assertTrue(layout.barLeftPx + layout.barWidthPx
                                <= available - sideMargin);
                        assertTrue(layout.plusVisible);
                        assertEquals(layout.barLeftPx * 2 + layout.barWidthPx,
                                layout.plusLeftPx * 2 + layout.plusWidthPx);

                        Os3FloatingMetrics.Slots slots =
                                Os3FloatingMetrics.computeSlots(
                                        layout.barWidthPx, total, true, 1f, rtl);
                        assertEquals((total + 1) / 2, slots.gapIndex);
                        assertEquals(layout.barWidthPx,
                                slots.gapLeftPx + slots.gapRightPx);
                        assertEquals(layout.plusLeftPx - layout.barLeftPx,
                                slots.gapLeftPx);
                        int[] searchBounds = slots.tabBounds[searchIndex];
                        assertTrue(searchBounds[1] > searchBounds[0]);
                        for (int i = 0; i < total; i++) {
                            int[] bounds = slots.tabBounds[i];
                            assertTrue(bounds[1] > bounds[0]);
                            assertTrue(bounds[1] <= slots.gapLeftPx
                                    || bounds[0] >= slots.gapRightPx);
                        }
                        int leftCount = (total + 1) / 2;
                        int leftMin = Integer.MAX_VALUE;
                        int leftMax = 0;
                        int rightMin = Integer.MAX_VALUE;
                        int rightMax = 0;
                        for (int i = 0; i < total; i++) {
                            int width = slots.tabBounds[i][1] - slots.tabBounds[i][0];
                            if (i < leftCount) {
                                leftMin = Math.min(leftMin, width);
                                leftMax = Math.max(leftMax, width);
                            } else {
                                rightMin = Math.min(rightMin, width);
                                rightMax = Math.max(rightMax, width);
                            }
                        }
                        assertTrue(leftMax - leftMin <= 1);
                        if (rightMax > 0) {
                            assertTrue(rightMax - rightMin <= 1);
                            assertEquals(layout.rightTabWidthPx, (float) rightMin, 1.01f);
                        }
                        assertEquals(layout.leftTabWidthPx, (float) leftMin, 1.01f);
                        if (searchIndex < leftCount) {
                            if (!rtl) {
                                assertTrue(searchBounds[1] <= slots.gapLeftPx);
                            } else {
                                assertTrue(searchBounds[0] >= slots.gapRightPx);
                            }
                        } else {
                            if (!rtl) {
                                assertTrue(searchBounds[0] >= slots.gapRightPx);
                            } else {
                                assertTrue(searchBounds[1] <= slots.gapLeftPx);
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    public void layout_scalesWithDensity() {
        Os3FloatingMetrics.Layout layout =
                Os3FloatingMetrics.computeLayout(1080, 4, false, 3f);

        assertEquals(936, layout.barWidthPx);
        assertEquals(72, layout.barLeftPx);
        assertEquals(192, layout.barHeightPx);
        assertEquals(228f, layout.leftTabWidthPx, 0.001f);
        assertEquals(228f, layout.rightTabWidthPx, 0.001f);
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
