package com.better.heybox.liquidglass.os3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class Os3MotionTest {

    private static final float EPS = 1e-4f;

    @Test
    public void snapIndexRoundsHalfAwayFromZeroAndClamps() {
        assertEquals(0, Os3Motion.snapIndex(0.49f, 4));
        assertEquals(1, Os3Motion.snapIndex(0.5f, 4));
        assertEquals(1, Os3Motion.snapIndex(1.49f, 4));
        assertEquals(2, Os3Motion.snapIndex(1.5f, 4));
        assertEquals(3, Os3Motion.snapIndex(2.5f, 4));
        assertEquals(3, Os3Motion.snapIndex(3.2f, 4));
        assertEquals(0, Os3Motion.snapIndex(-0.5f, 4));
        assertEquals(0, Os3Motion.snapIndex(0.4f, 1));
        assertEquals(0, Os3Motion.snapIndex(0.4f, 0));
    }

    @Test
    public void easeOutAndRubberBandFollowSourceCurve() {
        assertEquals(0f, Os3Motion.easeOut(0f), EPS);
        assertEquals(1f, Os3Motion.easeOut(1f), EPS);
        assertEquals(0.683f, Os3Motion.easeOut(0.5f), 0.01f);
        float previous = 0f;
        for (int i = 1; i <= 10; i++) {
            float eased = Os3Motion.easeOut(i / 10f);
            assertTrue(eased > previous);
            previous = eased;
        }
        float band = 4f;
        assertEquals(0f, Os3Motion.rubberBandOffsetPx(0f, 400f, band), EPS);
        assertEquals(band, Os3Motion.rubberBandOffsetPx(1000f, 400f, band), EPS);
        assertEquals(-band, Os3Motion.rubberBandOffsetPx(-1000f, 400f, band), EPS);
        float half = Os3Motion.rubberBandOffsetPx(200f, 400f, band);
        assertEquals(band * Os3Motion.easeOut(0.5f), half, EPS);
        assertTrue(half > 0f && half < band);
        assertEquals(0f, Os3Motion.rubberBandOffsetPx(100f, 0f, band), EPS);
    }

    @Test
    public void positionSpringMatchesCriticalDampingAndCarriesVelocity() {
        Os3Spring spring = new Os3Spring(
                Os3Motion.POSITION_STIFFNESS,
                Os3Motion.POSITION_DAMPING_RATIO,
                Os3Motion.POSITION_VISIBILITY_THRESHOLD);
        spring.snapTo(0f, 0L);
        spring.retarget(1f, 0L);
        assertTrue(spring.isActive());
        spring.step(32L);
        double omega = Math.sqrt(Os3Motion.POSITION_STIFFNESS);
        double t = 0.032;
        double expectedPos = 1.0 - (1.0 + omega * t) * Math.exp(-omega * t);
        double expectedVel = omega * omega * t * Math.exp(-omega * t);
        assertEquals((float) expectedPos, spring.getPosition(), 1e-3f);
        assertEquals((float) expectedVel, spring.getVelocity(), 1e-2f);

        float posBefore = spring.getPosition();
        float velBefore = spring.getVelocity();
        spring.retarget(0.5f, 32L);
        assertEquals("重定向不应跳变位移", posBefore, spring.getPosition(), EPS);
        assertEquals("重定向应承接速度", velBefore, spring.getVelocity(), EPS);
        spring.step(48L);
        double dt = 0.016;
        double x0 = posBefore - 0.5;
        double c = velBefore + omega * x0;
        double expectedNext = 0.5 + (x0 + c * dt) * Math.exp(-omega * dt);
        double expectedNextVel = (velBefore - omega * c * dt) * Math.exp(-omega * dt);
        assertEquals((float) expectedNext, spring.getPosition(), 1e-3f);
        assertEquals((float) expectedNextVel, spring.getVelocity(), 1e-2f);

        long timeMs = 48L;
        for (int i = 0; i < 200 && spring.isActive(); i++) {
            timeMs += 16L;
            spring.step(timeMs);
        }
        assertFalse(spring.isActive());
        assertEquals(0.5f, spring.getPosition(), EPS);
        assertEquals(0f, spring.getVelocity(), EPS);
        assertTrue("临界阻尼应快速收敛", timeMs < 1500L);
    }

    @Test
    public void offsetSpringMatchesCriticalDampingAndReboundsToZero() {
        Os3Spring spring = new Os3Spring(
                Os3Motion.OFFSET_STIFFNESS,
                Os3Motion.OFFSET_DAMPING_RATIO,
                Os3Motion.OFFSET_VISIBILITY_THRESHOLD_PX);
        spring.snapTo(12f, 0L);
        spring.retarget(0f, 0L);
        assertTrue(spring.isActive());
        spring.step(32L);
        double omega = Math.sqrt(Os3Motion.OFFSET_STIFFNESS);
        double t = 0.032;
        double expectedPos = 12.0 * (1.0 + omega * t) * Math.exp(-omega * t);
        double expectedVel = -12.0 * omega * omega * t * Math.exp(-omega * t);
        assertEquals((float) expectedPos, spring.getPosition(), 1e-2f);
        assertEquals((float) expectedVel, spring.getVelocity(), 1e-2f);
        assertTrue(spring.getPosition() > 0f && spring.getPosition() < 12f);

        long timeMs = 32L;
        for (int i = 0; i < 200 && spring.isActive(); i++) {
            timeMs += 16L;
            spring.step(timeMs);
        }
        assertFalse(spring.isActive());
        assertEquals(0f, spring.getPosition(), EPS);
        assertEquals(0f, spring.getVelocity(), EPS);
        assertTrue("整栏回弹应快速归零", timeMs < 1500L);
    }

    @Test
    public void underdampedVelocitySpringDecaysToZero() {
        Os3Spring spring = new Os3Spring(
                Os3Motion.VELOCITY_STIFFNESS,
                Os3Motion.VELOCITY_DAMPING_RATIO,
                Os3Motion.VELOCITY_VISIBILITY_THRESHOLD);
        spring.snapTo(3f, 0L);
        spring.retarget(0f, 0L);
        spring.step(32L);
        double omega = Math.sqrt(Os3Motion.VELOCITY_STIFFNESS);
        double zeta = Os3Motion.VELOCITY_DAMPING_RATIO;
        double decay = Math.exp(-zeta * omega * 0.032);
        double wd = omega * Math.sqrt(1.0 - zeta * zeta);
        double cos = Math.cos(wd * 0.032);
        double sin = Math.sin(wd * 0.032);
        double expectedPos = decay * (3.0 * cos + (zeta * omega * 3.0 / wd) * sin);
        assertEquals((float) expectedPos, spring.getPosition(), 1e-2f);
        assertTrue("欠阻尼速度弹簧应朝 0 衰减", spring.getVelocity() < 0f);

        long timeMs = 32L;
        for (int i = 0; i < 400 && spring.isActive(); i++) {
            timeMs += 16L;
            spring.step(timeMs);
        }
        assertFalse(spring.isActive());
        assertEquals(0f, spring.getPosition(), EPS);
        assertEquals(0f, spring.getVelocity(), EPS);
    }

    @Test
    public void slotCoordMatchesRealBoundsGapAndRtl() {
        Os3FloatingMetrics.Slots ltr =
                Os3FloatingMetrics.computeSlots(800, 5, true, 1f, false);
        assertTrue("搜索开启两侧槽宽不等",
                (ltr.tabBounds[0][1] - ltr.tabBounds[0][0])
                        < (ltr.tabBounds[3][1] - ltr.tabBounds[3][0]));
        for (int i = 0; i < ltr.tabBounds.length; i++) {
            float center = (ltr.tabBounds[i][0] + ltr.tabBounds[i][1]) / 2f;
            assertEquals(i + 0.5f, Os3Motion.slotCoordAt(ltr, center, false), 0.03f);
        }
        assertEquals(1f, Os3Motion.slotCoordAt(
                ltr, ltr.tabBounds[0][1], false), 0.03f);
        assertEquals(ltr.gapIndex, Os3Motion.slotCoordAt(
                ltr, (ltr.gapLeftPx + ltr.gapRightPx) / 2f, false), 0.03f);
        assertEquals(0f, Os3Motion.slotCoordAt(ltr, -5f, false), EPS);
        assertEquals(5f, Os3Motion.slotCoordAt(ltr, 900f, false), EPS);

        Os3FloatingMetrics.Slots rtl =
                Os3FloatingMetrics.computeSlots(800, 5, true, 1f, true);
        assertTrue("RTL 下索引 0 位于最右", rtl.tabBounds[0][0] > rtl.tabBounds[4][0]);
        for (int i = 0; i < rtl.tabBounds.length; i++) {
            float center = (rtl.tabBounds[i][0] + rtl.tabBounds[i][1]) / 2f;
            assertEquals(i + 0.5f, Os3Motion.slotCoordAt(rtl, center, true), 0.03f);
        }
        float center0 = (rtl.tabBounds[0][0] + rtl.tabBounds[0][1]) / 2f;
        float center1 = (rtl.tabBounds[1][0] + rtl.tabBounds[1][1]) / 2f;
        assertEquals("RTL 下向左拖动索引应递增 1",
                1f, Os3Motion.slotCoordAt(rtl, center1, true)
                        - Os3Motion.slotCoordAt(rtl, center0, true), 0.03f);
        assertEquals(rtl.gapIndex, Os3Motion.slotCoordAt(
                rtl, (rtl.gapLeftPx + rtl.gapRightPx) / 2f, true), 0.03f);
        assertEquals(5f, Os3Motion.slotCoordAt(rtl, -5f, true), EPS);
        assertEquals(0f, Os3Motion.slotCoordAt(rtl, 900f, true), EPS);
    }

    @Test
    public void stretchScalesMatchSourceFormula() {
        assertEquals(1f, Os3Motion.stretchFromVelocity(30f, 4), EPS);
        assertEquals(1.25f, Os3Motion.stretchScaleX(1f), EPS);
        assertEquals(0.8f, Os3Motion.stretchScaleY(1f), EPS);
        assertEquals(-1f, Os3Motion.stretchFromVelocity(-30f, 4), EPS);
        assertEquals(1f / 1.2f, Os3Motion.stretchScaleX(-1f), EPS);
        assertEquals(1.2f, Os3Motion.stretchScaleY(-1f), EPS);
        assertEquals(1.25f, Os3Motion.stretchScaleX(10f), EPS);
        assertEquals(0.8f, Os3Motion.stretchScaleY(10f), EPS);
        assertEquals(1f, Os3Motion.stretchScaleX(0f), EPS);
        assertEquals(1f, Os3Motion.stretchScaleY(0f), EPS);
        assertEquals(0f, Os3Motion.stretchFromVelocity(0f, 1), EPS);
    }
}
