#version 150

// 毛玻璃模糊各遍共用：全屏四边形的 0–1 坐标直接换算成裁剪坐标，不用投影矩阵
in vec3 Position;

out vec2 texCoord;

void main() {
    gl_Position = vec4(Position.xy * 2.0 - 1.0, 0.0, 1.0);
    texCoord = Position.xy;
}
