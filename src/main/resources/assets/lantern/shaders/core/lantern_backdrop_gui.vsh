#version 150

// 液态玻璃：按 GUI 位姿画一个矩形，片元着色器自己用 gl_FragCoord 换算位置
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
