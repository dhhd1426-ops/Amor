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
uniform vec3 HA[6],HB[6];uniform vec4 X,E;out vec4 col;out vec2 ed;
vec3 rgb(vec3 c){
  vec3 q=vec3(c.x+.3963377774*c.y+.2158037573*c.z,c.x-.1055613458*c.y-.0638541728*c.z,c.x-.0894841775*c.y-1.291485548*c.z);q=q*q*q;
  vec3 o=clamp(vec3(4.0767416621*q.x-3.3077115913*q.y+.2309699292*q.z,-1.2684380046*q.x+2.6097574011*q.y-.3413193965*q.z,-.0041960863*q.x-.7034186147*q.y+1.707614701*q.z),0.,1.);
  return mix(12.92*o,1.055*pow(o,vec3(1./2.4))-.055,step(.0031308,o));
}
float gap(vec2 c){vec2 d=(c-vec2(0.,.17))/vec2(.86,.24);return mix(mix(.50,1.,smoothstep(.35,1.25,length(d)))*mix(.72,1.,smoothstep(-.88,-.72,c.y)),1.,X.z);}
// 画两遍。头一遍不上色，只记下带子哪一面在前，折到后面去的沙被挡住，翻身的地方才干净；
// 第二遍给沙缝垫一层很薄的同色底，明暗跟着起伏走，形就立住了
void main(){int q=gl_VertexID/6,k=gl_VertexID%6,a=q%256,b=q/256;a+=(k==1||k==2||k==4)?1:0;b+=(k==2||k==4||k==5)?1:0;
  float v=float(b)/8.-1.;vec4 p=rib(I,float(a)/256.,v);gl_Position=put(p.xyz);gl_Position.z+=.012*(1.-E.w);ed=vec2(float(a)/256.,v);
  float lit=smoothstep(-.50,.95,p.w);col=vec4(rgb(mix(HA[I],HB[I],.08+.95*lit)),E.x*mix(.75,1.05,smoothstep(-.75,.80,p.z))*gap(gl_Position.xy)*(1.-.45*X.z));}
