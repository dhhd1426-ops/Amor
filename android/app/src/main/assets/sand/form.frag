#version 300 es
precision highp float; precision highp int;
uniform mat3 B[6];uniform vec3 P1[6],P2[6],W1[6],W2[6];uniform vec4 S[6],Q[6]; // 六条带子此刻的姿态
// 「沙」项目沙球的那条带子，原样搬进显卡里算
vec3 rib(int r,float th,float v){
  float a1=S[r].x,a2=S[r].y,a3=S[r].z,sh=S[r].w,w=Q[r].x+Q[r].y*(sin(th+P1[r].x)*.65+sin(2.*th-P2[r].y)*.5),a=th+v*Q[r].z*sin(th*2.+P2[r].z);
  vec3 p=vec3(cos(a)+a1*sin(2.*a+P1[r].x)+a2*cos(3.*a+P2[r].x),sin(a)+a1*cos(2.*a+P1[r].y)+a2*sin(3.*a+P2[r].y),a1*1.5*sin(2.*a+P1[r].z)+a2*1.3*cos(3.*a+P2[r].z)+v*w);
  p.xy*=1.+v*w*Q[r].w;p=B[r]*p;
  p.x+=a3*(sin(p.y*1.8+W1[r].x+v*.3)-sin(W1[r].x)*.5);p.y+=a3*(sin(p.z*1.8+W1[r].y+v*.3)-sin(W1[r].y)*.5);p.z+=a3*(sin(p.x*1.8+W1[r].z+v*.3)-sin(W1[r].z)*.5);
  p+=a3*.55*sin(p.zxy*3.1-W2[r]+v*.45);
  return p*(1.-sh+sh/sqrt(dot(p,p)+.10));
}
out vec4 o;
// 先把六条带子的形状算成一张小表，每粒沙查表就知道自己该在哪、受多少光，不用各算各的
void main(){ivec2 c=ivec2(gl_FragCoord.xy);int r=c.y/17;float th=float(c.x)/512.*6.2831853,v=float(c.y-r*17)/8.-1.,h=.012;
  vec3 p=rib(r,th,v),n=normalize(cross(rib(r,th+h,v)-p,rib(r,th,v+h)-p)+1e-9);float back=smoothstep(.12,-.12,n.z);
  n*=n.z<0.?-1.:1.;o=vec4(p,dot(n,normalize(vec3(-.55,.62,.56)))-.55*back);}
