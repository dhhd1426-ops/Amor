package com.fuguang.lueying

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/*
 * 设置按钮的磨砂玻璃（高级灰；原型 WQR9jgUhunJ6crbVjrQRWb）：haze 先把身后的壁纸轻轻磨砂，再交给着色器：
 * 离边 14 以内往里折、红绿蓝错开一点，颜色压到一成半收进石墨灰，加细颗粒和左上、右下两道冷白弧光。
 * 折射算法照 Kyant AndroidLiquidGlass（Apache-2.0）。坐标一律按 44 宽的圆钮算，和屏幕密度无关。
 */
private const val GLASS = """
uniform shader content;
uniform float2 size;
uniform float dim;

float3 at(float2 p) {
    float2 q = clamp(p, float2(0.5), float2(43.5)) * size / 44.0;
    return mix(float3(content.eval(q).rgb), float3(0.055, 0.067, 0.09), 0.1);
}

half4 main(float2 xy) {
    float2 p = xy * 44.0 / size;
    float2 c = p - float2(22.0);
    float len = max(length(c), 0.001);
    float sd = len - 22.0;
    float2 n = c / len;
    float3 col = at(p);
    float e = clamp(1.0 + sd / 14.0, 0.0, 1.0);
    if (e > 0.0) {
        float2 g = normalize(n + float2(-n.y, n.x) * 0.55);
        float2 m = g * (sqrt(1.0 - e * e) - 1.0) * 21.0;
        float2 w = m * 0.3;
        float2 b = p + m;
        float3 a = float3(
            (at(b + w).r + at(b + w * 0.5).r) * 0.5,
            (at(b + w * 0.33).g + at(b - w * 0.33).g) * 0.5,
            (at(b - w * 0.5).b + at(b - w).b) * 0.5);
        a = mix(float3(dot(a, float3(0.3, 0.6, 0.1))), a, 1.1);
        col = mix(a, a * a * (3.0 - 2.0 * a) * 1.02, smoothstep(0.0, 0.5, e) * 0.7) * (1.0 - 0.5 * e * e * e);
    }
    float y = dot(col, float3(0.3, 0.59, 0.11));
    col = mix(float3(y), col, 0.15);
    float grain = fract(sin(dot(floor(p * 2.0), float2(12.9898, 78.233))) * 43758.5453) - 0.5;
    col = mix(float3(0.215, 0.22, 0.235), col, 0.3) + (0.5 - p.y / 44.0) * 0.08 + grain * 0.035;
    float rim = smoothstep(-1.3, -0.4, sd);
    float lum = dot(at(p - n * 10.0), float3(0.3, 0.6, 0.1));
    float arc = pow(abs(dot(n, normalize(float2(-0.6, -1.0)))), 3.0);
    col += rim * (0.1 + 0.578 * arc) * (0.55 + 1.1 * lum) * float3(0.97, 0.98, 1.0);
    col = mix(col, float3(0.024, 0.035, 0.055), dim * 0.85);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

/** 编不过（个别机型的驱动）就是 null，按钮照旧用实心的底。 */
internal val glassOk: Boolean by lazy { Build.VERSION.SDK_INT >= 33 && runCatching { RuntimeShader(GLASS) }.isSuccess }

/** 垫在图标下面的那一片玻璃。[dim] 是身后被压暗了多少，玻璃跟着暗。只在 [glassOk] 时用。 */
@android.annotation.SuppressLint("NewApi")
@Composable
internal fun BoxScope.GlassFace(haze: HazeState, dim: () -> Float) {
    val shader = remember { RuntimeShader(GLASS) }
    val style = HazeStyle(backgroundColor = Page.ground, tints = emptyList<HazeTint>(), blurRadius = 5.dp, noiseFactor = 0f, fallbackTint = HazeTint(Color.Transparent))
    Box(
        Modifier.matchParentSize()
            .graphicsLayer {
                if (size.width < 1f) return@graphicsLayer
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("dim", dim())
                renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
            }
            // 侧栏翻转时 haze 可能取不到背景：垫一层灰，玻璃不会空掉
            .background(Color(0xFF3A3B40))
            .hazeEffect(haze, style),
    )
}
