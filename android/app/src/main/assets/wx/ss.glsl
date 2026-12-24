precision highp float;uniform vec2 R;uniform float T,rain,ice,sv,low,star,moon,fog,land,day;uniform vec3 fc,fl2,tc;uniform sampler2D N,MO,TR,P1,P2,SK,MK;uniform float hz,pl,psky,gray,nat,wind,w2,sat,nite,snow,hza,cs,fl,seed,lowl,lamp,smk;uniform vec2 skv;uniform vec3 gain,skg,litc,shc;uniform float wl,wav,crop,mist,city,aur,lmist;uniform vec3 fl3,glc,hcw;uniform sampler2D CL;uniform vec3 l0,l1,l2,cS,cL,cB;uniform float cx,sw,flp,noon,mfog,gcut;uniform vec3 pg;uniform vec4 skc;uniform vec2 sun;uniform vec3 rc;uniform sampler2D K;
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
// 停在玻璃上的水珠：xy 是离中心的偏移，z 是遮罩
vec3 still(vec2 p,float s,float dens){vec2 g=p*s,id=floor(g);vec3 b=vec3(0.);
 vec3 r=h3(id+s);float life=fract(T*(.030+.035*r.z)+r.x*7.);float rad=(.13+.27*r.y*r.y)*smoothstep(0.,.10,life)*smoothstep(1.,.82,life);
 vec2 d=fract(g)-(.5+(r.xy-.5)*max(0.,.92-2.5*rad));d.x*=1.+.25*(r.z-.5);d+=rad*.20*vec2(sin(d.y/max(rad,.02)*1.5+r.x*9.),sin(d.x/max(rad,.02)*1.3+r.y*9.));float l=length(d);
 if(r.z<dens&&rad>.01)b=vec3(d/rad,smoothstep(rad,rad*.80,l));return b;}
// 往下淌的水珠：走走停停，身后拖一道擦干净的水痕，留下几颗碎珠
vec4 slide(vec2 p,float n,float dens,float sp){float a=3.4;vec2 g=vec2(p.x*n,p.y*n/a);float cx=floor(g.x);vec3 r=h3(vec2(cx,n));g.y+=T*sp*(.6+.7*r.y)+r.x*11.;
 vec2 id=vec2(cx,floor(g.y)),f=fract(g);vec3 q=h3(id*1.7+n);if(q.x>dens)return vec4(0.);
 float t=fract(T*sp*(.9+q.z)*1.6+q.y);float y=.88-.76*(smoothstep(0.,.35,t)*.3+smoothstep(.45,.62,t)*.25+smoothstep(.72,1.,t)*.45);
 float wob=sin(p.y*17.+q.z*30.)*.07+sin(p.y*41.+q.y*20.)*.03;float x=.5+(q.y-.5)*.42+wob*(1.-abs(q.y-.5));float fade=smoothstep(0.,.08,t)*smoothstep(1.,.94,t);
 vec2 d=vec2(f.x-x,(f.y-y)*a);d.y*=d.y>0.?.68:1.05;d.x*=1.+max(0.,d.y)*.9;float rad=(.155+.09*q.z)*fade;float m=rad>.01?smoothstep(rad,rad*.8,length(d)):0.;
 float up=step(y,f.y)*smoothstep(.93,y,f.y);float tr=up*smoothstep(.15,.07,abs(f.x-x))*fade;
 float by=f.y*a*3.6;vec2 e=vec2(f.x-x+(h1(floor(by)+q.x*50.)-.5)*.08,(fract(by)-.5)/3.6);float br=(.030+.055*h1(floor(by)*3.1+q.z*70.))*up*fade;float bm=br>.005?smoothstep(br,br*.72,length(e)):0.;
 if(m>bm)return vec4(d/max(rad,.01),m,tr);return vec4(e/max(br,.005),bm,tr);}
// 一层体积云：a 起始行 b 行高（贴图里的位置），asp 宽高比；云身随噪声往上翻涌，整层平着走
vec4 cloud(vec2 u,vec3 l,float a,float b,float asp,float sp,float sd){float y=(u.y-l.y)/l.z;if(l.x<.01||y<.0||y>1.)return vec4(0.);vec2 v=vec2(u.x*2./(asp*l.z)+T*sp/(asp*l.z)+sd,y);
 vec2 q=v*vec2(asp*5.,5.);float t=T*.16;vec2 w=vec2(tx(q+vec2(t*.3,-t)+sd*50.),tx(q*1.1+vec2(9.-t*.2,-t*1.1)+sd*90.))-.5;vec2 w2=vec2(tx(q*2.7+vec2(-t*.4,-t*1.9)+31.),tx(q*2.9+vec2(t*.3,-t*2.1)+57.))-.5;
 v+=(w*.020+w2*.0085)*vec2(1./asp,1.)*smoothstep(0.,.25,y);v.y=clamp(v.y,.003,.997);vec4 c=texture2D(CL,vec2(v.x,a+v.y*b),-.6);c.a*=l.x;return c;}
vec3 cshade(vec4 c,vec3 bg,float hz_){vec3 k=cS*(.42+.50*c.g)+cL*c.r*.74+cB*c.b;return mix(k,bg,hz_);}
// 极光：几道帘子，底边亮、往上散
vec3 aurora(vec2 u){vec3 c=vec3(0.);for(int i=0;i<4;i++){float f=float(i);float x=u.x*2.+f*.37;float by=.66+f*.045+.10*(fbn(vec2(x*1.1+T*.020+f*9.,T*.03+f))-.5)*2.+.05*sin(x*2.2+f*2.+T*.07);float y=u.y-by;
  float ray=.45+.9*tx(vec2(x*17.+T*.35+f*30.,T*.22+f*5.))*(.4+.9*tx(vec2(x*52.-T*.5,f*7.)));float up=smoothstep(-.012,.018,y)*exp(-max(0.,y)*(6.5+3.*tx(vec2(x*4.,T*.1))));float env=smoothstep(.25,.62,fbn(vec2(x*1.4-T*.028+f*4.,f*3.+T*.02)));
  c+=mix(vec3(.10,.95,.50),mix(vec3(.12,.55,.75),vec3(.62,.20,.72),smoothstep(.12,.34,y)),smoothstep(.02,.17,y))*ray*up*env*(.95-f*.14);}return c;}
// 失焦的街灯：前面两排大，后面几排小，车灯慢慢挪
vec3 bokeh(vec2 u){vec3 c=mix(vec3(.040,.046,.075),vec3(.018,.024,.048),u.y)+vec3(.30,.15,.085)*exp(-pow((u.y-.38)/.24,2.))+vec3(.05,.03,.09)*exp(-pow((u.y-.75)/.3,2.));
 for(int i=0;i<5;i++){float f=float(i),q=3.2+f*1.6;vec2 g=u*vec2(2.,1.)*q+vec2(f*7.3+(i<2?T*.035*(f<.5?1.:-1.):0.),f*3.1);vec2 id=floor(g);for(int j=-1;j<=1;j++)for(int k=-1;k<=1;k++){vec2 n=id+vec2(float(j),float(k));vec3 h=h3(n+f*13.);vec3 e=h3(n*1.7+f*5.);if(e.z>.50)continue;
   vec2 d=(n+.5+(h.xy-.5)*.95-g)/q;float yy=(n.y+.5+(h.y-.5)*.95-f*3.1)/q;float R0=(.020+.045*e.x)*(i<2?1.45:1.);float l=length(d)*(1.+.012*cos(atan(d.y,d.x)*6.));float a=smoothstep(R0*1.03,R0*.86,l)*(.72+.28*smoothstep(R0*.4,R0*.95,l));
   vec3 k3=h.z<.40?vec3(1.,.62,.26):h.z<.58?vec3(1.,.20,.16):h.z<.72?vec3(1.,.90,.72):h.z<.86?vec3(.24,.62,1.):h.z<.94?vec3(.95,.25,.62):vec3(.20,.95,.72);
   c+=k3*a*(.16+.95*e.y*e.y+.12*e.x)*smoothstep(1.02,.25,yy)*smoothstep(-.05,.12,yy)*(.85+.15*sin(T*(1.+h.x*2.)+h.y*20.));}}
 return 1.-exp(-c*1.35);}
void main(){vec2 u=gl_FragCoord.xy/R;vec2 p0=u;float inw=0.,dw=0.,slp=0.;
 // 水面：把整幅画翻过来，再按波纹推歪
 if(wl>.01&&u.y<wl){dw=wl-u.y;inw=1.;float z=1./(dw+.018);float a=tx(vec2(u.x*z*.62+T*.35,z*1.5+T*.9))-.5,b=tx(vec2(u.x*z*1.7-T*.5,z*4.3+T*1.6))-.5,e=tx(vec2(u.x*z*4.4+T*.8,z*10.+T*2.4))-.5;slp=a*.55+b*.32+e*.18;
  u=vec2(u.x+slp*(.010+dw*.10)*mix(.35,1.,wav),wl+dw*mix(1.,1.12,wav)+slp*(.02+dw*.55)*mix(.22,1.,wav));u.y=max(u.y,wl+.002);}
 vec4 k4=texture2D(K,vec2(u.x,clamp((u.y-hz)/(1.-hz),.002,.998)));vec3 c=k4.rgb;float as=R.x/R.y,tr=k4.a;
 if(pl>3.5&&pl<4.5&&sw>.005){vec2 v=u;if(flp<0.)v.x=1.-v.x;v=skc.xy+v*skc.zw;v.x+=.018*sin(T*.055)*flp;vec3 k=texture2D(SK,v).rgb*mix(vec3(1.),pg,.8);c=mix(c,k,sw);tr*=1.-sw*.96;}
 if(pl>4.5)tr=texture2D(MK,u).r;
 // 渲染好的湖：上半是天、下半是山，两幅之间慢慢化过去
 if(pl>2.5&&pl<3.5){float sy=(u.y-.32)*640.;vec2 v=vec2(.5+(u.x-.5)/1.16,(314.+max(sy,0.)*.985)/752.);vec2 wd=vec2(.050,(fbn(vec2(u.x*3.,u.y*4.)+T*.02)-.5)*.010);float a=fract(T*.045),b=fract(T*.045+.5),k=abs(1.-2.*a);
  vec3 p1=mix(texture2D(P1,v-wd*(a-.5)).rgb,texture2D(P1,v-wd*(b-.5)).rgb,k),p2=mix(texture2D(P2,v-wd*(a-.5)).rgb,texture2D(P2,v-wd*(b-.5)).rgb,k);c=mix(p1,p2,w2);tr=1.-smoothstep(.17,.40,dot(c,vec3(.3,.59,.11)));}vec2 md=(u-sun)*vec2(as,1.);float mr=length(md);
 float skw=0.;vec3 phz=vec3(0.);
 // 照片里的云：两拍交替着往前推，不会露出接缝
 if(psky>.01){vec2 v=vec2(u.x,(u.y-skv.x)*skv.y);vec2 wd=vec2(wind,(fbn(vec2(u.x*3.,u.y*4.)+T*.012)-.5)*.012);float a=fract(T*.045),b=fract(T*.045+.5);vec3 P=mix(texture2D(SK,clamp(v-wd*(a-.5),.003,.997)).rgb,texture2D(SK,clamp(v-wd*(b-.5),.003,.997)).rgb,abs(1.-2.*a));
  float pl_=dot(P,vec3(.3,.59,.11));vec3 o;if(gray>.5){o=(P-.30)*1.22+.30;o=mix(vec3(pl_),o,.55)*skg;skw=1.;phz=texture2D(SK,vec2(.5,.45),7.).rgb*skg;}
  else{skw=smoothstep(.58,.86,P.r/max(P.b,.01));float lu=smoothstep(.42,.98,pl_);vec3 lt=mix(shc,litc,lu);lt=mix(lt,litc*vec3(.80,.60,.84),lowl*(1.-lu)*.5);o=mix(mix(c,lt,skw),P,nat);}
  c=mix(c,o,psky);tr*=1.-skw*psky*.96;}
 if(pl>4.5){vec2 q=u;float w=0.;
  if(mfog>.001){w=1.-smoothstep(.392,.402,u.y);float dp=clamp((.40-u.y)/.40,0.,1.),z=1./(dp+.05);vec2 g=vec2(u.x*z*7.,z*9.);float a=tx(g*vec2(1.,2.2)+vec2(T*.25,-T*.55)),b=tx(g*vec2(2.1,4.8)+vec2(-T*.35,-T*.9));float am=(.0012+.008*dp)*w;q.y+=(a-.5)*am*1.6+(b-.5)*am*.8;q.x+=(b-.5)*am*.4;}
  vec3 f=texture2D(P1,q).rgb;float l=dot(f,vec3(.3,.59,.11));
  // 正午把早晨的橘光收一点，天黑压成月色
  f=mix(f,mix(vec3(l),f,.90)*vec3(.95,1.,1.07),noon);vec3 n=vec3(pow(l,1.2))*vec3(.66,.84,1.16);f=mix(f,mix(n,f,.22),nite)*pg;
  if(mfog>.001){float y=u.y;float a=fbn(vec2(u.x*3.2-T*.06,y*9.+T*.03)),b=fbn(vec2(u.x*5.5+T*.04,y*15.-T*.02)+7.);float bd=exp(-pow((y-.405)/.060,2.))*.95+exp(-pow((y-.60)/.10,2.))*.50+exp(-pow((y-.86)/.09,2.))*.30;f=mix(f,vec3(1.,.945,.92)*pg*mix(.88,1.,1.-nite),clamp(bd*smoothstep(.34,.70,a*.65+b*.45)*.80*mfog,0.,1.));}
  else{vec2 g=u*vec2(2.,1.)*210.;vec3 h=h3(floor(g));vec2 d=fract(g)-.5;float tw=pow(max(sin(T*(1.+2.*h.y)+h.z*40.),0.),14.);f+=step(.955,h.x)*tw*exp(-dot(d,d)*14.)*smoothstep(.42,.75,l)*(1.-tr)*vec3(1.,.93,.82)*(1.-nite);}
  float sk=tr*nite;c=mix(f,c*.55+f*.75,sk);}
 if(aur>.01){vec3 a=aurora(u);c=1.-(1.-c)*exp(-a*aur*2.3);tr*=1.-.5*min(1.,dot(a,vec3(.33)));}
 if(fl>.01){float y=(1.-u.y)/(1.-hz);float bx=.66+(tx(vec2(y*4.,seed))-.5)*.30*y+(tx(vec2(y*15.,seed+30.))-.5)*.08+(tx(vec2(y*46.,seed+60.))-.5)*.020;float b2=bx+(y-.42)*.45+(tx(vec2(y*22.,seed+90.))-.5)*.06;float q=abs(u.x-bx)*as,q2=abs(u.x-b2)*as+step(y,.42)*9.;
  c+=fl*(vec3(.95,.96,1.)*(smoothstep(.010,.002,q)*1.3+smoothstep(.006,.001,q2)*.7)+vec3(.55,.62,1.)*(.42*exp(-q*11.)+.16*exp(-q2*20.)));}
 if(star>.01){float vis=star*tr*(pl>4.5&&mfog>.001?0.:1.)*smoothstep(hz+.01,hz+.30,u.y);
  // 银河：亮带里夹着暗尘
  vec2 q=mat2(.80,.60,-.60,.80)*((u-vec2(.30,.72))*vec2(as,1.));float w=q.y+(fbn(q*7.)-.5)*.16;float band=exp(-w*w*26.);float dust=smoothstep(.40,.68,fbn(vec2(q.x*5.,q.y*15.)+31.))*exp(-w*w*90.);float cl=fbn(q*11.+3.);
  float dim=1.-.75*moon*exp(-mr*1.7);c+=vis*dim*band*(cl*cl*1.15+.05)*(1.-.85*dust)*mix(vec3(.34,.42,.62),vec3(.60,.48,.46),exp(-w*w*160.));
  for(int i=0;i<4;i++){float f=float(i);vec2 g=u*vec2(as,1.)*(13.+f*15.)+f*17.;vec2 id=floor(g);vec3 h=h3(id+f*41.);if(h.z<.40+.28*band){vec2 o=(fract(g)-.2-h.xy*.6)*R.y/(13.+f*15.);float mg=pow(h3(id+9.7+f).x,mix(9.,4.,f/3.));float px=R.y/350.;float d2=dot(o,o)/(px*px);
    float tw=1.-.45*(1.-u.y)*(.5+.5*sin(T*(2.+h.x*4.)+h.y*50.));vec3 col=mix(vec3(.70,.82,1.),vec3(1.,.84,.66),smoothstep(.45,.95,h.y));c+=vis*dim*col*tw*(exp(-d2/(.45+mg*1.1))*(.11+1.35*mg)+mg*mg*.34*exp(-sqrt(d2)*.55));}}
 }
 if(moon>.01){float R0=.118;float in_=smoothstep(R0+1.2/R.y,R0-1.2/R.y,mr);vec3 mt=texture2D(MO,md/R0*.5*.98+.5).rgb;float z=sqrt(max(0.,1.-mr*mr/(R0*R0)));
  float vt=mix(psky>.01?0.:.16,1.,tr);c=mix(c,c*.35+mt*(.80+.20*z),in_*moon*vt);
  // 薄云经过时的月华：里圈青白，外圈一道锈色
  float th=1.-tr;float x=mr/R0;c+=moon*(1.-in_*.8*vt)*(.10+.90*th)*mix(1.,.30,step(.01,psky)*th)*(vec3(.62,.74,.92)*.40*exp(-max(0.,x-1.)*1.5)+vec3(.62,.36,.20)*.30*exp(-pow((x-2.25)/.42,2.))+vec3(.20,.30,.46)*.16*exp(-pow((x-3.1)/.5,2.)));}
 if(cx>.5){vec3 b0=c;vec4 k=cloud(u,l2,0.,.2222,8.,.030,.13);c=mix(c,cshade(k,b0,.34),k.a);k=cloud(u,l1,.2222,.3333,5.3333,.062,.52);c=mix(c,cshade(k,b0,.14),k.a);k=cloud(u,l0,.5556,.4444,4.,.115,.30);c=mix(c,cshade(k,b0,.0),k.a);}
 if(land>.01){float X=u.x*as,cov=0.;vec2 gp=vec2(day>.5?.69:sun.x,day>.5?.70:sun.y);vec2 gd=(u-gp)*vec2(as,1.);float gr=length(gd);
  float glow=exp(-gr*2.1)*.75+exp(-gr*5.5)*.6;
  // 雾：先吃掉远处，再把光散进来
  vec3 F=mix(fc*.80,fc,smoothstep(.0,.9,u.y))+fl2*glow*mix(.30,1.,fog);
  float roll=fbn(vec2(X*2.2-T*.030,u.y*4.2+T*.012));float roll2=fbn(vec2(X*4.6-T*.055,u.y*8.5)+19.);
  vec3 sk=mix(c,F*(.90+.20*roll),fog*.97);sk+=fl2*fog*day*(.62*smoothstep(.074,.046,gr+(roll2-.45)*.030)*(.62+.8*roll)+.42*exp(-gr*8.));c=sk;
  vec3 am=texture2D(K,vec2(u.x*.5+.25,.42),5.).rgb;
  for(int i=0;i<6;i++){float f=float(i),n=f/5.;
   // 每层树从远、中、近三条画好的林子里取：h 是高，gy 是脚下
   float h=land*(i==0?.17:i==1?.22:i==2?.30:i==3?.42:i==4?.60:.92),gy=land*(i==0?.47:i==1?.38:i==2?.27:i==3?.14:i==4?.0:-.17);
   gy+=land*(1.-n)*((tx(vec2(X*1.7+f*13.,f*9.+.5))-.5)*.34+(tx(vec2(X*4.3+f*29.,f*5.+.5))-.5)*.10);vec2 p=vec2(X+f*3.7,u.y-gy);vec2 tq=vec2(i==5?(X-as*.5)/(4.*h)+.5:X/(4.*h)+f*.237,p.y/h);vec3 tt=texture2D(TR,vec2(tq.x,clamp(tq.y,.004,.996)),(1.-n)*.7*fog-.4).rgb;float a=tq.y>.99?0.:tq.y<0.?1.:i<2?tt.r:i<4?tt.g:tt.b;float ht=h*.5;
   float dp=1.-n;float ext=1.-exp(-(fog*(2.9*dp*dp+.62*dp+.10)+1.25*dp*dp+.16*dp+.03));
   vec3 t=tc*(.75+.5*tx(vec2(X*40.,u.y*60.)))+fl2*glow*.10*dp;vec3 L2=mix(t,mix(am*.62,F,fog),ext);cov=max(cov,a);c=mix(c,L2,a);
   // 贴着林子漫上来的雾气
   float wsp=fbn(vec2(X*(2.0+f*.55)-T*(.018+.016*f)+f*11.,(u.y-gy)*(7.-f*.4)+f*5.));float hf=exp(-max(0.,p.y-ht*.10)*mix(13.,6.,n)/max(land,.3));float m=smoothstep(.30,.72,wsp)*hf*mix(day>.5?.12:.62,1.,fog)*mix(.90,.42,n);c=mix(c,F*(1.02+.16*roll2),m*(.35+.65*max(fog,1.-day)));
   // 林子里留着的一盏灯
   if(i==3&&day<.5){vec2 e=(u-vec2(.545,gy*0.+land*.205))*vec2(as,1.);float l=length(e*vec2(1.,1.15));float fk=.93+.07*sin(T*7.)*sin(T*3.1);c+=vec3(1.,.62,.26)*fk*(1.4*smoothstep(.0085,.0050,max(abs(e.x),abs(e.y)*.8))+.34*exp(-l*30.)+.13*exp(-l*8.));}
  }
  c+=fl2*glow*fog*.05;}

 // 照片底片：重新打光，再把云影、风、雾、雪、灯火放进去
 if(pl>3.5&&pl<4.5){vec4 k=texture2D(P1,u);vec3 f=k.rgb/max(k.a,.003);float l=dot(f,vec3(.3,.59,.11));vec3 n=vec3(pow(l,1.1))*vec3(.70,.86,1.15);f=mix(f,mix(n,f,.42),nite)*pg*(1.+1.7*nite);c=mix(c,f,k.a);}
 if(pl>2.5&&pl<3.5){vec2 v=vec2(u.x,clamp((u.y-.32)*640.,.5,303.)/752.);float a=texture2D(MK,v).r*step(u.y,.794);vec3 f=mix(texture2D(P1,v).rgb,texture2D(P2,v).rgb,w2);
  float sh=smoothstep(.40,.66,fbn(vec2(u.x*2.4-T*.095,u.y*5.)+3.));f*=1.-.20*day*sh*smoothstep(.36,.5,u.y);c=mix(c,f,a);
  if(lmist>.01){vec3 mc=mix(texture2D(P1,vec2(.5,20./752.),5.).rgb,texture2D(P2,vec2(.5,20./752.),5.).rgb,w2);mc=mc*1.12+.05*day+.012;float h=u.y-.32;float n=fbn(vec2(u.x*3.6-T*.05,h*13.+T*.015))*.7+fbn(vec2(u.x*9.+T*.04,h*30.)+9.)*.45;float m=smoothstep(.30,.72,n)*exp(-h*13.)*lmist;c=mix(c,mc,clamp(m*1.15,0.,.9));}}
 if(pl>.5&&pl<2.5){vec2 cu=u;float inC=step(.5,crop);if(inC>.5)u=vec2(u.x*.62,crop>1.5?.17+(u.y-.02)*.66:.285+(u.y-wl)*.86);vec3 m=texture2D(MK,u).rgb;if(inC>.5)m.b=0.;float gst=.5+.5*tx(vec2(u.x*3.-T*.55,T*.10));vec2 q=u;
  float gr=pl>1.5?0.:smoothstep(.055,.0,u.y)*step(.60,u.x)*(1.-inC);
  q.x+=gr*gst*(.0042*sin(T*1.7+u.x*31.+u.y*24.)+.0026*sin(T*2.9+u.x*67.)+.004*gst);
  vec3 f=texture2D(P1,q).rgb;if(w2>.01&&pl<1.5)f=mix(f,texture2D(P2,q).rgb,w2);
  float l=dot(f,vec3(.3,.59,.11));
  float sh=smoothstep(.40,.66,fbn(vec2(u.x*2.6-T*.095,u.y*5.+T*.02)+3.));f*=1.-cs*sh*(pl>1.5?.55+.45*m.g:m.g);if(pl>1.5)f+=f*vec3(1.,.9,.6)*cs*(1.-sh)*.55;
  f=mix(vec3(l),f,sat);vec3 nt=vec3(pow(l,1.25))*vec3(.62,.80,1.12);f=mix(f,nt,nite);f*=gain;
  // 积雪：平处和亮处先白
  if(snow>.01){float lt=dot(f,vec3(.33));float n=fbn(u*vec2(38.,60.));float fg_=pl<1.5?m.b:1.;float cvr=snow*mix(.35,.78,fg_)*smoothstep(.18,.62,n*.7+l*.75);f=mix(f,vec3(.60,.66,.74)*(.45+l*.95)*max(gain.g,.12),cvr);}
  vec3 hc=mix(texture2D(K,vec2(.5,.05),6.).rgb,phz,step(.5,gray)*psky);float rl=fbn(vec2(u.x*3.-T*.03,u.y*6.));
  float h=clamp(hza*(m.g*m.g*1.25)*(.62+.8*rl)+hza*hza*.55*m.g,0.,.96);f=mix(f,hc,h);
  // 屋里的灯
  if(lamp>.01&&pl<1.5){vec3 warmL=vec3(1.,.60,.24)*(.95+.05*sin(T*5.)*sin(T*2.3));float w=0.;vec2 z=vec2(u.x*2.,u.y);
   vec2 a1=abs(z-vec2(1.522,.263));vec2 a2=abs(z-vec2(1.437,.115));vec2 a3=abs(z-vec2(1.628,.118));float ed=.004;
   w=smoothstep(ed,-ed,max(a1.x-.0165,a1.y-.029))+smoothstep(ed,-ed,max(a2.x-.0150,a2.y-.036))+smoothstep(ed,-ed,max(a3.x-.0165,a3.y-.034));
   float pane=smoothstep(.55,.12,texture2D(P1,u,-1.).g);float g2=exp(-length(a1)*13.)+exp(-length(a2)*11.)+exp(-length(a3)*11.);
   f+=lamp*warmL*(w*(.42+.95*pane)+g2*(.10+.42*l*m.b));}
  c=mix(c,f,m.r);
  // 炊烟
  if(pl<1.5&&smk>.01){vec2 z=vec2((u.x-.711)*2.,u.y-.374);if(z.y>-.01){float hh=max(z.y,0.);float cx=.34*pow(hh,1.35)+(tx(vec2(hh*9.-T*.55,3.))-.5)*.13*hh+(tx(vec2(hh*24.-T*1.1,9.))-.5)*.035*smoothstep(0.,.1,hh);float wd=.0075+.15*hh;float dn=smoothstep(wd,wd*.1,abs(z.x-cx))*(.25+1.15*fbn(vec2(z.x*16.-T*.15,hh*17.-T*.85)))*exp(-hh*4.6)*smoothstep(-.004,.012,z.y);
    vec3 sm=mix(hc*1.12+.05,vec3(.86,.88,.92)*max(gain,vec3(.16)),.55)+lamp*vec3(.10,.05,.01)*exp(-hh*16.);c=mix(c,sm,clamp(dn*smk,0.,.75));}}
  u=cu;
  // 湖对岸一排树
  if(crop>.5&&crop<1.5){float a=texture2D(TR,vec2(u.x*2.05+.13,clamp((u.y-wl+.026-.030*tx(vec2(u.x*5.+3.,8.))-.016*tx(vec2(u.x*13.,4.)))/.17,.004,.996))).r*step(u.y-wl,.155);c=mix(c,mix(vec3(.050,.075,.070)*(gain*.9+.1),hc,.16+hza*.7),a);}
 }
 // 脚下的云海：一浪一浪，浪尖吃光
 if(mist>.01){for(int i=0;i<7;i++){float f=float(i),n=f/6.;float q=mix(3.2,1.25,n);vec2 v=vec2(u.x*2.*q+f*5.7-T*(.022+.034*n),f*3.+T*.016);float ed=mix(.555,.10,n)+(fbn(v*1.3)-.5)*mix(.13,.26,n)+(1.-abs(fbn(v*3.1+9.)*2.-1.))*mix(.030,.070,n);float dy=ed-u.y;
   float a=smoothstep(-.012-.012*n,.030+.03*n,dy+(fbn(vec2(u.x*2.*q*5.,u.y*q*9.)+f*7.+T*.02)-.5)*.055);float bl=fbn(vec2(u.x*2.*q*2.6+f*9.-T*.012,u.y*q*4.6));float lt=exp(-max(0.,dy)*mix(17.,8.,n))*.85+(bl-.42)*1.25;vec3 k=mix(shc*.80+.02,litc*mix(vec3(.80,.86,.93),vec3(1.),lowl),clamp(lt,0.,1.));k+=fl3*exp(-length((u-sun)*vec2(1.5,1.6))*2.2)*.30;k=mix(k,mix(k,c,.5),(1.-n)*.30);c=mix(c,k,a*.985);}}
 if(city>.01){c=mix(c,bokeh(u),city);}
 if(inw>.5){float F=mix(mix(.90,.62,smoothstep(.0,.30,dw)),clamp(.92-dw*1.75-slp*.55,.16,1.),wav);vec3 dp=mix(vec3(.030,.075,.085),vec3(.015,.115,.165),wav)*(gain*.95+.05);c=mix(dp,c*vec3(.93,.97,1.),F);
  // 光在水面上碎成一条路
  float gx=abs(p0.x-sun.x)*2.;float gw=.045+dw*mix(.35,.75,wav);float sp=smoothstep(mix(.16,.20,wav),mix(.30,.42,wav),slp+(tx(vec2(p0.x*170.,p0.y*330.-T*5.))-.5)*.36);c+=glc*exp(-gx*gx/(gw*gw))*(sp*1.7+.13)*smoothstep(0.,.012,dw);
  c+=vec3(.55,.62,.66)*gain*wav*smoothstep(.27,.40,slp)*smoothstep(.02,.22,dw)*.40;c=mix(c,c*1.06+hcw*.10,smoothstep(.014,.0,dw)*.8);}
 u=p0;
 gl_FragColor=vec4(c,1.);}