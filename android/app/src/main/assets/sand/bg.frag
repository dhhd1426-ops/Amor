#version 300 es
precision highp float;uniform vec4 V;uniform vec3 BA,BB;out vec4 o;
vec3 rgb(vec3 c){
  vec3 q=vec3(c.x+.3963377774*c.y+.2158037573*c.z,c.x-.1055613458*c.y-.0638541728*c.z,c.x-.0894841775*c.y-1.291485548*c.z);q=q*q*q;
  vec3 o=clamp(vec3(4.0767416621*q.x-3.3077115913*q.y+.2309699292*q.z,-1.2684380046*q.x+2.6097574011*q.y-.3413193965*q.z,-.0041960863*q.x-.7034186147*q.y+1.707614701*q.z),0.,1.);
  return mix(12.92*o,1.055*pow(o,vec3(1./2.4))-.055,step(.0031308,o));
}
float h1(vec2 p){vec3 q=fract(vec3(p.xyx)*.1031);q+=dot(q,q.yzx+33.33);return fract((q.x+q.y)*q.z);}
void main(){float y=1.-gl_FragCoord.y/V.y;vec3 c=mix(BA,BB,y);c.x+=(h1(floor(gl_FragCoord.xy/max(1.,.6*V.z)))-.5)*.022;o=vec4(rgb(vec3(min(c.x,1.),c.yz)),1.);}
