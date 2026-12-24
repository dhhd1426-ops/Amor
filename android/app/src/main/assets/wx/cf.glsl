#version 300 es
precision mediump float;uniform sampler2D P;in highp vec2 uv;in float lit;out vec4 O;void main(){vec4 c=texture(P,uv,-.4);O=vec4(c.rgb*lit,c.a);}