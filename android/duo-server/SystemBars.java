package com.genymobile.scrcpy.wrappers;

import com.genymobile.scrcpy.AndroidVersions;
import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.util.Ln;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.os.Looper;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;

import java.lang.reflect.InvocationTargetException;
import java.util.Collections;

/**
 * Amor 加的：虚拟屏没有状态栏和手势条，应用会把内容一直画到四个角，到了小米的圆屏上就被切掉。
 * 在虚拟屏上放一条看不见的状态栏和一条看不见的手势条，应用照平常在手机上那样自己让开。
 * 高度是对面量好的（像素），写在环境变量 AMOR_BARS 里：「上,下」。虚拟设备的主人可以在自己的屏上放系统栏。
 */
@SuppressLint("PrivateApi,DiscouragedPrivateApi,BlockedPrivateApi")
@TargetApi(AndroidVersions.API_34_ANDROID_14)
public final class SystemBars {

    private static final int TYPE_STATUS_BAR = 2000;
    private static final int TYPE_NAVIGATION_BAR = 2019;

    private SystemBars() {
    }

    /** 结果只写日志：成了是「System bars: 上,下」，不成是「System bars refused」，Amor 看着这两句。 */
    public static void add(Display display) {
        String env = System.getenv("AMOR_BARS");
        if (env == null || env.isEmpty()) {
            return;
        }
        // 自己的线程：窗口以后出什么错，都别带着录屏一起退
        Thread thread = new Thread(() -> {
            try {
                Looper.prepare();
                String[] p = env.split(",");
                int top = Integer.parseInt(p[0]);
                int bottom = Integer.parseInt(p[1]);
                Context context = FakeContext.get().createDisplayContext(display);
                WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
                if (top > 0) {
                    bar(context, wm, TYPE_STATUS_BAR, "AmorStatusBar", Gravity.TOP, top, WindowInsets.Type.statusBars(), Insets.of(0, top, 0, 0));
                }
                if (bottom > 0) {
                    bar(context, wm, TYPE_NAVIGATION_BAR, "AmorNavigationBar", Gravity.BOTTOM, bottom, WindowInsets.Type.navigationBars(),
                            Insets.of(0, 0, 0, bottom));
                }
                // 窗口被系统拒绝时，addView 当场就抛
                Ln.i("System bars: " + top + "," + bottom);
                Looper.loop();
            } catch (InvocationTargetException e) {
                Ln.w("System bars refused: " + e.getCause());
            } catch (Throwable e) {
                Ln.w("System bars refused: " + e);
            }
        }, "amor-bars");
        thread.setDaemon(true);
        thread.start();
    }

    private static void bar(Context context, WindowManager wm, int type, String title, int gravity, int height, int insetsType, Insets insets)
            throws ReflectiveOperationException {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, height, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = gravity;
        lp.packageName = FakeContext.PACKAGE_NAME;
        lp.setTitle(title);
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        provide(lp, insetsType, insets);
        wm.addView(new View(context), lp);
    }

    /** 安卓 16 起有 setInsetsParams；安卓 14、15 直接填 providedInsets。 */
    private static void provide(WindowManager.LayoutParams lp, int type, Insets insets) throws ReflectiveOperationException {
        try {
            Class<?> cls = Class.forName("android.view.WindowManager$InsetsParams");
            Object params = cls.getConstructor(int.class).newInstance(type);
            cls.getMethod("setInsetsSize", Insets.class).invoke(params, insets);
            WindowManager.LayoutParams.class.getMethod("setInsetsParams", java.util.List.class).invoke(lp, Collections.singletonList(params));
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            Class<?> cls = Class.forName("android.view.InsetsFrameProvider");
            Object provider = cls.getConstructor(Object.class, int.class, int.class).newInstance(lp, 0, type);
            cls.getMethod("setInsetsSize", Insets.class).invoke(provider, insets);
            Object array = java.lang.reflect.Array.newInstance(cls, 1);
            java.lang.reflect.Array.set(array, 0, provider);
            WindowManager.LayoutParams.class.getField("providedInsets").set(lp, array);
        }
    }
}
