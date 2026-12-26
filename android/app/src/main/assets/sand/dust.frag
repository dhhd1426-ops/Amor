#version 300 es
precision highp float;in vec4 col;in vec2 dot_;out vec4 o;
void main(){vec2 p=gl_PointCoord*2.-1.;float l=length(p);
  if(dot_.y>.5){float g=max(0.,1.-l*l);o=vec4(col.rgb,col.a*g*g);return;}
  float r=l*(dot_.x+1.5)*.5;o=vec4(col.rgb,col.a*clamp(dot_.x*.5+.5-r,0.,1.));}   // 边上按半个像素化开，走起来不一跳一跳
