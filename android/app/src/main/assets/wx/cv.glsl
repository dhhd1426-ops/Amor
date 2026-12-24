#version 300 es
precision highp float;uniform vec2 AT,AM;uniform float T;uniform vec4 a,m0,m1,CR,Gv;uniform vec2 p0;uniform int Kd;out vec2 uv;out float lit;
float wind(float t){return .55*sin(t)+.28*sin(t*1.73+1.3)+.17*sin(t*2.61+4.);}
vec2 rot(vec2 v,float r){float c=cos(r),s=sin(r);return vec2(v.x*c-v.y*s,v.x*s+v.y*c);}
void main(){int q=gl_VertexID/6,k=gl_VertexID%6;vec2 c=vec2(q%8,q/8)+vec2(k==1||k==2||k==4?1:0,k==2||k==4||k==5?1:0);c/=vec2(8.,14.);vec2 p=p0+c*a.zw;uv=(a.xy+c*a.zw)/AT;lit=1.;
 vec2 v=m0.xy;float l=m0.z,m=m0.w*AM.x,f=m1.y;vec2 d=p-v;float push=.5+.5*wind(T*.37+v.x*.0022);
 if(Kd==2)p=v+rot(d,m*(wind(T*f+v.x*.02+v.y*.03)*.75+push*.25-.12));
 if(Kd==3||Kd==4){float y=clamp(-d.y/l,0.,1.35),b=wind(T*f*.8+v.x*.006);float s=Kd==4?b*.55-push*.75+.2:b;if(Kd==4)s+=.16*wind(T*f*1.5+v.x*.02+y*1.1);
  float x=m*l*y*y*s;p.x+=x;p.y+=x*x/(l*2.)*1.2+(Kd==4?-x*.16*y:0.);if(Kd==4)lit=1.-s*.09*y;}
 if(Kd==5){float s=v.x*.7+v.y,e=.6+.4*fract(s*.137);vec2 o=vec2(58.*sin(T*.15*e+s),15.*sin(T*.31*e+s*1.7));float w=.70+.42*sin(T*(5.+2.4*e)+s);w=mix(1.,w,smoothstep(-.4,.5,sin(T*.45+s)));p=v+vec2(d.x,d.y*w)+o;}
 if(Gv.w>0.&&m1.z>0.)p=Gv.xy+rot(p-Gv.xy,Gv.z*wind(T*.8+.4)+Gv.z*.5*(push-.5));
 vec2 u=(p-CR.xy)/CR.zw;if(AM.y<0.)u.x=1.-u.x;gl_Position=vec4(u.x*2.-1.,1.-u.y*2.,0,1);}