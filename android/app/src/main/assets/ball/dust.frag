#version 300 es
precision highp float; in vec4 v; out vec4 o;
void main(){ vec2 p=gl_PointCoord*2.-1.; float d=dot(p,p); o=vec4(v.rgb*(1.03-.10*dot(p,vec2(.6,.8))),v.a*(1.-smoothstep(.75,1.35,d))); }
