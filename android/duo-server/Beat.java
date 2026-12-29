package com.genymobile.scrcpy.wrappers;

import com.genymobile.scrcpy.AndroidVersions;
import com.genymobile.scrcpy.device.Device;
import com.genymobile.scrcpy.display.DisplayInfo;
import com.genymobile.scrcpy.util.Ln;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.graphics.PixelFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.view.Surface;

import java.lang.reflect.Method;

/**
 * Amor 加的：主屏关掉后，SurfaceFlinger 会改发固定 60 赫兹的假节拍（synthetic vsync），虚拟屏上的应用再快也只有 60 帧。
 * 安卓 17 源码（SurfaceFlinger::applyOptimizationPolicy）：只要有一块通着电、标着「要性能」的屏，就用回真节拍。
 * <p>
 * 1：建一块 16×16 的空屏，标成要性能。它有自己的图层号，上面什么都没有，不出画面。<br>
 * 2：上一招不灵时再加的：主屏面板从「关」换成「息屏显示」那一档，硬件节拍就还在。只在系统已经睡了的时候做，这时没有画面可亮。<br>
 * 0：都还回去。进程一退，空屏系统会自己拆，面板靠 Controller.stop 还。
 */
@SuppressLint("PrivateApi,DiscouragedPrivateApi,BlockedPrivateApi")
@TargetApi(AndroidVersions.API_34_ANDROID_14)
public final class Beat {

    private static final int POWER_MODE_DOZE = 1; // SurfaceControl.POWER_MODE_DOZE
    private static final int LAYER_STACK = 0x616d72; // 随便一个没人用的号

    private static IBinder token;
    private static ImageReader reader;
    private static HandlerThread thread;
    private static IBinder panel; // 换过档的那块面板

    private Beat() {
        // only static methods
    }

    public static synchronized void set(int level) {
        try {
            if (level == 0) {
                stop();
            } else {
                if (token == null) {
                    start();
                }
                // 报一次通电，让系统重新算一遍
                SurfaceControl.setDisplayPowerMode(token, SurfaceControl.POWER_MODE_NORMAL);
                if (level == 2) {
                    doze();
                }
            }
            Ln.i("Display beat: " + level);
        } catch (Exception | LinkageError | AssertionError e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            Ln.w("Display beat refused: " + cause);
            stop();
        }
    }

    private static void start() throws Exception {
        IBinder display = create();
        if (display == null) {
            throw new IllegalStateException("no display");
        }
        token = display;
        thread = new HandlerThread("beat");
        thread.start();
        reader = ImageReader.newInstance(16, 16, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(r -> {
            Image image = r.acquireLatestImage();
            if (image != null) {
                image.close();
            }
        }, new Handler(thread.getLooper()));

        Class<?> cls = Class.forName("android.view.SurfaceControl$Transaction");
        Object t = cls.getConstructor().newInstance();
        cls.getMethod("setDisplaySurface", IBinder.class, Surface.class).invoke(t, display, reader.getSurface());
        cls.getMethod("setDisplayLayerStack", IBinder.class, int.class).invoke(t, display, LAYER_STACK);
        cls.getMethod("setDisplaySize", IBinder.class, int.class, int.class).invoke(t, display, 16, 16);
        cls.getMethod("apply", boolean.class).invoke(t, true);
    }

    private static void doze() {
        if (Device.isScreenOn(0)) {
            Ln.i("Beat: the main screen is awake, left alone");
            return;
        }
        // 折叠屏有两块面板，只动现在当主屏的那块
        DisplayInfo info = ServiceManager.getDisplayManager().getDisplayInfo(0);
        String id = info == null ? null : info.getUniqueId();
        if (id == null || !id.startsWith("local:")) {
            throw new IllegalStateException("main panel: " + id);
        }
        IBinder p = DisplayControl.getPhysicalDisplayToken(Long.parseUnsignedLong(id.substring(6)));
        if (p != null && SurfaceControl.setDisplayPowerMode(p, POWER_MODE_DOZE)) {
            panel = p;
        }
    }

    /** 各版安卓的参数个数不一样（17 多一个 uid），按类型和次序填：名字、唯一号；不加密、不省电；uid；刷新率。 */
    private static IBinder create() throws Exception {
        for (Method m : DisplayControl.type().getMethods()) {
            if (!m.getName().equals("createVirtualDisplay") || m.getParameterTypes().length < 5) {
                continue;
            }
            Class<?>[] types = m.getParameterTypes();
            Object[] args = new Object[types.length];
            int strings = 0;
            for (int i = 0; i < types.length; ++i) {
                if (types[i] == String.class) {
                    args[i] = strings++ == 0 ? "Amor beat" : "virtual:amor.beat";
                } else if (types[i] == boolean.class) {
                    args[i] = false;
                } else if (types[i] == int.class) {
                    args[i] = android.os.Process.myUid();
                } else if (types[i] == float.class) {
                    args[i] = 120f;
                } else {
                    throw new NoSuchMethodException(m.toString());
                }
            }
            return (IBinder) m.invoke(null, args);
        }
        throw new NoSuchMethodException("createVirtualDisplay");
    }

    private static void stop() {
        if (panel != null) {
            // 人按亮了就别再关
            if (!Device.isScreenOn(0)) {
                SurfaceControl.setDisplayPowerMode(panel, SurfaceControl.POWER_MODE_OFF);
            }
            panel = null;
        }
        if (token != null) {
            try {
                DisplayControl.type().getMethod("destroyVirtualDisplay", IBinder.class).invoke(null, token);
            } catch (Exception e) {
                Ln.w("Could not remove the beat display: " + e);
            }
            token = null;
        }
        if (reader != null) {
            reader.close();
            reader = null;
        }
        if (thread != null) {
            thread.quitSafely();
            thread = null;
        }
    }
}
