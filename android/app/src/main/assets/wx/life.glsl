precision highp float;uniform vec2 R;uniform float T,k,hz,star,road,s,dim,car,jx,nite,boat;uniform vec3 tint;uniform vec4 at,hot;uniform sampler2D A,B,MK,N,O;
float tx(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return texture2D(N,(i+f+.5)/256.).r;}
float fbn(vec2 p){return tx(p)*.5+tx(p*2.03+7.)*.27+tx(p*4.1+3.)*.15+tx(p*8.3+11.)*.08;}
vec3 h3(vec2 p){vec3 q=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973));q+=dot(q,q.yzx+33.33);return fract((q.xxy+q.yzz)*q.zyx);}
vec3 pic(vec2 v){return mix(texture2D(A,v).rgb,texture2D(B,v).rgb,k);}
vec3 land(vec2 u,out float a){float y=(u.y-hz)*640.;vec2 v=vec2(.5+(u.x-.5)/1.16,min(.996,(314.+max(y,0.)*.985)/752.));
 vec2 w=vec2(.045,(fbn(vec2(u.x*3.,u.y*4.)+T*.02)-.5)*.010);float p=fract(T*.045),q=fract(T*.045+.5);vec3 c=mix(pic(v-w*(p-.5)),pic(v-w*(q-.5)),abs(1.-2.*p));
 if(star>.01){float dk=1.-smoothstep(.20,.45,dot(c,vec3(.3,.59,.11)));for(int i=0;i<3;i++){float f=float(i),z=15.+f*17.;vec2 g=u*vec2(2.,1.)*z+f*17.;vec3 h=h3(floor(g)+f*41.);vec2 o=(fract(g)-.2-h.xy*.6)*R.y/z/(R.y/300.);float m=pow(h3(floor(g)+9.7+f).x,6.);float tw=.7+.3*sin(T*(2.+h.x*4.)+h.y*50.);
   c+=step(h.z,.5)*star*dk*tw*mix(vec3(.72,.84,1.),vec3(1.,.86,.70),h.y)*(exp(-dot(o,o)/(.5+m*1.2))*(.16+1.2*m));}}
 c+=texture2D(O,u).rgb;
 vec2 g=vec2(u.x,clamp(y,.5,303.)/752.);a=texture2D(MK,g).r*step(y,303.);vec3 f=pic(g);f*=1.-.16*(1.-nite)*smoothstep(.40,.66,fbn(vec2(u.x*2.4-T*.09,u.y*5.)+3.));f+=f*texture2D(O,vec2(u.x,min(.96,u.y+.25)),4.).rgb*1.6;c=mix(c,f,a);
 vec3 mc=pic(vec2(.5,24./752.))*1.1+.02;float h=u.y-hz;c=mix(c,mc,clamp(smoothstep(.34,.74,fbn(vec2(u.x*3.6-T*.05,h*13.+T*.015)))*exp(-max(h,0.)*14.)*.55*step(0.,h),0.,.7));return c;}
float rx(float d){d=max(d,0.);return .545+.30*d*d+.17*sin(5.4*sqrt(d)+.55)*pow(d,.75);}
void main(){vec2 u=gl_FragCoord.xy/R,p0=u;float a;vec3 c;
 if(u.y>=hz)c=land(u,a);
 else if(road<.5){float dw=hz-u.y,z=1./(dw+.018);float A1=tx(vec2(u.x*z*.62+T*.35,z*1.5+T*.9))-.5,b=tx(vec2(u.x*z*1.7-T*.5,z*4.3+T*1.6))-.5,e=tx(vec2(u.x*z*4.4+T*.8,z*10.+T*2.4))-.5;float sl=A1*.55+b*.32+e*.18;
  // 船后面拖着的人字水纹
  if(boat>-.5){vec2 q=vec2((boat-u.x)*2.,u.y-.135);if(q.x>-.04){float w=exp(-q.x*2.1)*smoothstep(-.04,.06,q.x);sl+=w*.55*sin((abs(q.y)*3.4-q.x*.55)*52.+T*2.4)*smoothstep(.10+q.x*.32,.0,abs(q.y)*2.6-q.x*.12);}}
  vec2 r=vec2(u.x+sl*(.008+dw*.10)*.55,hz+dw*1.05+sl*(.02+dw*.5)*.40);r.y=max(r.y,hz+.003);vec3 f=land(r,a);
  float F=clamp(.93-dw*1.25-sl*.5,.2,1.);vec3 dp=pic(vec2(.5,12./752.))*vec3(.45,.75,.85)*.55;c=mix(dp,f*vec3(.94,.98,1.),F);
  c=mix(c,pic(vec2(.5,320./752.))*.95,smoothstep(.020,.0,dw)*.16);}
 else{float d=(hz-u.y)/hz,z=1./(d+.045);vec3 g0=pic(vec2(.12+.76*fract(u.x*.5+.1),mix(16.,34.,tx(vec2(u.x*z*3.,z*7.)))/752.));vec3 am=pic(vec2(.5,170./752.))*.62;
  float ld=log(d+.05);float n=fbn(vec2((u.x-.5)*7./(d+.16)+3.,ld*5.)),n2=fbn(vec2((u.x-.5)*46./(d+.16),ld*13.));c=mix(g0,vec3(dot(g0,vec3(.33))),.45)*vec3(.80,.92,.82)*(.18+1.05*n*smoothstep(.18,.70,n2+.18*n)+.35*n2)*mix(1.05,.80,d);
  float xc=rx(d),w=.150*d+.0035,sl=(rx(d+.01)-rx(d-.01))/(.02*hz)*2.,nm=1./sqrt(1.+sl*sl);float x=(u.x-xc)*2.*nm,wd=w;float ln=x/wd;
  float edge=smoothstep(1.12,1.0,abs(ln)+(n2-.5)*.10);vec3 as=pic(vec2(.5,330./752.))*.10+am*.22;as*=.85+.25*n2;c=mix(c,as,edge);
  c+=edge*smoothstep(.030,.012,abs(abs(ln)-.93))*.30*pic(vec2(.5,360./752.))*smoothstep(.02,.2,d);
  float q=pow(1.-d,1.55),px=1.4/R.y/wd;vec3 L=vec3(0.);
  // 长曝光：来车的白光、去车的红光，各四五缕
  for(int i=0;i<9;i++){float f=float(i),sd=i<4?-1.:1.;float o=sd*(.30+.12*mod(f,4.5))+(tx(vec2(d*9.+f*7.,f*3.))-.5)*.10;float e=abs(ln-o);float br=.55+.75*tx(vec2(d*5.+f*11.-T*.55*sd,f*5.));float r=max(.012,px*.7);
   L+=(sd<0.?vec3(1.,.86,.60):vec3(1.,.17,.09))*(exp(-e*e/(r*r))*1.05+exp(-e*7.)*.085)*br*step(abs(ln),1.6);}
  L*=car*mix(.25,1.,nite)*smoothstep(.0,.04,d);L+=c*tint*(1.-edge)*exp(-max(0.,abs(ln)-1.)*.9)*1.5*nite;
  // 自己走的那一条
  float in1=step(hot.x,q)*step(q,hot.y);vec3 me=mix(tint,vec3(1.,.30,.14),in1);float r=max(.045,px*1.1),e=abs(ln-.02),drawn=smoothstep(jx+.01,jx-.01,q);float past=step(q,s);
  L+=me*drawn*(exp(-e*e/(r*r))*mix(.95,1.9,past)+exp(-e*3.4)*mix(.16,.42,past));
  for(int i=0;i<4;i++){float v=i==0?at.x:i==1?at.y:i==2?at.z:at.w;if(v<0.)continue;float y=1.-pow(v,1./1.55);vec2 m=vec2((u.x-rx(y))*2.,(u.y-hz*(1.-y)));float z0=.006+.020*y;L+=vec3(1.)*drawn*(smoothstep(z0,z0*.6,length(m))*1.4+exp(-length(m)/z0*.9)*.35);}
  {float y=1.-pow(clamp(s,0.,1.),1./1.55);vec2 m=vec2((u.x-rx(y))*2.,u.y-hz*(1.-y));float z0=.010+.030*y;L+=mix(me,vec3(1.),.6)*(smoothstep(z0,z0*.5,length(m))*2.+exp(-length(m)/z0*.55)*.8)*smoothstep(0.,.02,s);}
  c=1.-(1.-clamp(c,0.,1.))*exp(-L*1.15);c=mix(c,am,exp(-d*13.)*.85);}
 if(road>.5&&u.y>=hz){c=mix(c,pic(vec2(.5,170./752.))*.62,exp(-(u.y-hz)*30.)*.85);vec2 m=vec2((u.x-rx(0.))*2.,u.y-hz-.004);float l=length(m);c=1.-(1.-c)*exp(-vec3(1.,.72,.40)*(exp(-l*16.)*.75+exp(-l*70.)*1.6)*mix(.4,1.,nite));}
 float l=dot(c,vec3(.3,.59,.11));c=mix(c,mix(vec3(l),c,.35)*vec3(.40,.44,.54),dim);
 gl_FragColor=vec4(c+(h3(gl_FragCoord.xy).x-.5)/160.,1.);}