# 瘦身对照报告

## 一、体积

| | 原版 | 瘦身版 | 差 |
|---|---|---|---|
| 安装包 | 161.8 MB | 143.8 MB | −17.9 MB（11.1%） |
| 本机库（lib） | 58.5 MB | 58.5 MB | 一样 |
| 程序代码（dex） | 51.2 MB | 33.3 MB | -17.9 MB |
| 素材（assets/） | 17.4 MB | 17.4 MB | 一样 |
| 素材（assets/duo） | 8.0 MB | 8.0 MB | 一样 |
| 素材（assets/turn） | 7.5 MB | 7.5 MB | 一样 |
| 素材（assets/whale） | 6.9 MB | 6.9 MB | 一样 |
| 素材（assets/wx） | 4.8 MB | 4.8 MB | 一样 |
| 界面资源（res） | 4.6 MB | 4.6 MB | 一样 |
| 其他 | 1.3 MB | 1.3 MB | +0.0 MB |
| 素材（assets/illust） | 0.8 MB | 0.8 MB | 一样 |
| 素材（assets/sherpa） | 0.5 MB | 0.5 MB | 一样 |
| 素材（assets/dexopt） | 0.0 MB | 0.0 MB | -0.0 MB |
| 装到手机后大约占用（解压后合计） | 223.3 MB | 205.3 MB | −17.9 MB |

## 二、素材、本机库、界面资源、清单：逐个文件比指纹

共 671 个文件，671 个逐字节相同。
- `AndroidManifest.xml`：相同
- `resources.arsc`：相同

## 三、代码：裁掉了什么

原版 39451 个类，瘦身版 30709 个，裁掉源码里的类 7858 个（dex 从 51.2 MB 到 33.3 MB）。

| 被裁的包 | 类数 |
|---|---|
| androidx.compose | 1855 |
| com.google | 1696 |
| androidx.media3 | 709 |
| androidx.core | 699 |
| kotlinx.coroutines | 481 |
| androidx.appcompat | 250 |
| kotlinx.serialization | 225 |
| androidx.window | 176 |
| androidx.fragment | 155 |
| androidx.webkit | 130 |
| androidx.lifecycle | 120 |
| kotlin.jvm | 86 |
| androidx.annotation | 81 |
| kotlin.collections | 75 |
| androidx.collection | 73 |
| androidx.activity | 72 |
| androidx.savedstate | 60 |
| androidx.emoji2 | 55 |
| androidx.vectordrawable | 47 |
| org.jetbrains | 42 |
| kotlin.io | 42 |
| kotlin.time | 42 |
| sh.calvin | 39 |
| kotlin.reflect | 38 |
| kotlin.sequences | 35 |

编译器合成的类（不是源码里的类，两边生成方式不同，不逐个对）：原版 9591 个，瘦身版 8691 个。

R8 垫的系统类占位 16 个（手机系统里有同名类时不会用到）：android.accessibilityservice.AccessibilityService$TakeScreenshotCallback、android.accessibilityservice.TouchInteractionController$Callback、android.media.LoudnessCodecController$OnLoudnessCodecUpdateListener、android.media.MediaDrmThrowable、android.media.MediaRouter2$ControllerCallback、android.media.MediaRouter2$RouteCallback、android.media.Spatializer$OnSpatializerStateChangedListener、android.telephony.TelephonyCallback、android.telephony.TelephonyCallback$DisplayInfoListener、android.text.SegmentFinder、android.view.Choreographer$VsyncCallback、android.view.ScrollCaptureCallback、android.view.WindowInsetsAnimation$Callback、android.view.translation.ViewTranslationCallback、android.window.OnBackAnimationCallback、android.window.OnBackInvokedCallback

## 四、说好整包留着的：一个类都不能少

| 包 | 原版 | 瘦身版 | |
|---|---|---|---|
| com.fuguang.lueying | 3041 | 3041 | 一样 |
| com.xunlei | 25 | 25 | 一样 |
| com.easytier | 1 | 1 | 一样 |
| io.github.muntashirakon | 37 | 37 | 一样 |
| com.kyant | 20 | 20 | 一样 |
| com.k2fsa | 123 | 123 | 一样 |
| ai.onnxruntime | 66 | 66 | 一样 |
| org.libtorrent4j | 570 | 570 | 一样 |
| com.yausername | 75 | 75 | 一样 |
| com.fasterxml.jackson | 842 | 842 | 一样 |
| org.bouncycastle | 6254 | 6254 | 一样 |
| org.conscrypt | 309 | 309 | 一样 |
| com.jcraft.jsch | 327 | 327 | 一样 |
| org.apache.commons | 701 | 701 | 一样 |
| org.slf4j | 55 | 55 | 一样 |
| org.mozilla | 460 | 460 | 一样 |
| org.jsoup | 275 | 275 | 一样 |
| org.seimicrawler | 88 | 88 | 一样 |
| cn.wanghaomiao | 2 | 2 | 一样 |
| org.antlr | 220 | 220 | 一样 |
| com.jayway.jsonpath | 203 | 203 | 一样 |
| net.minidev | 107 | 107 | 一样 |
| org.objectweb.asm | 38 | 38 | 一样 |
| okhttp3 | 317 | 317 | 一样 |
| okio | 107 | 107 | 一样 |

## 五、本机库的入口（native 方法）

原版 4268 个，瘦身版 4268 个，少了 0 个。

## 结论

「必须一样」的项目全部对上。
