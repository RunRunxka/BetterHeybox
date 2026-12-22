package com.better.heybox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import android.app.Application;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.Map;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ConfigBackupTest {

    private final Map<String, Boolean> booleans = new HashMap<>();
    private final Map<String, String> strings = new HashMap<>();

    private ConfigBackup.ApplyResult importJson(String json) {
        ConfigBackup.Writer<Boolean> booleanWriter = new ConfigBackup.Writer<Boolean>() {
            @Override
            public void write(String key, Boolean value) {
                booleans.put(key, value);
            }
        };
        ConfigBackup.Writer<String> stringWriter = new ConfigBackup.Writer<String>() {
            @Override
            public void write(String key, String value) {
                strings.put(key, value);
            }
        };
        return ConfigBackup.applyJson(json, booleanWriter, stringWriter);
    }

    @Test
    public void formatOnlyBackupDoesNotClearOs3Preference() {
        assertNotNull(importJson("{\"format\":\"betterheybox-config\",\"version\":1}"));
        assertFalse(booleans.containsKey(App.KEY_GLASS_OS3_FLOATING_BAR));
    }

    @Test
    public void stringsOnlyBackupDoesNotClearOs3Preference() {
        assertNotNull(importJson(
                "{\"format\":\"betterheybox-config\","
                        + "\"strings\":{\"glass_dark_color\":\"#112233\"}}"));
        assertEquals("#112233", strings.get(App.KEY_GLASS_DARK_COLOR));
        assertFalse(booleans.containsKey(App.KEY_GLASS_OS3_FLOATING_BAR));
    }

    @Test
    public void nonGlassBooleansBackupDoesNotClearOs3Preference() {
        assertNotNull(importJson(
                "{\"format\":\"betterheybox-config\",\"booleans\":{\""
                        + App.KEY_VIDEO_DOWNLOAD + "\":true}}"));
        assertEquals(Boolean.TRUE, booleans.get(App.KEY_VIDEO_DOWNLOAD));
        assertFalse(booleans.containsKey(App.KEY_GLASS_OS3_FLOATING_BAR));
    }

    @Test
    public void partialGlassKeyBackupDoesNotClearOs3Preference() {
        assertNotNull(importJson(
                "{\"format\":\"betterheybox-config\",\"booleans\":{\""
                        + App.KEY_GLASS_IMMERSIVE + "\":true}}"));
        assertEquals(Boolean.TRUE, booleans.get(App.KEY_GLASS_IMMERSIVE));
        assertFalse(booleans.containsKey(App.KEY_GLASS_OS3_FLOATING_BAR));
    }

    @Test
    public void incompleteBottomBarBackupDoesNotClearOs3Preference() {
        assertNotNull(importJson(
                "{\"format\":\"betterheybox-config\",\"booleans\":{\""
                        + App.KEY_LIQUID_GLASS + "\":true,\""
                        + App.KEY_MIUIX_BOTTOM_BAR + "\":false}}"));
        assertEquals(Boolean.TRUE, booleans.get(App.KEY_LIQUID_GLASS));
        assertFalse(booleans.containsKey(App.KEY_GLASS_OS3_FLOATING_BAR));
    }

    @Test
    public void legacyBottomBarBackupDefaultsOs3Off() {
        String booleansJson = "\"" + App.KEY_LIQUID_GLASS + "\":true,"
                + "\"" + App.KEY_MIUIX_BOTTOM_BAR + "\":false,"
                + "\"" + App.KEY_GLASS_IMMERSIVE + "\":true,"
                + "\"" + App.KEY_GLASS_ADAPTIVE + "\":true,"
                + "\"" + App.KEY_GLASS_FIT_TABS + "\":false,"
                + "\"" + App.KEY_GLASS_SEARCH_IN_BAR + "\":false";
        assertNotNull(importJson(
                "{\"format\":\"betterheybox-config\",\"booleans\":{"
                        + booleansJson + "}}"));
        assertEquals(Boolean.TRUE, booleans.get(App.KEY_LIQUID_GLASS));
        assertEquals(Boolean.FALSE, booleans.get(App.KEY_GLASS_OS3_FLOATING_BAR));
    }

    @Test
    public void newBackupKeepsExplicitOs3Preference() {
        assertNotNull(importJson(
                "{\"format\":\"betterheybox-config\","
                        + "\"booleans\":{\"liquid_glass\":true,"
                        + "\"glass_os3_floating_bar\":true}}"));
        assertEquals(Boolean.TRUE, booleans.get(App.KEY_GLASS_OS3_FLOATING_BAR));
    }

    @Test
    public void invalidFormatIsRejected() {
        assertNull(importJson("{\"format\":\"other\"}"));
    }
}
