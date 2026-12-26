package com.genymobile.scrcpy.wrappers;

import com.genymobile.scrcpy.AndroidVersions;
import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.util.Command;
import com.genymobile.scrcpy.util.Ln;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.companion.AssociationInfo;
import android.content.Context;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.os.IInterface;
import android.os.SystemClock;
import android.view.Surface;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Amor 加的：把虚拟屏建在一台「虚拟设备」上，让它有自己的显示组和电源，主屏睡了它不跟着黑。
 * <p>
 * 三星安卓 16、原生安卓 17 会无视 OWN_DISPLAY_GROUP，把普通虚拟屏归进主屏的显示组 0；属于虚拟设备的屏不受影响。
 * 建虚拟设备要先有一条「配套设备」关联，由 shell 给自己登记（假 MAC）。做法参考 kuomartin/MoonClicker（MIT）issue 124 的实测。
 */
@SuppressLint("PrivateApi,DiscouragedPrivateApi,BlockedPrivateApi")
@TargetApi(AndroidVersions.API_34_ANDROID_14)
public final class VirtualDevice {

    // 解除配对时 Amor 按这个地址删关联，和 DuoHost.kt 里的 VD_MAC 一起改
    private static final String MAC = "02:61:6d:6f:72:01";
    private static final String PROFILE = "android.app.role.COMPANION_DEVICE_APP_STREAMING";
    private static final int LOCK_STATE_ALWAYS_UNLOCKED = 1; // VirtualDeviceParams.LOCK_STATE_ALWAYS_UNLOCKED

    private static final int POLICY_TYPE_CLIPBOARD = 4; // VirtualDeviceParams.POLICY_TYPE_CLIPBOARD
    private static final int DEVICE_POLICY_CUSTOM = 1; // VirtualDeviceParams.DEVICE_POLICY_CUSTOM

    // 不写的话系统按 60 建。主屏跑不到这么快时系统自己往下取整
    private static final float REFRESH_RATE = 120f;

    private final Object device; // android.companion.virtual.VirtualDeviceManager.VirtualDevice

    private VirtualDevice(Object device) {
        this.device = device;
    }

    /** shareClipboard：和手机共用剪贴板。这要系统认可的屏，被拒了就用 false 再建一次，别丢了独立电源。 */
    public static VirtualDevice create(boolean shareClipboard) throws Exception {
        int association = association();
        Class<?> aidl = Class.forName("android.companion.virtual.IVirtualDeviceManager");
        IInterface service = ServiceManager.getService("virtualdevice", aidl.getName());
        Constructor<?> ctor = Class.forName("android.companion.virtual.VirtualDeviceManager").getDeclaredConstructor(aidl, Context.class);
        ctor.setAccessible(true);
        Object manager = ctor.newInstance(service, FakeContext.get());

        Class<?> builderClass = Class.forName("android.companion.virtual.VirtualDeviceParams$Builder");
        Object builder = builderClass.getConstructor().newInstance();
        // 不设的话锁屏会盖到虚拟屏上，里面的应用照样停
        builderClass.getMethod("setLockState", int.class).invoke(builder, LOCK_STATE_ALWAYS_UNLOCKED);
        builderClass.getMethod("setName", String.class).invoke(builder, "Amor");
        if (shareClipboard) {
            // 小米传来的图放进手机的剪贴板，虚拟屏上才粘贴得出来
            builderClass.getMethod("setDevicePolicy", int.class, int.class).invoke(builder, POLICY_TYPE_CLIPBOARD, DEVICE_POLICY_CUSTOM);
        }
        Object params = builderClass.getMethod("build").invoke(builder);
        Object device = call(() -> manager.getClass().getMethod("createVirtualDevice", int.class, params.getClass()).invoke(manager, association, params));
        if (device == null) {
            throw new IllegalStateException("createVirtualDevice returned null");
        }
        return new VirtualDevice(device);
    }

    public VirtualDisplay createDisplay(String name, int width, int height, int dpi, Surface surface, int flags) throws Exception {
        VirtualDisplayConfig config = new VirtualDisplayConfig.Builder(name, width, height, dpi).setFlags(flags).setSurface(surface)
                .setRequestedRefreshRate(REFRESH_RATE).build();
        Object display = call(() -> device.getClass()
                .getMethod("createVirtualDisplay", VirtualDisplayConfig.class, Executor.class, VirtualDisplay.Callback.class)
                .invoke(device, config, null, null));
        if (display == null) {
            throw new IllegalStateException("createVirtualDisplay returned null");
        }
        return (VirtualDisplay) display;
    }

    public void close() {
        try {
            device.getClass().getMethod("close").invoke(device);
        } catch (Exception e) {
            Ln.w("Could not close virtual device", e);
        }
    }

    /** 屏实际落在哪个显示组：0 是主屏那组。刚建好时可能还没分完，等最多 1 秒。 */
    public static int displayGroup(int displayId) {
        try {
            Class<?> cls = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object global = cls.getMethod("getInstance").invoke(null);
            for (int i = 0;; ++i) {
                Object info = cls.getMethod("getDisplayInfo", int.class).invoke(global, displayId);
                int group = info == null ? -1 : info.getClass().getField("displayGroupId").getInt(info);
                if (group > 0 || i == 20) {
                    return group;
                }
                SystemClock.sleep(50);
            }
        } catch (ReflectiveOperationException e) {
            Ln.w("Could not read display group", e);
            return -1;
        }
    }

    private static int association() throws Exception {
        int id = findAssociation();
        if (id == -1) {
            try {
                Command.exec("cmd", "companiondevice", "associate", "0", FakeContext.PACKAGE_NAME, MAC, PROFILE, "false");
            } catch (IOException e) {
                Ln.w("Companion association: " + e.getMessage()); // 有的系统报错但其实登记上了，下面查得到就算
            }
            // 命令返回时系统可能还没登记完
            for (int i = 0; i < 80 && id == -1; ++i) {
                SystemClock.sleep(100);
                id = findAssociation();
            }
            if (id == -1) {
                throw new IllegalStateException("Companion association was not created");
            }
        }
        return id;
    }

    private static int findAssociation() throws Exception {
        IInterface cdm = ServiceManager.getService(Context.COMPANION_DEVICE_SERVICE, "android.companion.ICompanionDeviceManager");
        List<?> list = (List<?>) call(() -> cdm.getClass().getMethod("getAssociations", String.class, int.class)
                .invoke(cdm, FakeContext.PACKAGE_NAME, 0));
        for (Object item : list) {
            AssociationInfo info = (AssociationInfo) item;
            if (info.getDeviceMacAddress() != null && MAC.equalsIgnoreCase(info.getDeviceMacAddress().toString())) {
                return info.getId();
            }
        }
        return -1;
    }

    private interface Call {
        Object run() throws ReflectiveOperationException;
    }

    /** 反射包着的异常拆出来，日志里才看得到系统拒绝的原因。 */
    private static Object call(Call c) throws Exception {
        try {
            return c.run();
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception) {
                throw (Exception) e.getCause();
            }
            throw e;
        }
    }
}
