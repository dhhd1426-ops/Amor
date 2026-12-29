layout(location=0) in vec4 sA;
uniform float uHid; uniform vec3 uBg; uniform vec4 uFine; uniform vec3 uHue[12]; out vec4 v;        // uFine：粒径，浓淡，静音时淡下去多少
void main(){ uint n=uint(gl_VertexID); vec4 R=rnd(n+104729u),S0=rnd(n),Q0=rnd(n+7919u); vec3 q=turn(sA.xyz)+vec3(0.,0.,.10); float k=1./(1.-q.z*.2),gu; int rb=int(n%6u); gl_Position=cam(q);
  float far=smoothstep(-.75,.80,q.z),lone=smoothstep(.012,.10,pow(Q0.w,14.)*.30);
  vec2 sq=seat(n,rb,uClock,gu); vec3 m=turn(normalize(tb(uNor,rb,sq)+1e-5)),eye=normalize(vec3(-q.xy,5.-q.z)),dk=uHue[rb*2],lt=uHue[rb*2+1]; float fc=dot(m,eye),fr=smoothstep(-.10,.10,fc),ed=1.-abs(fc); m*=fc<0.?-1.:1.;
  float t=clamp(.30+.66*dot(m,normalize(vec3(-.62,.62,.48)))+.20*(R.y-.5)+.62*(gu-.45),0.,1.);
  vec3 A=mix(mix(dk*dk*.95,dk,smoothstep(0.,.42,t)),lt,smoothstep(.40,.92,t)),B=mix(dk*dk*.42+vec3(.05,.03,.11),mix(dk,vec3(.30,.26,.44),.42)*.80,smoothstep(0.,.62,t)); B=mix(B,mix(lt,vec3(.62,.58,.74),.5),smoothstep(.72,1.05,t)*.7);
  vec3 c=mix(B,A,fr); c=mix(c,c*c*1.02,.40*smoothstep(.62,.97,ed)); c+=vec3(1.,.90,.86)*pow(max(dot(m,normalize(normalize(vec3(-.35,.80,.75))+eye)),0.),26.)*(.10+.55*step(.93,S0.x))*mix(.5,1.,fr);
  float a=mix(.70,1.,fr)*(.72+.5*R.z)*(.15+1.25*gu); if(uHid>.5){ a*=.42; c=mix(c,uBg,.14); }
  c=mix(c,vec3(.62,.60,.59)+.35*(c-.5),uFine.z*.45);
  gl_PointSize=max(1.,uFine.x*k*(.82+.40*R.x)*(.80+.42*gu)); v=vec4(c,min(1.,uFine.y*mix(.74,1.12,far)*a)*(1.-.35*lone)*(1.-.30*uFine.z)); }
