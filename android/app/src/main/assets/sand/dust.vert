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
uniform vec3 HA[6],HB[6];uniform vec4 X,E;out vec4 col;out vec2 dot_;
vec4 rnd(uint n){uvec4 v=uvec4(n,n^0x9E3779B9u,n*747796405u,n+2891336453u);v=v*1664525u+1013904223u;v.x+=v.y*v.w;v.y+=v.z*v.x;v.z+=v.x*v.y;v.w+=v.y*v.z;v^=v>>16;v.x+=v.y*v.w;v.y+=v.z*v.x;v.z+=v.x*v.y;v.w+=v.y*v.z;return vec4(v>>8)/16777215.;}
vec3 rgb(vec3 c){
  vec3 q=vec3(c.x+.3963377774*c.y+.2158037573*c.z,c.x-.1055613458*c.y-.0638541728*c.z,c.x-.0894841775*c.y-1.291485548*c.z);q=q*q*q;
  vec3 o=clamp(vec3(4.0767416621*q.x-3.3077115913*q.y+.2309699292*q.z,-1.2684380046*q.x+2.6097574011*q.y-.3413193965*q.z,-.0041960863*q.x-.7034186147*q.y+1.707614701*q.z),0.,1.);
  return mix(12.92*o,1.055*pow(o,vec3(1./2.4))-.055,step(.0031308,o));
}
float gap(vec2 c){vec2 d=(c-vec2(0.,.17))/vec2(.86,.24);return mix(mix(.50,1.,smoothstep(.35,1.25,length(d)))*mix(.72,1.,smoothstep(-.88,-.72,c.y)),1.,X.z);}
const float TAU=6.2831853;
void main(){uint n=uint(gl_VertexID);vec4 R=rnd(n),S=rnd(n+7919u),Q=rnd(n+104729u);float t=V.w,r=float(I);
  // ---- 每粒沙自己的路：自己的快慢，自己的道，时快时慢；从这边到那边铺匀，边缘才利落 ----
  float e=R.w*2.-1.,own=mix(.45,1.55,S.w)*(1.-.35*e*e),pace=F.w*own;
  float u=R.z+t*pace+.006*sin(t*(.5+.9*S.x)+S.y*TAU);
  // ---- 只有几粒会掉队：被风掀起来，打个旋，再追回去 ----
  float up=0.;vec3 fly=vec3(0.);
  if(R.y<.045){float T=7.+8.*Q.x,c=fract(t/T+Q.y),h=clamp(c/.62,0.,1.);up=sin(h*3.14159);up*=up;
    float w=Q.z*TAU+t*(.5+.7*Q.w);fly=vec3(.55*cos(w)+.25,.55*sin(w)+.45,.4*sin(w*.7))*(.05+.30*Q.w*Q.w);u-=.018*up;}
  // ---- 沙一阵一阵地涌，并成一缕一缕；只在带子里头挪，不出边 ----
  float m=t*F.w*.92,in_=1.-e*e;
  u+=.0060*sin(TAU*7.*(u-m)+e*2.+r)+.0020*sin(TAU*17.*(u-m*1.05)+e*5.+r*2.);
  e+=in_*(.060*sin(e*12.+TAU*u+r)+.022*sin(e*27.-TAU*2.*u+t*.2));
  vec4 G=rib(I,u,e);vec3 p=G.xyz+(S.xyz*2.-1.)*(.004+.42*pow(Q.w,34.));
  p+=fly*up+.003*sin(t*(1.5+2.*S.xyz)+R.xyz*TAU);
  gl_Position=put(p);float f=smoothstep(-.75,.80,p.z);
  // ---- 都是细沙，大小差不多；百里挑二稍大一丁点 ----
  float big=smoothstep(.98,1.,S.z),size=(.52+.16*S.x+.28*big)*mix(1.,E.z,.55)*mix(.92,1.06,f)*X.w;
  // 明暗跟着带子的起伏走：迎光的一面浅，背过去的一面深；成缕的深浅跟着沙往前流
  float wave=strand(u,e),lit=smoothstep(-.50,.95,G.w);
  float tone=-.10+.98*lit+.40*(wave-.5)+.44*(Q.x-.5);
  float k=gap(gl_Position.xy);
  if(S.y<X.x)gl_Position.z-=.8;                       // 留一小份后面的沙透过来，带子才不死板
  if(E.w>.5){ // 影子也是极淡的细沙攒成的，跟着沙走，没有边线
    gl_Position.xy+=vec2(.040,-.030)*(.5+.5*F.z);gl_Position.z=-.9;vec3 c=mix(HA[I],HB[I],.1);c.x-=.08;c.yz*=1.1;
    col=vec4(rgb(c),E.x*k*(1.-up)*(1.-.6*X.z));dot_=vec2(0.,1.);gl_PointSize=V.z*1.9;return;}
  col=vec4(rgb(mix(HA[I],HB[I],clamp(tone,-.25,1.1))),min(1.,E.y*mix(.74,1.02,f)*mix(.62,1.2,wave))*k*(1.-.45*X.z));
  float d=max(.9,V.z*size*mix(.88,1.,k));dot_=vec2(d,0.);gl_PointSize=d+1.5;}
