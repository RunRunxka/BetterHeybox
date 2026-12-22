package com.better.heybox.liquidglass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;

import com.better.heybox.App;
import com.better.heybox.HeyboxPrefs;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class Os3BarModeTest {

    @Before
    public void setUp() {
        resetPrefs();
    }

    @Test
    public void os3AvailableFromApi33() {
        assertTrue(GlassConfig.isOs3FloatingAvailable());
    }

    @Test
    @Config(sdk = 32)
    public void os3UnavailableBelowApi33AndFallsBackToClassicMiuix() {
        assertFalse(GlassConfig.isOs3FloatingAvailable());
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, true);
        HeyboxPrefs.setBoolean(App.KEY_GLASS_OS3_FLOATING_BAR, true);

        assertEquals(BottomBarMode.MIUIX_CLASSIC,
                GlassConfig.resolveBottomBarMode(RuntimeEnvironment.getApplication()));
    }

    @Test
    public void resolveMode_prefersMiuixAndOs3Preference() {
        Context context = RuntimeEnvironment.getApplication();
        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, true);
        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, false);
        assertEquals(BottomBarMode.LIQUID_GLASS,
                GlassConfig.resolveBottomBarMode(context));

        HeyboxPrefs.setBoolean(App.KEY_LIQUID_GLASS, false);
        assertEquals(BottomBarMode.CLASSIC,
                GlassConfig.resolveBottomBarMode(context));

        HeyboxPrefs.setBoolean(App.KEY_MIUIX_BOTTOM_BAR, true);
        assertEquals(BottomBarMode.MIUIX_CLASSIC,
                GlassConfig.resolveBottomBarMode(context));

        HeyboxPrefs.setBoolean(App.KEY_GLASS_OS3_FLOATING_BAR, true);
        assertEquals(BottomBarMode.MIUIX_OS3,
                GlassConfig.resolveBottomBarMode(context));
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

    private static Object singleton(Class<?> cls) throws ReflectiveOperationException {
        return cls.getField("INSTANCE").get(null);
    }

    private static void setField(Class<?> cls, Object instance, String name, Object value)
            throws ReflectiveOperationException {
        Field f = cls.getDeclaredField(name);
        f.setAccessible(true);
        f.set(Modifier.isStatic(f.getModifiers()) ? null : instance, value);
    }
}
