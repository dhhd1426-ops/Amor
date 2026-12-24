precision highp float;uniform vec2 R;uniform float T,cov,dk,day,fog,star,disc,cir,floc,flt,fl,seed;uniform float low,rb;uniform vec3 A,M,B,litU,shd;uniform float hz;uniform vec2 sun;uniform sampler2D N;
float n3(vec3 x){vec3 i=floor(x),f=fract(x);f=f*f*(3.-2.*f);vec2 u=i.xy+vec2(37.,17.)*i.z+f.xy;vec2 g=texture2D(N,(u+.5)/256.).yx;return mix(g.x,g.y,f.z);}
float th;
float base(vec3 p){vec3 q=p*mix(vec3(1.05,1.35,1.05),vec3(1.5,1.1,1.9),flt)+vec3(T*.075,0.,T*.024);return .55*n3(q)+.27*n3(q*2.03+3.1);}
float den(vec3 p,bool fine){float h=(p.y-1.)/mix(1.25,.62,flt);float f=base(p);vec3 q=p*mix(vec3(1.05,1.35,1.05),vec3(1.5,1.1,1.9),flt)+vec3(T*.075,0.,T*.024);
 f+=fine?.13*n3(q*4.1+T*.02)+.065*n3(q*8.3)+.032*n3(q*16.7):.11;
 float s=smoothstep(0.,.12,h)*(1.-smoothstep(.35,1.,h)*.75);return clamp((f*mix(s,1.,.35)-th)*5.,0.,1.)*smoothstep(0.,.08,h)*smoothstep(1.,.85,h);}
float fb(vec2 p){float a=.5,v=0.;for(int i=0;i<5;i++){v+=a*n3(vec3(p,float(i)*7.3));p=mat2(1.6,1.2,-1.2,1.6)*p;a*=.5;}return v;}
// 卷云：被高空风拉长的细丝
float cirrus(vec2 p){p+=vec2(T*.022,0.);vec2 w=vec2(fb(p*.55),fb(p*.55+7.7))-.5;vec2 q=mat2(.87,.5,-.5,.87)*p+w*1.7;
 float a=fb(q*vec2(.55,3.4)),b=fb(q*vec2(1.3,11.)+4.),m=smoothstep(.36,.66,fb(p*.42+2.3));return clamp(smoothstep(.36,.80,a*.72+b*.36)*m*1.25,0.,1.);}
// 絮云：一小团一小团，底下毛茸茸
float tuft(vec2 p){p+=vec2(T*.040,T*.008);vec2 w=vec2(fb(p*1.6),fb(p*1.6+5.1))-.5;vec2 q=p*2.5+w*1.25;vec2 i=floor(q),f=fract(q);float d=9.;
 for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){vec2 g=vec2(float(x),float(y));vec2 k=i+g;vec2 o=vec2(fract(sin(dot(k,vec2(127.1,311.7)))*43758.5),fract(sin(dot(k,vec2(269.5,183.3)))*43758.5));float z=.62+.55*o.y;d=min(d,length(g+.15+o*.7-f)/z);}
 float e=1.-d+(fb(p*8.5)-.5)*.95;return smoothstep(.22,.78,e)*smoothstep(.26,.50,fb(p*.62+1.7)+.05);}
vec3 dir(vec2 u){return normalize(vec3((u.x-.5)*2.1,.16+u.y*.62*mix(1.,(1.-hz)*1.35,step(.01,hz)),1.));}
float h2(vec2 p){return fract(sin(dot(p,vec2(12.9898,78.233)))*43758.5453);}
void main(){vec2 u=gl_FragCoord.xy/R;float as=2.;vec2 cu=vec2(u.x,hz+u.y*(1.-hz));
 vec3 sky=u.y<.42?mix(B,M,smoothstep(0.,.42,u.y)*.75+u.y*.595):mix(M,A,smoothstep(.42,1.05,u.y));vec3 c=sky;
 vec2 d=(u-sun)*vec2(as,1.-hz);float r=length(d),an=atan(d.y,d.x);
 vec3 lit=mix(litU,litU*vec3(.82,.60,.86),low*smoothstep(.25,1.15,r));
 vec3 warm=day<.5?vec3(.74,.82,1.):mix(vec3(1.,.90,.70),vec3(1.,.42,.17),sqrt(low));
 // 太阳：过曝的芯、层层散开的光晕、细碎的光芒
 vec3 L=vec3(0.);
 if(day>.5){float e=1.-low;
  L+=warm*disc*(e*.010/(r*r+.0030)+.55*exp(-r*2.1)+.30*exp(-r*.95));
  float ry=n3(vec3(cos(an)*3.4+20.,sin(an)*3.4+20.,T*.10))*.6+n3(vec3(cos(an)*9.+40.,sin(an)*9.+40.,T*.16))*.4;L+=warm*disc*e*smoothstep(.42,.80,ry)*exp(-r*5.2)*1.5;
  L+=vec3(1.,.95,.86)*disc*e*(pow(abs(cos(an*3.+.4)),90.)*exp(-r*6.5)*1.3);
  L+=warm*disc*low*(.0065/(r*r+.012)+1.15*exp(-pow(abs(d.x)*1.05,1.4)-pow(max(0.,abs(d.y))*4.6,1.3)));
  float ro=length(d*vec2(1.,1.07));float R0=mix(.052,.088,low);float m=smoothstep(R0+.010,R0-.008,ro);
  vec3 body=mix(vec3(6.),mix(vec3(4.2,.72,.12),vec3(5.5,1.75,.42),smoothstep(-.09,.08,d.y)),low);L+=body*m*disc;
  if(cir>.01){vec3 q=(vec3(r)-vec3(.500,.512,.524))/vec3(.020);L+=exp(-q*q)*vec3(.21,.18,.17)*cir*disc*e;L+=warm*.05*cir*disc*e*smoothstep(.52,.70,r)*exp(-r*1.2);}
 }else L+=vec3(.55,.70,1.)*disc*(.0030/(r*r+.012)+.26*exp(-r*2.4)+.10*exp(-r*.9));
 c=1.-(1.-clamp(c,0.,1.))*exp(-L);
 if(day>.5&&low>.01){float ro=length(d*vec2(1.,1.07));c=mix(c,mix(vec3(1.,.50,.28),vec3(1.,.86,.55),smoothstep(-.085,.07,d.y)),smoothstep(.098,.082,ro)*disc*smoothstep(.5,.95,low));}
 th=mix(.70,.30,cov)+.07*(1.-u.x)*(1.-dk);
 vec3 rd=dir(u),ld=normalize(dir(sun)+mix(vec3(0.,.55,-.55),vec3(0.,.06,-.25),low));
 vec2 hp=rd.xz/rd.y;vec2 hl=normalize(dir(sun).xz/dir(sun).y-hp+.001);float haze=exp(-max(0.,length(hp)-1.6)*.20);float gl=disc*exp(-r*2.6);float tt=1.;
 if(cir>.01){float a=cirrus(hp);c=mix(c,mix(lit,warm,.25)+gl*.25,a*cir*.86*haze);tt*=1.-a*cir*.55*haze;}
 if(floc>.01){float a=tuft(hp),o=tuft(hp+hl*.10)*.6+tuft(hp+hl*.22)*.4;float li=clamp(1.12-o*.62*a,0.,1.);vec3 k=mix(shd*1.12,lit,li)+warm*gl*(1.-a*.6)*.4;c=mix(c,mix(sky,k,haze),a*floc*.97);tt*=1.-a*floc*.93;}
 float t=1./rd.y,t1=min(mix(2.25,1.62,flt)/rd.y,t+4.2),st=(t1-t)/34.;t+=st*fract(52.98*fract(dot(gl_FragCoord.xy,vec2(.0671,.00584))));
 float tr=1.;vec3 ac=vec3(0.);float mu=max(0.,dot(rd,normalize(dir(sun))));float sil=pow(mu,24.)*disc;
 if(cov>.03)for(int i=0;i<34;i++){if(tr<.02)break;vec3 p=rd*t;float e=den(p,true);
  if(e>.005){float o=den(p+ld*.13,false)+den(p+ld*.32,false)*1.5+den(p+ld*.62,false)*1.8;
   float li=exp(-o*1.15)*.85+exp(-o*.28)*.22;float h=clamp((p.y-1.)/mix(1.25,.62,flt),0.,1.);
   vec3 k=mix(shd*(.72+.45*h),lit,clamp(li,0.,1.))+warm*sil*exp(-o*.8)*.5;
   k=mix(k,sky,1.-exp(-max(0.,t-2.2)*.16));
   float al=1.-exp(-e*st*11.);ac+=k*al*tr;tr*=1.-al;}
  t+=st;}
 c=c*tr+ac;c=1.-(1.-clamp(c,0.,1.))*exp(-min(L,vec3(1.2))*.22*(1.-tr));
 // 雨后的彩虹：红在外紫在里，外面再淡淡一道
 if(rb>.01){vec2 q=(cu-vec2(.70,mix(-.60,-.40,step(.01,hz))))*vec2(as,1.);float l=length(q);for(int k=0;k<2;k++){float x=k==0?(l-1.13)/.15:1.-(l-1.41)/.19;float a=smoothstep(0.,.22,x)*smoothstep(1.,.93,x)*(k==0?.62:.17)*rb*mix(.45,1.,tr)*(.75+.35*n3(vec3(u*5.,T*.05)));
   vec3 h=clamp(abs(mod(pow(1.-clamp(x,0.,1.),1.35)*4.6+vec3(0.,4.,2.),6.)-3.)-1.,0.,1.);h=mix(vec3(.55),h,.85);c=mix(c,c*.42+h*.72,a);}c+=rb*.08*smoothstep(1.16,1.0,l);}
 gl_FragColor=vec4(c+(h2(gl_FragCoord.xy)-.5)/200.,clamp(tr*tt,0.,1.));}