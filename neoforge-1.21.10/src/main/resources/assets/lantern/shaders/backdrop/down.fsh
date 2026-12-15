#version 330

// dual Kawase 降采样：中心 4 份 + 四个对角各 1 份，偏移按源纹素算；输出不透明。
// 顶点着色器用原版 core/screenquad
uniform sampler2D InSampler;

layout(std140) uniform BackdropConfig {
    vec4 Params; // x = 偏移
};

in vec2 texCoord;

out vec4 fragColor;

void main() {
    vec2 h = Params.x * 0.5 / vec2(textureSize(InSampler, 0));
    vec3 sum = texture(InSampler, texCoord).rgb * 4.0;
    sum += texture(InSampler, texCoord - h).rgb;
    sum += texture(InSampler, texCoord + h).rgb;
    sum += texture(InSampler, texCoord + vec2(h.x, -h.y)).rgb;
    sum += texture(InSampler, texCoord - vec2(h.x, -h.y)).rgb;
    fragColor = vec4(sum / 8.0, 1.0);
}
