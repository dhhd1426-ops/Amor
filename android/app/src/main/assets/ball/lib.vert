#version 300 es
precision highp float; precision highp int; precision highp sampler3D;
uniform float uClock,uD[6],uV[6],uSz; uniform sampler2D uRib,uNor; uniform mat3 uRot; uniform vec4 uView;   // uSz：球的大小；uView：半径，画布宽高，球心
vec4 rnd(uint n){ uvec4 v=uvec4(n,n^0x9E3779B9u,n*747796405u,n+2891336453u); v=v*1664525u+1013904223u; v.x+=v.y*v.w; v.y+=v.z*v.x; v.z+=v.x*v.y; v.w+=v.y*v.z; v^=v>>16; v.x+=v.y*v.w; v.y+=v.z*v.x; v.z+=v.x*v.y; v.w+=v.y*v.z; return vec4(v>>8)/16777215.; }
vec3 tb(sampler2D t,int r,vec2 q){ q=vec2(fract(q.x)*96.,clamp(q.y,0.,1.)*10.); ivec2 i=min(ivec2(q),ivec2(95,9)); vec2 f=q-vec2(i); int o=r*97+i.x;
  return mix(mix(texelFetch(t,ivec2(i.y,o),0).xyz,texelFetch(t,ivec2(i.y,o+1),0).xyz,f.x),mix(texelFetch(t,ivec2(i.y+1,o),0).xyz,texelFetch(t,ivec2(i.y+1,o+1),0).xyz,f.x),f.y); }
vec2 seat(uint id,int rb,float t,out float g){ vec4 R=rnd(id),Q=rnd(id+7919u); float ln=min(floor(R.w*5.),4.),b=float(rb)*1.7+ln*2.3,s0=R.z;
  float s=s0+uD[rb]+.022*sin(t*.47+b)+.020*sin(t*(.5+.6*Q.x)+Q.y*6.283)+.012*sin(s0*31.4159+t*.8+b);
  float v0=(ln+.5+(R.x-.5)*1.35)/5.*2.-1.,v=clamp(v0+(.085*sin(s*18.85-t*.7+b)+.05*sin(s*43.98+t*.9+v0*4.))*(1.-v0*v0*.8),-1.,1.);
  if(Q.z<.075){ float fl=max(0.,sin(s*25.13-t*1.3+Q.w*5.)-.72)*2.6*Q.x*Q.x; v=(R.w<.5?-1.:1.)*(.97+.42*fl); }
  float ph=fract(s0*3.+float(rb)*.37+.16*v0+.07*sin(v0*7.+b)+.05*(Q.w-.5)),h=mix(1.-ph,ph,smoothstep(-.035,.035,uV[rb]));
  g=mix(.62,1.12*pow(h,2.3)*(1.-smoothstep(.92,1.,h)),smoothstep(0.,.05,abs(uV[rb]))); return vec2(s,v*.5+.5); }
vec3 turn(vec3 p){ return uRot*p; }
vec4 cam(vec3 q){ float k=1./(1.-q.z*.2); return vec4(q.x*k*uView.x*2./uView.y,(q.y*k*uView.x+uView.w)*2./uView.z,clamp(-q.z*.45,-.99,.99),1.); }
