package com.easytier.jni;

/** EasyTier（LGPL-3.0）安卓库的口子，只留 DuoFar 用到的。包名和方法名是库里定死的，不能改。库由 duo-far/build.sh 编。 */
public final class EasyTierJNI {
    static { System.loadLibrary("easytier_android_jni"); }
    private EasyTierJNI() {}
    public static native int runNetworkInstance(String config);
    public static native int deleteNetworkInstance(String instanceName);
    public static native String collectNetworkInfos(int maxLength);
    public static native String getLastError();
}
