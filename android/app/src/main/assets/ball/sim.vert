layout(location=0) in vec4 sA; layout(location=1) in vec4 sB;                 // 位置，握住的程度 | 速度
uniform float uDt; uniform vec4 uDo; uniform vec4 uPoke; uniform sampler3D uCurl;   // uDo：重新开场，从第几粒起是刚放进来的，松一下
out vec4 oA; out vec4 oB;
void main(){ uint n=uint(gl_VertexID); vec4 R=rnd(n),Q=rnd(n+7919u),D=rnd(n+50021u); vec3 x=sA.xyz,v=sB.xyz; float g=sA.w,sr=fract(R.y*17.31+Q.x),stay=sr<.74?mix(.66,1.,sr/.74):.16+.4*(sr-.74);
  int rb=int(n%6u);
  float gu; vec2 q=seat(n,rb,uClock,gu); vec3 ball=tb(uRib,rb,q); float ov=abs(q.y*2.-1.)-1.; if(ov>0.) ball+=(ball-tb(uRib,rb,vec2(q.x,q.y>.5?.92:.08)))*ov*6.2;
  ball+=normalize(tb(uNor,rb,q)+1e-5)*((R.y-.5)*.018+(1.-stay)*.028*sin(uClock*.9+Q.y*6.283+x.y*7.))+(Q.xyz*2.-1.)*pow(Q.w,14.)*.30;
  ball*=uSz;
  if(uDo.x>.5||float(n)>=uDo.y){ x=ball; v=vec3(0.); g=1.; }      // 点开就是成形的沙球
  if(uDo.z>.0){ g=min(g,1.-uDo.z*(.35+.45*D.x)); v+=normalize(x+(D.xyz-.5)*.3)*uDo.z*(.25+1.5*D.y*D.y*D.y); }   // 打断：松一口气，再合上
  g=min(1.,g+uDt*1.7); float h=max(g,0.),K=(h*h*230.+14.*(1.-h))*max(.12,stay*stay); vec3 to=ball;
  float C=1.75*sqrt(K),fr=1.-h*h; vec3 F=(to-x)*K; float L=length(F),cap=14.+h*h*h*62.; if(L>cap) F*=cap/L;
  if(fr>.001){ vec3 w=.50*texture(uCurl,x*.30+vec3(.011,-.016,.013)*uClock).xyz+.26*texture(uCurl,x*.9+vec3(-.020,.027,.018)*uClock+.37).xyz; w-=x*.5*smoothstep(.8,1.4,length(x.xy)); float kd=3.*fr; F+=kd*w; C+=kd; }
  if(uPoke.z>0.){ vec2 e=turn(x).xy-uPoke.xy; float d=dot(e,e),r2=.03+.09*R.x; if(d<r2){ float w=(1.-d/r2)*uPoke.z*12.; e*=w/(sqrt(d)+.04); F+=vec3(e,w*.35)*uRot; if(g>.35) g-=uDt*2.*uPoke.z; } }
  v=(v+F*uDt)/(1.+uDt*C); x+=v*uDt; oA=vec4(x,g); oB=vec4(v,1.); }
