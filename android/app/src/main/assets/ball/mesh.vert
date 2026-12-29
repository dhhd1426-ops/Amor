layout(location=0) in vec2 g;
void main(){ vec3 q=turn(texelFetch(uRib,ivec2(g),0).xyz*uSz)+vec3(0.,0.,.10); gl_Position=cam(q); gl_Position.z=clamp(-(q.z-.032)*.45,-.99,.99); }
