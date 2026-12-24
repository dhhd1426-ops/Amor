precision highp float;uniform vec2 R;uniform float T,rain,ice,sv,low,star,moon,fog,land,day;uniform vec3 fc,fl2,tc;uniform sampler2D N,MO,TR,DR,FG;uniform vec2 sun;uniform vec3 rc;uniform sampler2D K;
float h1(float n){return fract(sin(n*91.3458)*47453.5453);}vec3 h3(vec2 p){vec3 q=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973));q+=dot(q,q.yzx+33.33);return fract((q.xxy+q.yzz)*q.zyx);}
float vn(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(h3(i).x,h3(i+vec2(1,0)).x,f.x),mix(h3(i+vec2(0,1)).x,h3(i+1.).x,f.x),f.y);}
vec3 bg(vec2 u,float lod){
 vec3 c=texture2D(K,u,lod).rgb;
 // 窗外的雨丝，三层远近
 if(rain>.02)for(int i=0;i<3;i++){float f=float(i),z=1.+f*.75;vec2 p=u*vec2(R.x/R.y,1.);p.x+=p.y*.10;p*=vec2(34.*z,2.1*z);p.y+=T*(4.6-f*.7)+h1(floor(p.x)+f*31.)*9.;
  vec3 r=h3(floor(p)+f*17.);vec2 q=fract(p);float a=step(r.x,rain*.46)*smoothstep(.16,0.,abs(q.x-.2-r.y*.6))*smoothstep(0.,.08,q.y)*smoothstep(.32+.4*r.z,.05,q.y);c+=rc*a*(.34-f*.08)*(1.-lod*.16);}
 return c;}
float tx(vec2 p){return texture2D(N,(p+.5)/256.).y;}
float fbn(vec2 p){float a=.5,v=0.;for(int i=0;i<4;i++){v+=a*tx(p);p=mat2(1.6,1.2,-1.2,1.6)*p+7.3;a*=.5;}return v;}
void main(){vec2 u=gl_FragCoord.xy/R;vec2 p=u*vec2(R.x/R.y,1.);
 vec3 beam=vec3(0.);
 if(sv>.02){vec2 st=(sun-u)/15.;vec2 q=u+st*h3(gl_FragCoord.xy).x;float dc=1.;for(int i=0;i<14;i++){vec3 a=texture2D(K,clamp(q,.002,.998),1.6).rgb;beam+=max(vec3(0.),a-mix(.74,.60,low))*dc;q+=st;dc*=.93;}beam*=sv*.12*mix(vec3(1.,.95,.82),vec3(1.,.66,.42),low);
  vec2 ax=vec2(.5)-sun;for(int i=0;i<4;i++){float k=.7+float(i)*.42;vec2 e=(u-sun-ax*k)*vec2(R.x/R.y,1.);float z=.035+.03*float(i);float l=length(e);beam+=sv*(1.-low)*(i==1?vec3(.5,.8,1.):i==2?vec3(.7,1.,.7):vec3(1.,.8,.55))*(smoothstep(z,z*.86,l)*.030+smoothstep(z*.14,0.,abs(l-z*.93))*.022);}}
 if(rain<.02&&ice<.02){vec3 c=texture2D(K,u).rgb; c=1.-(1.-c)*exp(-beam);c+=(h3(gl_FragCoord.xy+T).x-.5)/160.;c*=1.-.16*smoothstep(.45,1.05,length((u-.5)*vec2(1.25,1.1)));float lm=dot(c,vec3(.3,.59,.11));c=mix(vec3(lm),c,mix(1.10,.86,star));c=mix(c,c*vec3(.95,1.0,1.03),star);gl_FragColor=vec4(c,1.);return;}
 float w=clamp(rain*1.4,0.,1.);vec4 dq=texture2D(DR,u);dq.rg=dq.rg/max(dq.a,.004);float fogd=texture2D(FG,u).a;float clr=1.-fogd;
 float lod=mix(.10,1.25,fogd)*step(.02,rain);
 vec3 c=bg(u,lod);c=mix(c,c*.95+.035*rc,(1.-clr)*w*.7);
 float mk=smoothstep(.36,.47,dq.a);
 // 水珠压在玻璃上的一点影子
 c*=1.-.30*smoothstep(.10,.55,texture2D(DR,u+vec2(.0015,.013)).a)*(1.-mk)*step(.02,rain);
 if(mk>.01){vec2 n=(dq.rg-.5)*2.;float l=min(1.,length(n));float k=sqrt(max(0.,1.-l*l*.92));
  // 水珠是一枚凸透镜：里面的景上下左右都是倒的，红绿蓝折得略有不同
  vec2 q=n*(1.15-.45*k);vec3 i;vec2 o=vec2(u.x-q.x*.155,mix(u.y,.56,.80)-q.y*.40);vec2 ds=q*vec2(.0085,.019);
  i.r=bg(clamp(o+ds,.01,.99),1.).r;i.g=bg(clamp(o,.01,.99),1.).g;i.b=bg(clamp(o-ds,.01,.99),1.).b;
  float rim=1.-smoothstep(.44,.80,dq.a);i*=mix(1.10,.50,rim*(.55+.45*clamp(n.y*1.4,-1.,1.)));i=mix(i,i*i*(3.-2.*i),.35);
  i+=rc*(.75*smoothstep(.20,.04,length((n-vec2(-.34,.46))*vec2(1.,1.5)))+.30*smoothstep(.55,.95,l)*smoothstep(-.25,-.85,n.y)+.10*smoothstep(.6,1.,l)*smoothstep(.2,.8,n.y));
  c=mix(c,i,mk);}
 if(ice>.02){vec2 e=min(u,1.-u)*vec2(R.x/R.y,1.);float ed=min(e.x,e.y)*1.0+.13*length(e);float n=.5*vn(p*9.)+.3*vn(p*23.)+.2*vn(p*60.);float cr=abs(vn(p*34.+vn(p*11.)*4.)-.5)*2.;
  float f=smoothstep(.17,.0,ed+(n-.5)*.22)*ice;vec3 fr=texture2D(K,u+(n-.5)*.05,3.).rgb;c=mix(c,fr+rc*(.20+.34*pow(1.-cr,5.)),f*.72);}
 c=1.-(1.-c)*exp(-beam);c*=1.-.16*smoothstep(.45,1.05,length((u-.5)*vec2(1.25,1.1)));gl_FragColor=vec4(c,1.);}