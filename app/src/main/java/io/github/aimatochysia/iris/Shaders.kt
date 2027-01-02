package io.github.aimatochysia.iris

/**
 * Every picture's position is worked out here from its number and the clock, so the processor sends
 * a few numbers per layer and nothing per picture. The browser mockup runs the same code.
 */
const val VERTEX = """#version 300 es
precision highp float; precision highp int;
uniform vec2 uRes, uSize, uSpeed, uAlpha;
uniform float uT, uL, uDir, uVar, uLinger, uIn, uOut, uSway, uSpin, uRag, uStag, uRev, uFace, uCorner;
uniform int uMotion, uN, uImgN, uArea, uSeed;
uniform vec2 uAsp[24]; // the part of the square cell each picture fills
uniform float uArt[24], uCell; // how many dots long a piece of pixel art is, and the cell it lies in
out highp vec2 vUv; out float vA; flat out float vPic, vArt;
const float PI = 3.14159265;
uint pcg(uint v){ uint s = v*747796405u + 2891336453u; uint w = ((s >> ((s >> 28u) + 4u)) ^ s)*277803737u; return (w >> 22u) ^ w; }
float h(int i, int k){ return float(pcg(uint(i) + pcg(uint(k)*7919u + uint(uSeed))) >> 8u)/16777215.; }
float area(float x){ return uArea==1 ? (x<.5 ? x*.5 : 1.-(1.-x)*.5) : uArea==2 ? x*.42 : uArea==3 ? .58+x*.42 : x; }
vec3 rim(float d, vec2 r, float c){ // point and heading on a rounded rectangle
  vec2 s = r - c; float q = c*PI*.5, P = 4.*(s.x+s.y) + 4.*q; d = fract(d)*P;
  for (int k=0;k<4;k++){
    float a = float(k)*PI*.5; vec2 e = (k%2==0) ? s : s.yx; vec2 R = (k%2==0) ? r : r.yx; vec2 p; float t;
    if (d < 2.*e.x) { p = vec2(-e.x+d, -R.y); t = 0.; }
    else if (d < 2.*e.x+q) { float b=(d-2.*e.x)/c; p = vec2(e.x+sin(b)*c, -e.y-cos(b)*c); t = b; }
    else { d -= 2.*e.x+q; continue; }
    return vec3(mat2(cos(a),sin(a),-sin(a),cos(a))*p, a+t);
  }
  return vec3(0);
}
void main(){
  float S = min(uRes.x, uRes.y); int i = gl_InstanceID; float fi = float(i), n = float(uN), t = uT;
  vec2 q = vec2(gl_VertexID & 1, gl_VertexID >> 1);
  float sz = mix(uSize.x, uSize.y, h(i,1))*S*.01, v = mix(uSpeed.x, uSpeed.y, h(i,2));
  float a = uDir + (h(i,3)-.5)*2.*uVar, r3 = h(i,4), rot = 0., sc = 1., al = 1.;
  vec2 d = vec2(cos(a), sin(a)), p = vec2(-d.y, d.x), c = uRes*.5, pos = c;
  float ext = (abs(d.x)*uRes.x + abs(d.y)*uRes.y)*.5 + sz*.55, wide = abs(p.x)*uRes.x + abs(p.y)*uRes.y;
  float env = smoothstep(0., max(uIn,.01), t)*(1.-smoothstep(uL-max(uOut,.01), uL, t));
  int pick = i;
  vec2 rag = vec2(-1.+h(i,13)*uRag*.8, 1.-h(i,14)*uRag*.8)*ext; // where this one starts and ends along its way
  if (uMotion == 0) {                       // drift: one pass across, slow in the middle
    float t0 = uStag*.6*uL*fract(fi*.7548777+h(7,8)), T = min(uL-t0, uL*(1.-.6*uStag)/max(v,.2)), u = (t-t0)/T;
    float e = clamp(u,0.,1.), k = 2.*e-1., m = (rag.x+rag.y)*.5 + (h(i,10)-.5)*1.3*max(0., (rag.y-rag.x)*.5-sz*.3), slow = m + k*k*k*(k<0. ? m-rag.x : rag.y-m), lane = area(fract(fi*.6180340+h(3,9)));
    pos = c + d*mix(mix(rag.x, rag.y, e), slow, uLinger) + p*((lane-.5)*wide + sin(t*.9+r3*6.3)*uSway*sz*.4);
    al = step(0.,u)*step(u,1.)*smoothstep(0., max(uIn,.01), t-t0)*(1.-smoothstep(T-max(uOut,.01), T, t-t0));
  } else if (uMotion <= 2) {                // stream and float: endless, new lane every pass
    float P = (uMotion==1 ? 1.5 : 4.5)/max(v,.1), x = t/P + r3 - (P < uL*.45 ? 1. : 0.), u = fract(x); int k = int(floor(x));
    pick = i + (k+8)*uN; float lane = h(pick,5);
    if (uMotion==1) al = x < 0. ? 0. : 1.; else if (x < 0.) al = 0.;
    rag = vec2(-1.+h(pick,13)*uRag*.8, 1.-h(pick,14)*uRag*.8)*ext; if (uRag > 0.) al *= smoothstep(0.,.15,u)*(1.-smoothstep(.85,1.,u));
    pos = c + d*mix(rag.x, rag.y, u) + p*((lane-.5)*wide*1.05 + sin(t*(1.2+r3)+r3*6.3)*uSway*S*.07);
    if (uMotion==2) { float pop = mix(.6, 1.15, h(pick,6)); sc = 1. + .3*smoothstep(pop-.03, pop, u); al *= 1.-smoothstep(pop-.02, pop, u); }
    al *= env;
  } else if (uMotion == 3) {                // blink: a new place every time
    float P = 1.8/max(v,.1), x = t/P + r3, u = fract(x); pick = i + int(floor(x))*uN;
    pos = vec2(h(pick,5), area(h(pick,6)))*uRes; float b = sin(PI*u); al = b*b*env; sc = .55+.45*b;
  } else if (uMotion == 4) {                // zoom: out of the middle, towards you
    float P = 2.6/max(v,.1), x = t/P + r3, u = fract(x); pick = i + int(floor(x))*uN; if (uRev > .5) u = 1.-u;
    float g = h(pick,5)*2.*PI, k = pow(u, 2.3); pos = c + vec2(cos(g), sin(g))*length(uRes)*(.05+.62*k)*(.45+.75*h(pick,6));
    sc = .08+1.7*k; al = smoothstep(0.,.25,u)*(1.-smoothstep(.85,1.,u))*env; rot = uFace > .5 ? g : 0.;
  } else if (uMotion == 5) {                // burst: fireworks, pulled along the direction
    int B = max(1, min(4, uN/12)), g = i % B; float P = 2.1/max(uSpeed.y,.1), x = t/P - float(g)/float(B), u = fract(x); pick = i+(int(floor(x))+4)*uN;
    int o = g + int(floor(x))*17; vec2 o2 = vec2(.18+.64*h(o,5), area(.14+.5*h(o,6)))*uRes; float w = h(pick,7)*2.*PI, R = S*(.2+.28*sqrt(h(pick,8)));
    pos = o2 + vec2(cos(w), sin(w))*R*(1.-exp(-4.5*u)) + d*u*u*S*.3; al = (x<0.?0.:1.)*(1.-smoothstep(.5,1.,u))*env; sc = 1.-.5*u; rot = uFace > .5 ? w : 0.;
  } else if (uMotion == 6) {                // orbit
    float w = fi/n*2.*PI + t*v*(uRev>.5?-1.1:1.1); vec2 R = uRes*.5*(.62+.3*r3+.06*uSway*sin(t*2.+r3*6.)); pos = c + vec2(cos(w), sin(w))*R;
    al = env; sc = env; rot = uFace > .5 ? w+(uRev>.5?-PI*.5:PI*.5) : 0.;
  } else if (uMotion == 7) {                // edge: along the rounded rim of the screen
    float s = uRev>.5?-1.:1., tail = fi/n; vec3 e = rim(s*(t*uSpeed.y*.22 - tail*mix(1.,.42,uStag)), uRes*.5-sz*.18, max(2.,uCorner-sz*.18));
    pos = c + e.xy; sc = mix(1., 1.-.75*tail, uStag); al = mix(1., 1.-tail, uStag)*env; rot = uFace > .5 ? e.z+(s<0.?PI:0.) : 0.;
  } else if (uMotion == 8) {                // swirl
    float P = 3.6/max(v,.1), x = t/P + r3, u = fract(x); pick = i+int(floor(x))*uN; float k = uRev>.5 ? u : 1.-u, w = h(pick,5)*2.*PI + k*5.5;
    pos = c + vec2(cos(w), sin(w))*uRes*(.05+.68*k); al = sin(PI*u)*env; sc = .35+.75*k;
  } else {                                  // pulse: a double beat
    float b = fract(t*v*.8), z = exp(-pow((b-.14)*9.,2.)) + .65*exp(-pow((b-.4)*9.,2.));
    pos = uN==1 ? vec2(.5,area(.5))*uRes : vec2(fract(fi*.618034+.31), area(fract(fi*.7548777+.2)))*uRes; sc = (.75+.35*z)*mix(.6,1.,smoothstep(0.,max(uIn,.01),t)); al = env*(.7+.3*z);
  }
  if (uFace > .5 && uMotion <= 2) rot = a;
  if (uFace > .5) rot -= PI*.5;             // pictures are drawn heading down
  if (uSpin > 0.) rot += r3*6.283*step(uFace,.5) + (r3-.5)*uSpin*t*4.;
  vec2 m = pos/uRes; float mid = 1.-smoothstep(.55,1.05, length((m-.5)*vec2(2.1,2.1)));
  if (uArea==1) al *= 1.-.9*mid; else if (uArea==2) al *= 1.-smoothstep(.4,.62,m.y); else if (uArea==3) al *= smoothstep(.38,.6,m.y);
  int idx = int(h(pick,11)*float(uImgN)*.9999); float art = uArt[idx];
  if (art > 0.) { float k = sz/art; sz = uCell*(k < .75 ? k : max(1., floor(k+.5))); } // whole dots, unless it has to be smaller than it was drawn
  vec2 g = (q-.5)*uAsp[idx]*sz*sc; g = mat2(cos(rot), sin(rot), -sin(rot), cos(rot))*g;
  vec2 o = (pos+g)/uRes*2.-1.; gl_Position = al < .003 ? vec4(2,2,2,1) : vec4(o.x, -o.y, 0, 1);
  vUv = .5+(q-.5)*uAsp[idx]; vA = al*mix(uAlpha.x, uAlpha.y, h(pick,12)); vPic = float(idx); vArt = art;
}"""

/** With [uHard], for scenes made of dots, every dot is either there or not, in fewer shades. Real pixel art keeps the colours it has. */
const val FRAGMENT = """#version 300 es
precision mediump float; precision mediump sampler2DArray;
in highp vec2 vUv; in float vA; flat in float vPic, vArt; uniform sampler2DArray uTex; uniform vec4 uTint; uniform float uAdd, uHard; uniform highp float uCell; out vec4 o;
void main(){ vec4 c = texture(uTex, vec3(vUv, vPic)); if (vArt > 0.) c = textureLod(uTex, vec3((floor(vUv*uCell)+.5)/uCell, vPic), 0.);
  if (uHard > 0. && vArt <= 0.) {
    float a = vArt < 0. ? floor(c.a*3.+.4)/3. : step(.5, c.a); if (a == 0.) discard;
    float m = max(c.r, max(c.g, c.b))/c.a; c = vec4(c.rgb/c.a*(floor(m*9.+.5)/9./max(m,.01))*a, a);
  }
  float l = c.a > 0. ? dot(c.rgb, vec3(.3,.59,.11))/c.a : 0.;
  c.rgb = mix(c.rgb, uTint.rgb*c.a*(.3+.8*l), uTint.a); c *= vA; o = vec4(c.rgb, c.a*(1.-uAdd)); }"""
