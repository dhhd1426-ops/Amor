# mpkg 格式实测（2026-11-21）

样本 `222.mpkg`（21.5 MB，创意工坊 2602517351「Balloon」）拆出来的结论。

## 容器
- 开头 `uint32 长度(8)` + `PKGM0014`，之后和桌面的 `PKGV` 一样：`uint32 文件数`，逐条 `uint32 名字长度 + 名字(UTF-8) + uint32 偏移 + uint32 长度`，偏移从表头结束处算起。不是 zip，没有整体压缩。
- 名字里有非 ASCII，一律按 UTF-8；解包时校验路径不能跳出目标目录。

## 里面有什么
- `project.json`（title、type=scene、preview）、`preview.jpg`、`scene.json`。
- `models/*.json` → `materials/*.json` → `materials/*.tex`；`effects/**/effect.json`；`shaders/**/*.frag|.vert`。
- 着色器是 GLSL 源码，官方自带效果和创意工坊效果都打进包里。
- 包里没有、要引擎提供的：`genericimage2` 着色器、`common.h` / `common_blending.h` / `common_composite.h`、`util/white`、`util/noise`、`models/util/solidlayer.json`、`models/util/composelayer.json`、系统字体。

## 贴图 TEX
- `TEXV0005\0` `TEXI0001\0`，偏移 18 起 7 个 int32：format、flags、texW、texH、imgW、imgH、未知；偏移 46 `TEXB0003\0`，然后 imageCount、freeImageFormat(-1)、mipCount，每级 mip：w、h、isLZ4、解压后大小、数据大小、数据。
- 样本全是 LZ4 块压缩的原始像素：format 0 = RGBA8888，8 = RG88，9 = R8；只有 1 级 mip。
- 最大 3840×2160（单张 33 MB 显存），手机上按屏幕缩小后再上传。

## 场景
- 正交相机 3840×2160，origin 是图层中心，y 轴向上；图层按数组顺序从下往上画。
- 图像层 + 效果链：shake、waterwaves（带遮罩）、blur（4 个 pass，用 `_rt_imageLayerComposite_<id>_b` 中间目标）、Simple_Audio_Bars（频谱 16/32/64 段）、distortion_glitch。
- solidlayer（纯色半透明）、composelayer（取下面已画好的画面再套效果）。
- 文字层（时钟、日期）的内容由 SceneScript（ES 模块，`createScriptProperties`、`export function update`）每帧给出。
- 着色器方言：`texSample2D`、`frac`、`saturate`、`mul`、`lerp`、`atan2`、`CAST3/4`；`// [COMBO]` 注释声明开关；uniform 行尾注释里的 `"material":"名字"` 对应 scene.json 的 `constantshadervalues`。
- 引擎提供的 uniform：`g_Time`、`g_ModelViewProjectionMatrix`、`g_TextureNResolution`、`g_AudioSpectrum16/32/64Left/Right`。
- 用户属性：`{"user":"名字","value":…}` 取属性当前值；`{"user":{"name","condition"}}` 是布尔条件；材质 `usershadervalues` 是「参数名 → 属性名」。
