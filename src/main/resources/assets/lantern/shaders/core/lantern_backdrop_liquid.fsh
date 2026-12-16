#version 150

// 液态玻璃（backdrop-filter: liquid-glass）：按圆角矩形的距离场算覆盖率与边缘法线，
// 折射带内向内偏移取样模糊后的世界画面（三个通道偏移不同 = 色散），再叠边缘高光。
// 长度都是主画面物理像素、y 自上而下，参数由 LiquidShape 算好；
// NeoForge 1.21.10 / 1.21.11 的 shaders/backdrop/liquid.fsh 是同一套算法
uniform sampler2D Sampler0;

uniform vec4 Rect;   // 左上 x, y，宽，高
uniform vec4 Shape;  // 圆角，折射带宽，边缘位移，色散比例
uniform vec4 Look;   // 高光倍数，高光宽度，内部提亮
uniform vec4 Target; // 主画面宽，高

out vec4 fragColor;

float roundBox(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

// 距离场梯度方向（朝外）
vec2 roundBoxNormal(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    vec2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? vec2(1.0, 0.0) : vec2(0.0, 1.0));
    return vec2(p.x < 0.0 ? -n.x : n.x, p.y < 0.0 ? -n.y : n.y);
}

// 屏幕像素（y 自上而下）→ 纹理坐标（自下而上）
vec2 toUv(vec2 screen) {
    return clamp(vec2(screen.x / Target.x, 1.0 - screen.y / Target.y), 0.0, 1.0);
}

vec4 liquid(vec2 local) {
    vec2 halfSize = Rect.zw * 0.5;
    vec2 p = local - halfSize;
    float radius = min(Shape.x, min(halfSize.x, halfSize.y));
    float d = roundBox(p, halfSize, radius);
    float coverage = clamp(0.5 - d, 0.0, 1.0);
    if (coverage <= 0.0) return vec4(0.0);
    float depth = max(-d, 0.0);
    vec2 n = roundBoxNormal(p, halfSize, radius);
    // 边缘是凸面：越靠外弯得越厉害，到折射带内侧平滑降到 0
    float t = Shape.y > 0.0 ? clamp(1.0 - depth / Shape.y, 0.0, 1.0) : 0.0;
    vec2 offset = -n * (1.0 - sqrt(1.0 - t * t)) * Shape.z;
    vec2 screen = Rect.xy + local;
    vec3 color = vec3(
        texture(Sampler0, toUv(screen + offset * (1.0 + Shape.w))).r,
        texture(Sampler0, toUv(screen + offset)).g,
        texture(Sampler0, toUv(screen + offset * (1.0 - Shape.w))).b
    ) * (1.0 + Look.z);
    // 高光：光从左上来，左上与右下最亮、另外两侧的折射带略暗（斜面感）；贴边一道细边，折射带里一层淡光
    float lit = pow(abs(dot(n, vec2(-0.70710678))), 2.0);
    float rim = 1.0 - smoothstep(0.0, Look.y, depth);
    float bevel = t * t;
    color *= 1.0 - bevel * 0.12 * (1.0 - lit) * min(Look.x, 1.0);
    float light = (rim * (0.15 + 0.85 * lit) + bevel * 0.2 * lit) * Look.x;
    color = mix(color, vec3(1.0), clamp(light * 0.75, 0.0, 1.0));
    return vec4(min(color, vec3(1.0)), coverage);
}

void main() {
    vec4 color = liquid(vec2(gl_FragCoord.x, Target.y - gl_FragCoord.y) - Rect.xy);
    if (color.a <= 0.0) {
        discard;
    }
    fragColor = color;
}
