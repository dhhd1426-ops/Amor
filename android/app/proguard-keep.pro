# 瘦身试验的保留规则（只在 -Pslim 时生效）。原则：凡是运行时按名字找类的地方，整包留着，一个不裁。

# 缺的类不当错：不裁剪时这些类本来也不在包里（库的可选依赖），行为不变
-ignorewarnings
-keepattributes *

# 我们自己的代码，和放在源码里的第三方源码（迅雷接口、EasyTier 接口、libadb、形状库）：
# 清单里的组件、WebView 的 JS 接口、app_process 拉起的 DuoShell、书源脚本能调到的方法，都在这里面
-keep class com.fuguang.lueying.** { *; }
-keep class com.xunlei.** { *; }
-keep class com.easytier.** { *; }
-keep class io.github.muntashirakon.** { *; }
-keep class com.kyant.** { *; }

# 本机库会从 C 那边按名字回调的 Java 接口：听写、Smart Turn、磁力、下载引擎
-keep class com.k2fsa.** { *; }
-keep class ai.onnxruntime.** { *; }
-keep class org.libtorrent4j.** { *; }
-keep class com.yausername.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }

# 靠反射干活的库：下载引擎读 JSON（jackson）、无线调试配对和 SSH 的加密（bouncycastle、conscrypt、jsch）
-keep class com.fasterxml.jackson.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class org.conscrypt.** { *; }
-keep class com.jcraft.jsch.** { *; }
-keep class org.apache.commons.** { *; }
-keep class org.slf4j.** { *; }

# 书源（Legado 格式）：Rhino 跑的脚本能按名字用到这些类和它们返回的对象，脚本是用户导入的，事先看不到
-keep class org.mozilla.** { *; }
-keep class org.jsoup.** { *; }
-keep class org.seimicrawler.** { *; }
-keep class cn.wanghaomiao.** { *; }
-keep class org.antlr.** { *; }
-keep class com.jayway.jsonpath.** { *; }
-keep class net.minidev.** { *; }
-keep class org.objectweb.asm.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
