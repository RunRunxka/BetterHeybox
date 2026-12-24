package com.better.heybox.liquidglass;

import android.content.res.Resources;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowResources;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

/**
 * 仅为测试需要的首页根布局、底栏、内容容器等视图 id 提供稳定值，
 * 其它资源名继续走真实 Resources 实现。
 */
@Implements(Resources.class)
public class FakeIdResourcesShadow extends ShadowResources {

    public static final int ID_ROOT = 0x7f0f0001;
    public static final int ID_BAR = 0x7f0f0002;
    public static final int ID_CONTENT = 0x7f0f0003;
    public static final int ID_TIPS = 0x7f0f0004;
    public static final int ID_MID_TAB = 0x7f0f0005;
    public static final int ID_VIDEO_FULL = 0x7f0f0006;

    @RealObject
    private Resources realResources;

    @Implementation
    protected int getIdentifier(String name, String defType, String defPackage) {
        if ("id".equals(defType)) {
            if ("vg_main_root".equals(name)) {
                return ID_ROOT;
            }
            if ("rg_main".equals(name)) {
                return ID_BAR;
            }
            if ("fl_container".equals(name)) {
                return ID_CONTENT;
            }
            if ("vg_tips".equals(name)) {
                return ID_TIPS;
            }
            if ("vg_mid_tab".equals(name)) {
                return ID_MID_TAB;
            }
            if ("vg_fullscreen_video_container".equals(name)) {
                return ID_VIDEO_FULL;
            }
        }
        Object resolved = Shadow.directlyOn(realResources, Resources.class,
                "getIdentifier",
                ClassParameter.from(String.class, name),
                ClassParameter.from(String.class, defType),
                ClassParameter.from(String.class, defPackage));
        return resolved instanceof Integer ? (Integer) resolved : 0;
    }
}
