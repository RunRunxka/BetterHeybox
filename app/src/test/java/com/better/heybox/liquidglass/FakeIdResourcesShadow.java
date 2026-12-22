package com.better.heybox.liquidglass;

import android.content.res.Resources;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowResources;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

/**
 * 仅为测试需要的根布局（vg_main_root）与底栏（rg_main）提供稳定 id，
 * 其它资源名继续走真实 Resources 实现。
 */
@Implements(Resources.class)
public class FakeIdResourcesShadow extends ShadowResources {

    public static final int ID_ROOT = 0x7f0f0001;
    public static final int ID_BAR = 0x7f0f0002;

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
        }
        Object resolved = Shadow.directlyOn(realResources, Resources.class,
                "getIdentifier",
                ClassParameter.from(String.class, name),
                ClassParameter.from(String.class, defType),
                ClassParameter.from(String.class, defPackage));
        return resolved instanceof Integer ? (Integer) resolved : 0;
    }
}
