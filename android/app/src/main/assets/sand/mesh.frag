#version 300 es
precision highp float; precision highp int; precision highp sampler2D;
uniform sampler2D T;   // 六条带子此刻的形状：xyz 位置，w 受光（负得多是背面、暗面）
uniform vec4 V;   // 画布宽高（像素）、每 dp 多少像素、沙走过的时间
uniform vec2 Z;   // 横竖各放大多少（dp）
vec4 tx(int r,int a,int b){return texelFetch(T,ivec2(a&511,r*17+b),0);}
vec4 rib(int r,float u,float v){float a=fract(u)*512.,b=clamp(v*8.+8.,0.,16.);int i=int(a),j=min(int(b),15);a-=float(i);b-=float(j);
  return mix(mix(tx(r,i,j),tx(r,i+1,j),a),mix(tx(r,i,j+1),tx(r,i+1,j+1),a),b);}
uniform int I;      // 画的是哪条带子
uniform vec4 F;     // 这一层：横、竖偏多少，放大多少，沙流多快
vec4 put(vec3 p){float k=1./(1.-p.z*.2);return vec4((p.xy*k*F.z+F.xy)*Z*2.*V.z/V.xy,-p.z*.4,1.);}
// 一缕一缕的浓淡，跟着沙往前流；沙粒和沙缝里的底用同一个，才合得上
float strand(float u,float e){float m=V.w*F.w*.92,r=float(I),s=6.2831853;return .5+.30*sin(e*11.+s*(u+3.*(u-m))+r)+.20*sin(e*23.+s*(-2.*u+8.*(u-m*1.05))+r*2.);}
in vec4 col;in vec2 ed;out vec4 o;uniform vec4 E;
void main(){float w=strand(ed.x,ed.y);o=vec4(col.rgb,E.w*col.a*mix(.45,1.55,w)*smoothstep(0.,.24,1.-abs(ed.y)+.12*(w-.5)));}
