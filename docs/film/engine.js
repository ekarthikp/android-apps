// The camera, the lights and the materials of the film. Every frame is several exposures added up:
// each one moves the clock, the lens, the pixel grid and the lamps a little, which gives real motion blur,
// depth of field, clean edges, soft shadows and shaded corners in one go.
import * as THREE from 'three';
export { THREE };
const V3=THREE.Vector3;
export const lin=(h)=>{const n=parseInt(h.slice(1),16);const f=(v)=>{v/=255;return v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4)};return [f(n>>16&255),f(n>>8&255),f(n&255)]};
export const mixc=(a,b,t)=>[a[0]+(b[0]-a[0])*t,a[1]+(b[1]-a[1])*t,a[2]+(b[2]-a[2])*t];

const COMMON=`precision highp float;precision highp int;precision highp sampler2DShadow;precision highp sampler2DArray;
uniform sampler2D env;uniform sampler2DShadow shK,shA;uniform vec3 L,La,keyC,ambC;uniform float keyI,ambI,envI,envS,aW;uniform vec3 eye;uniform vec2 kTx;uniform float turn;uniform vec4 wave;
in vec3 vP;in vec3 vN;in vec4 vK;in vec4 vA;
vec3 E(vec3 d,float r){d/=abs(d.x)+abs(d.y)+abs(d.z);vec2 e=d.y>=0.?d.xz:(1.-abs(d.zx))*vec2(d.x<0.?-1.:1.,d.z<0.?-1.:1.);vec3 c=textureLod(env,e*.5+.5,max(r,envS*1.12)*6.).rgb;c*=c*3.4;return mix(c,dot(c,vec3(.3,.5,.2))*vec3(.86,.88,1.16),envS);}
float ign(vec2 p){return fract(52.9829189*fract(dot(p,vec2(.06711056,.00583715))));}
float inBox(vec3 q){return step(0.,q.x)*step(q.x,1.)*step(0.,q.y)*step(q.y,1.)*step(q.z,1.);}
float keyS2(vec3 N,float rad){vec3 q=vK.xyz/vK.w*.5+.5;float b=.0016+.004*(1.-max(dot(N,L),0.));float a=(ign(gl_FragCoord.xy)+turn)*6.2831853;vec2 o=vec2(cos(a),sin(a))*kTx*rad;float s=texture(shK,vec3(q.xy+o,q.z-b))+texture(shK,vec3(q.xy-o,q.z-b));return mix(1.,s*.5,inBox(q));}
float keyS(vec3 N){return keyS2(N,1.6);}
float ambS2(vec3 N,float rad){vec3 q=vA.xyz/vA.w*.5+.5;float a=(ign(gl_FragCoord.yx+7.)+turn*1.618)*6.2831853;vec2 o=vec2(cos(a),sin(a))*rad*sqrt(fract(turn*3.7+ign(gl_FragCoord.xy+31.)));float s=texture(shA,vec3(q.xy+o,q.z-.004));return mix(1.,s,inBox(q));}
float ambS(vec3 N){vec3 q=vA.xyz/vA.w*.5+.5;float s=texture(shA,vec3(q.xy,q.z-.004));return mix(1.,s,inBox(q));}
float waveIn(){return 1.-smoothstep(wave.z-wave.w,wave.z+wave.w,distance(gl_FragCoord.xy,wave.xy));}
struct Lit{float key;float amb;vec3 dif;};
Lit light(vec3 N){Lit l;l.key=max(dot(N,L),0.)*keyS(N);float c=max(dot(N,La),0.);l.amb=mix(.5+.5*N.y*.4+.1*N.z,c*2.*ambS(N),aW);l.dif=keyC*l.key*keyI+ambC*l.amb*ambI;return l;}
vec3 gloss(vec3 N,vec3 V,vec3 F0,float r,Lit l){float nv=max(dot(N,V),0.);vec3 F=F0+(max(vec3(1.-r),F0)-F0)*pow(1.-nv,5.);vec3 R=reflect(-V,N);vec3 H=normalize(L+V);float a=max(r*r,.0015),d=dot(N,H);d=d*d*(a*a-1.)+1.;float D=min(a*a/(3.14159*d*d),60.);return E(R,r)*F*envI*mix(.35,1.,clamp(l.amb,0.,1.))+keyC*keyI*D*F*l.key*.22;}
`;
const VCOMMON=`precision highp float;uniform mat4 lmK,lmA;out vec3 vP;out vec3 vN;out vec4 vK;out vec4 vA;
vec3 qr(vec4 q,vec3 v){return v+2.*cross(q.xyz,cross(q.xyz,v)+q.w*v);}
void put(vec3 w,vec3 n){vP=w;vN=n;vK=lmK*vec4(w,1.);vA=lmA*vec4(w,1.);gl_Position=projectionMatrix*viewMatrix*vec4(w,1.);}
`;
const SLAB=`vec3 slabP(vec3 h,float R,float e){return vec3(aS.xy*(h.xy-R)+aD.xy*((R-e)+e*aD.z),aS.z*(h.z-e)+e*aD.w);}
vec3 slabN(){return normalize(vec3(aD.xy*aD.z,aD.w)+vec3(0.,0.,aS.w*aS.z));}`;

/** A slab with round corners and soft edges whose size is decided in the vertex shader, so corners never stretch. */
export function slabGeo(nc=4,ne=2){
  const S=[],D=[],I=[]; const ring=[]; for(let c=0;c<4;c++){const sx=[1,-1,-1,1][c],sy=[1,1,-1,-1][c];for(let k=0;k<=nc;k++){const a=(c+k/nc)*Math.PI/2;ring.push([sx,sy,Math.cos(a),Math.sin(a)])}}
  const rows=[]; for(let i=0;i<=ne;i++){const p=Math.PI/2*(1-i/ne);rows.push([1,Math.cos(p),Math.sin(p)])} for(let i=0;i<=ne;i++){const p=-Math.PI/2*(i/ne);rows.push([-1,Math.cos(p),Math.sin(p)])}
  for(const[z,cp,sp]of rows)for(const[sx,sy,dx,dy]of ring){S.push(sx,sy,z,0);D.push(dx,dy,Math.abs(cp)<1e-6?0:cp,sp)}
  const n=ring.length; for(let r=0;r<rows.length-1;r++)for(let k=0;k<n;k++){const a=r*n+k,b=r*n+(k+1)%n,c=a+n,d=b+n;I.push(a,c,b,b,c,d)}
  const f=S.length/4;S.push(0,0,1,1);D.push(0,0,0,1);const b=f+1;S.push(0,0,-1,1);D.push(0,0,0,-1);
  for(let k=0;k<n;k++){I.push(f,k,(k+1)%n);const o=(rows.length-1)*n;I.push(b,o+(k+1)%n,o+k)}
  const g=new THREE.InstancedBufferGeometry();g.setAttribute('aS',new THREE.Float32BufferAttribute(S,4));g.setAttribute('aD',new THREE.Float32BufferAttribute(D,4));g.setAttribute('position',new THREE.Float32BufferAttribute(new Float32Array(S.length/4*3),3));g.setIndex(I);g.instanceCount=1;return g}

function ridgeGeo(ns=14,nt=30){const U=[],I=[];for(let i=0;i<=ns;i++)for(let j=0;j<nt;j++)U.push(i/ns,j/nt*Math.PI*2,0);for(let i=0;i<ns;i++)for(let j=0;j<nt;j++){const a=i*nt+j,b=i*nt+(j+1)%nt;I.push(a,b,a+nt,b,b+nt,a+nt)}const g=new THREE.InstancedBufferGeometry();g.setAttribute('position',new THREE.Float32BufferAttribute(U,3));g.setIndex(I);return g}

/** The outline of the horn exactly as the app draws it (Horn.kt), in units of 100 dp, lying along x from 0 to w. */
export function hornShape(w,h,n,gap){const lean0=w/n*.55*2,W=w-lean0,thick=h*.86,thin=Math.max(h*.09,.007),pitch=W/n;const H=x=>(thick-thin)*Math.pow(Math.max(0,1-x/W),.8)+thin;const out=[];for(let i=0;i<n;i++){const x0=i*pitch,x1=(i+1)*pitch,h0=H(x0),h1=H(x1),lean=pitch*.55,a=lean*h0/thick,b=lean*h1/thick;out.push({l:x0+gap/2+lean,r:x1-gap/2+lean,h0,h1,a,b,lean,bulge:Math.max(.0045,h0*.075)})}return out}

const halton=(i,b)=>{let f=1,r=0;while(i>0){f/=b;r+=f*(i%b);i=Math.floor(i/b)}return r};

export class Stage{
  constructor(W,H,{shadow=1536,ambShadow=1024,span=13}={}){
    this.W=W;this.H=H;this.span=span;
    const r=this.r=new THREE.WebGLRenderer({antialias:false,preserveDrawingBuffer:true,alpha:false,powerPreference:'high-performance'});r.setPixelRatio(1);r.setSize(W,H);r.outputColorSpace=THREE.LinearSRGBColorSpace;r.autoClear=false;r.sortObjects=true;
    const HF={type:THREE.HalfFloatType,format:THREE.RGBAFormat,minFilter:THREE.LinearFilter,magFilter:THREE.LinearFilter,depthBuffer:false};
    this.hdr=new THREE.WebGLRenderTarget(W,H,{...HF,depthBuffer:true});this.acc=new THREE.WebGLRenderTarget(W,H,{...HF,type:THREE.FloatType,minFilter:THREE.NearestFilter,magFilter:THREE.NearestFilter});
    const bw=W>>2,bh=H>>2;this.b0=new THREE.WebGLRenderTarget(bw,bh,HF);this.b1=new THREE.WebGLRenderTarget(bw,bh,HF);
    const sm=n=>{const t=new THREE.WebGLRenderTarget(n,n,{depthTexture:new THREE.DepthTexture(n,n,THREE.UnsignedIntType)});t.depthTexture.compareFunction=THREE.LessEqualCompare;t.depthTexture.minFilter=t.depthTexture.magFilter=THREE.LinearFilter;return t};
    this.sK=sm(shadow);this.sA=sm(ambShadow);this.lc=new THREE.OrthographicCamera(-1,1,1,-1,1,80);
    this.cam=new THREE.PerspectiveCamera(26,W/H,.5,120);this.scene=new THREE.Scene();
    this.G={env:{value:this.studio()},shK:{value:this.sK.depthTexture},shA:{value:this.sA.depthTexture},lmK:{value:new THREE.Matrix4()},lmA:{value:new THREE.Matrix4()},L:{value:new V3()},La:{value:new V3(0,0,1)},keyC:{value:new V3(1,.97,.93)},ambC:{value:new V3(.75,.78,1)},keyI:{value:1.7},ambI:{value:.62},envI:{value:1},envS:{value:0},aW:{value:.72},eye:{value:new V3()},turn:{value:0},kTx:{value:new THREE.Vector2(1/shadow,1/shadow)},wave:{value:new THREE.Vector4(0,0,-10,1)}};
    this.key=new V3(-.42,.62,.78).normalize();this.exposure=1;this.bloom=.10;this.vig=.32;this.grain=1;
    const tri=new THREE.BufferGeometry();tri.setAttribute('position',new THREE.Float32BufferAttribute([-1,-1,0,3,-1,0,-1,3,0],3));
    this.fs=new THREE.Mesh(tri);this.fs.frustumCulled=false;this.fsS=new THREE.Scene();this.fsS.add(this.fs);this.fsC=new THREE.Camera();
    const F=(frag,uni,extra={})=>new THREE.ShaderMaterial({glslVersion:THREE.GLSL3,depthTest:false,depthWrite:false,uniforms:uni,vertexShader:`out vec2 u;void main(){u=position.xy*.5+.5;gl_Position=vec4(position.xy,0.,1.);}`,fragmentShader:`precision highp float;in vec2 u;out vec4 o;${frag}`,...extra});
    this.mAdd=F(`uniform sampler2D t;uniform float k;void main(){vec3 c=min(texelFetch(t,ivec2(gl_FragCoord.xy),0).rgb,vec3(24.));o=vec4(c*k,1.);}`,{t:{value:this.hdr.texture},k:{value:1}},{blending:THREE.CustomBlending,blendSrc:THREE.OneFactor,blendDst:THREE.OneFactor,blendEquation:THREE.AddEquation});
    this.mDown=F(`uniform sampler2D t;uniform vec2 px;void main(){vec3 c=vec3(0.);for(int i=0;i<4;i++)for(int j=0;j<4;j++)c+=texelFetch(t,ivec2(gl_FragCoord.xy)*4+ivec2(i,j),0).rgb;c/=16.;float l=max(c.r,max(c.g,c.b));o=vec4(c*smoothstep(.72,1.7,l),1.);}`,{t:{value:this.acc.texture},px:{value:new THREE.Vector2()}});
    this.mBlur=F(`uniform sampler2D t;uniform vec2 d;void main(){vec3 c=vec3(0.);float w=0.;for(int i=-14;i<=14;i++){float g=exp(-float(i*i)/74.);c+=texture(t,u+d*float(i)).rgb*g;w+=g;}o=vec4(c/w,1.);}`,{t:{value:null},d:{value:new THREE.Vector2()}});
    this.mFin=F(`uniform sampler2D t,b;uniform float ex,bl,vg,gr,seed;uniform vec2 res;float h(vec2 p){vec3 q=fract(vec3(p.xyx)*.1031);q+=dot(q,q.yzx+33.33);return fract((q.x+q.y)*q.z);}
      vec3 sh(vec3 x){return mix(x,.8+.2*(1.-exp(-(x-.8)/.2)),step(.8,x));}
      void main(){vec3 c=texelFetch(t,ivec2(gl_FragCoord.xy),0).rgb+texture(b,u).rgb*bl;c*=ex;vec2 q=(u-.5)*vec2(res.x/res.y,1.)/max(res.x/res.y,1.);c*=1.-vg*smoothstep(.18,1.05,dot(q,q)*2.6);c=sh(max(c,0.));c=mix(c*12.92,1.055*pow(c,vec3(1./2.4))-.055,step(.0031308,c));float n=h(gl_FragCoord.xy+seed)+h(gl_FragCoord.xy*1.7+seed+9.)-1.;o=vec4(c+n*gr*1.6/255.,1.);}`,{t:{value:this.acc.texture},b:{value:this.b0.texture},ex:{value:1},bl:{value:.1},vg:{value:.3},gr:{value:1},seed:{value:0},res:{value:new THREE.Vector2(W,H)}});
    this.casters=[];
    this.px=new Uint8Array(4);
  }
  /** A room with a big soft window, a cool strip and a warm floor: what shiny things reflect. */
  studio(){const c=document.createElement('canvas');c.width=1024;c.height=512;const x=c.getContext('2d');const g=x.createLinearGradient(0,0,0,512);g.addColorStop(0,'#5a5488');g.addColorStop(.45,'#332e58');g.addColorStop(.62,'#1c1836');g.addColorStop(1,'#4a2f45');x.fillStyle=g;x.fillRect(0,0,1024,512);
    const box=(u,v,w,h,col,bl)=>{x.save();x.filter=`blur(${bl}px)`;x.fillStyle=col;x.beginPath();x.roundRect(u*1024-w/2,v*512-h/2,w,h,14);x.fill();x.restore()};
    // u: 0 = -x, .25 = away (-z)... (+z, towards the camera) is .75
    box(.84,.25,150,118,'#ffffff',9);box(.60,.36,34,190,'#bcd4ff',7);box(.97,.44,30,210,'#ffd9b8',9);box(.02,.44,26,210,'#ffd9b8',9);box(.74,.02,300,30,'#d8d4ff',12);box(.36,.3,120,90,'#8f86d8',18);box(.16,.5,60,120,'#7fd8d0',20);box(.72,.93,420,46,'#b0708a',22);
    const src=x.getImageData(0,0,1024,512).data,N=512,o=document.createElement('canvas');o.width=o.height=N;const ox=o.getContext('2d'),im=ox.createImageData(N,N);
    for(let j=0;j<N;j++)for(let i=0;i<N;i++){let a=(i+.5)/N*2-1,b=(j+.5)/N*2-1,y=1-Math.abs(a)-Math.abs(b);if(y<0){const p=(1-Math.abs(b))*(a<0?-1:1),q=(1-Math.abs(a))*(b<0?-1:1);a=p;b=q}const l=Math.hypot(a,y,b);const u=(Math.atan2(b/l,a/l)*.15915494+.5)*1024|0,v=Math.acos(y/l)*.31830989*512|0;const s=(Math.min(511,v)*1024+(u&1023))*4,d=(j*N+i)*4;im.data[d]=src[s];im.data[d+1]=src[s+1];im.data[d+2]=src[s+2];im.data[d+3]=255}
    ox.putImageData(im,0,0);const t=new THREE.CanvasTexture(o);t.flipY=false;t.generateMipmaps=true;t.minFilter=THREE.LinearMipmapLinearFilter;t.colorSpace=THREE.NoColorSpace;return t}
  mat(vert,frag,uni={},extra={}){const{depth,...rest}=extra;return new THREE.ShaderMaterial({glslVersion:THREE.GLSL3,uniforms:{...this.G,...uni},vertexShader:VCOMMON+vert,fragmentShader:COMMON+'out vec4 o;\n'+frag,...rest})}
  depthMat(vert,uni={},extra={}){return new THREE.ShaderMaterial({glslVersion:THREE.GLSL3,uniforms:uni,vertexShader:`precision highp float;vec3 qr(vec4 q,vec3 v){return v+2.*cross(q.xyz,cross(q.xyz,v)+q.w*v);}\nvoid put(vec3 w,vec3 n){gl_Position=projectionMatrix*viewMatrix*vec4(w,1.);}\n`+vert,fragmentShader:`precision mediump float;out vec4 o;void main(){o=vec4(1.);}`,colorWrite:false,side:THREE.DoubleSide,...extra})}
  /** Adds a mesh; `depth` is what it looks like to the lamps (null = casts nothing). */
  add(mesh,depth,parent){mesh.frustumCulled=false;(parent||this.scene).add(mesh);if(depth)this.casters.push([mesh,depth]);mesh.userData.lit=mesh.material;return mesh}

  // ---- files
  cards(max,tiles){const g=slabGeo(5,2);const A=(n,k)=>{const a=new THREE.InstancedBufferAttribute(new Float32Array(max*k),k);a.setUsage(THREE.DynamicDrawUsage);g.setAttribute(n,a);return a};
    const a={pos:A('iP',4),quat:A('iQ',4),half:A('iH',4),fx:A('iF',4),tint:A('iT',4)};
    const v=`in vec4 aS;in vec4 aD;in vec4 iP;in vec4 iQ;in vec4 iH;in vec4 iF;in vec4 iT;out vec2 uv0;flat out float lay;out vec4 fx;out vec4 tn;out float fr;${SLAB}
      void main(){vec3 l=slabP(iH.xyz,.1,.022)*iP.w;vec3 n=slabN();uv0=slabP(iH.xyz,.1,.022).xy/iH.xy*.5+.5;fr=n.z;lay=iH.w;fx=iF;tn=iT;put(iP.xyz+qr(iQ,l),qr(iQ,n));}`;
    const f=`uniform sampler2DArray tiles;in vec2 uv0;flat in float lay;in vec4 fx;in vec4 tn;in float fr;
      void main(){vec3 N=normalize(vN),V=normalize(cameraPosition-vP);vec3 pic=texture(tiles,vec3(uv0,lay)).rgb;vec3 a=mix(vec3(.62,.61,.66),pic,smoothstep(.55,.8,fr));a=mix(a,tn.rgb,fx.x);Lit l=light(N);vec3 c=a*l.dif+gloss(N,V,vec3(.045),mix(.30,.22,fx.x),l);c+=a*fx.y;o=vec4(c*fx.z,1.);}`;
    const m=new THREE.Mesh(g,this.mat(v,f,{tiles:{value:tiles}}));
    const d=this.depthMat(`in vec4 aS;in vec4 aD;in vec4 iP;in vec4 iQ;in vec4 iH;${SLAB}\nvoid main(){put(iP.xyz+qr(iQ,slabP(iH.xyz,.1,.022)*iP.w),vec3(0.));}`);
    this.add(m,d);g.instanceCount=0;return {mesh:m,...a,set count(n){g.instanceCount=n},touch(){for(const k in a)a[k].needsUpdate=true}}}

  // ---- the horn
  horn(shape){const n=shape.length,g=ridgeGeo();const A=(name,k)=>{const a=new THREE.InstancedBufferAttribute(new Float32Array(n*k),k);a.setUsage(THREE.DynamicDrawUsage);g.setAttribute(name,a);return a};
    const a={A:A('rA',4),B:A('rB',4),C:A('rC',4),P:A('rP',4),S:A('rS',4)};shape.forEach((r,i)=>{a.A.setXYZW(i,r.l,r.r,r.h0,r.h1);a.B.setXYZW(i,r.a,r.b,r.lean,r.bulge);a.C.setXYZW(i,1,1,1,0);a.P.setXYZW(i,0,0,0,1);a.S.setXYZW(i,1,1,0,0)});g.instanceCount=n;
    // rS: thickness towards the camera, height, flat (0 = solid, 1 = printed on the screen), spare
    const body=`in vec4 rA;in vec4 rB;in vec4 rC;in vec4 rP;in vec4 rS;uniform mat4 M;
      vec3 R(float s,float t){float u=.5-.5*cos(3.14159265*s);float e=abs(2.*u-1.);float K=mix(4.2,14.,rS.z);float rho=pow(max(1.-pow(e,K),0.),1./K);float H0=rA.z*.5,H1=rA.w*.5;float H=((1.-u)*(1.-u)*H0+2.*u*(1.-u)*(H0+rB.w)+u*u*H1)*rho*rS.y;float c=cos(t),v=c*rho,k=(v+1.)*.5;
        float l=(1.-k)*(1.-k)*(rA.x-rB.x)+2.*k*(1.-k)*(rA.x+.1*rB.z)+k*k*(rA.x+rB.x);float r=(1.-k)*(1.-k)*(rA.y-rB.y)+2.*k*(1.-k)*(rA.y+.1*rB.z)+k*k*(rA.y+rB.y);vec3 p=vec3(mix(l,r,u),H*c,H*sin(t)*rS.x);vec3 m=vec3((rA.x+rA.y)*.5,0.,0.);return m+(p-m)*rP.w+rP.xyz;}`;
    const v=body+`out vec4 col;out float flt;out float across;void main(){float s=clamp(position.x,.004,.996),t=position.y;vec3 p=R(s,t),a=R(s+.004,t)-R(s-.004,t),b=R(s,t+.02)-R(s,t-.02);vec3 n=normalize(cross(b,a)+vec3(0.,0.,1e-9));if(position.x<.001)n=vec3(-1.,0.,0.);if(position.x>.999)n=vec3(1.,0.,0.);col=rC;flt=rS.z;across=sin(t);p=R(position.x,t);vec4 w=M*vec4(p,1.);mat3 nm=mat3(M);put(w.xyz,normalize(nm*n));}`;
    const f=`in vec4 col;in float flt;in float across;void main(){vec3 N=normalize(vN),V=normalize(cameraPosition-vP);Lit l=light(N);vec3 a=col.rgb;float nv=max(dot(N,V),0.);vec3 deep=a*a*.55;vec3 c=mix(deep,a,.55+.45*nv)*l.dif*.95;c+=a*(.16+.30*pow(1.-nv,2.5));c+=gloss(N,V,vec3(.055),.12,l)*1.15;c+=a*col.a;o=vec4(mix(c,a,flt),1.);}`;
    const M={value:new THREE.Matrix4()};const m=new THREE.Mesh(g,this.mat(v,f,{M},{side:THREE.DoubleSide}));this.add(m,this.depthMat(body+`void main(){put((M*vec4(R(position.x,position.y),1.)).xyz,vec3(0.));}`,{M}));return {mesh:m,M:M.value,n,...a,touch(){for(const k in a)a[k].needsUpdate=true}}}

  // ---- solid things: the phone's body, the plug, the drive, the folder
  slab({half,r,e,col,rough=.35,metal=0,emit=0,nc=10,ne=5,map=null,cast=true}){const g=slabGeo(nc,ne);const U={h:{value:new V3(...half)},R:{value:r},e:{value:e},col:{value:new V3(...col)},rough:{value:rough},metal:{value:metal},emit:{value:emit},map:{value:map},hasMap:{value:map?1:0},dim:{value:1}};
    const v=`in vec4 aS;in vec4 aD;uniform vec3 h;uniform float R,e;out vec2 uv0;out float fr;${SLAB}\nvoid main(){vec3 l=slabP(h,R,e);uv0=l.xy/h.xy*.5+.5;vec3 n=slabN();fr=n.z;put((modelMatrix*vec4(l,1.)).xyz,normalize(mat3(modelMatrix)*n));}`;
    const f=`uniform vec3 col;uniform float rough,metal,emit,hasMap,dim;uniform sampler2D map;in vec2 uv0;in float fr;void main(){vec3 N=normalize(vN),V=normalize(cameraPosition-vP);vec3 a=col;if(hasMap>.5&&fr>.9){vec4 m=texture(map,uv0);a=mix(a,m.rgb/max(m.a,.001),m.a);}Lit l=light(N);vec3 c=a*(1.-metal)*l.dif+gloss(N,V,mix(vec3(.045),a,metal),rough,l)+a*emit;o=vec4(c*dim,1.);}`;
    const m=new THREE.Mesh(g,this.mat(v,f,U));m.userData.U=U;return this.add(m,cast?this.depthMat(`in vec4 aS;in vec4 aD;uniform vec3 h;uniform float R,e;${SLAB}\nvoid main(){put((modelMatrix*vec4(slabP(h,R,e),1.)).xyz,vec3(0.));}`,U):null)}

  /** The wall behind everything: the colour of the world, lit and shadowed. Two colours, one inside the wave. */
  wall(){const U={a0:{value:new V3()},a1:{value:new V3()},b0:{value:new V3()},b1:{value:new V3()},dark:{value:1},pool:{value:new THREE.Vector4(0,1.5,9,.9)},soft:{value:new THREE.Vector2(2,.004)}};
    const v=`void main(){vec4 w=modelMatrix*vec4(position,1.);put(w.xyz,vec3(0.,0.,1.));}`;
    const f=`uniform vec3 a0,a1,b0,b1;uniform float dark;uniform vec4 pool;uniform vec2 soft;void main(){vec3 N=vec3(0.,0.,1.);float S=keyS2(N,soft.x),A=ambS2(N,soft.y);float d=length((vP.xy-pool.xy)/vec2(1.,1.25))/pool.z;float g=exp(-d*d*1.6);vec3 A0=mix(a1,a0,g),B0=mix(b1,b0,g);vec3 c=mix(A0,B0,waveIn());float s=mix(1.,.42+.58*S,pool.w)*mix(1.,.55+.45*A,pool.w);o=vec4(c*s*dark,1.);}`;
    const m=new THREE.Mesh(new THREE.PlaneGeometry(140,110),this.mat(v,f,U));m.renderOrder=5;m.userData.U=U;return this.add(m,null)}

  /** A picture (words, a label) hanging in the room. */
  sign(tex,w,h,{lit=.0,order=10}={}){const U={map:{value:tex},k:{value:1},alpha:{value:1},shade:{value:lit},cA:{value:new V3(1,1,1)}};
    const v=`out vec2 uv0;void main(){uv0=uv;put((modelMatrix*vec4(position,1.)).xyz,normalize(mat3(modelMatrix)*vec3(0.,0.,1.)));}`;
    const f=`uniform sampler2D map;uniform float k,alpha,shade;uniform vec3 cA;in vec2 uv0;void main(){vec4 m=texture(map,uv0,-.5);float s=1.;if(shade>0.){float S=keyS(vN),A=ambS(vN);s=mix(1.,(.35+.65*S)*(.5+.5*A),shade);}float a=m.a*alpha;if(a<.003)discard;o=vec4(m.rgb/max(m.a,.001)*cA*k*s,a);}`;
    const m=new THREE.Mesh(new THREE.PlaneGeometry(w,h),this.mat(v,f,U,{transparent:true,depthWrite:false}));m.renderOrder=order;m.userData.U=U;return this.add(m,null)}

  /** The glass front with the real app on it. A and B are two screens; B shows inside the wave (or by `mixB`). */
  screen(w,h,r){const U={a:{value:null},b:{value:null},mixB:{value:0},useWave:{value:0},lum:{value:1},hs:{value:new THREE.Vector2(w/2,h/2)},rad:{value:r},shade:{value:.3},sweep:{value:new THREE.Vector4(-9,.5,0,0)},flash:{value:new THREE.Vector4(0,0,0,0)},hole:{value:1}};
    const v=`out vec2 q;uniform vec2 half_;void main(){q=position.xy;put((modelMatrix*vec4(position,1.)).xyz,normalize(mat3(modelMatrix)*vec3(0.,0.,1.)));}`.replace('uniform vec2 half_;','');
    const f=`uniform sampler2D a,b;uniform float mixB,useWave,lum,rad,shade,hole;uniform vec2 hs;uniform vec4 sweep,flash;in vec2 q;void main(){vec2 d=abs(q)-hs+rad;float s=length(max(d,0.))+min(max(d.x,d.y),0.)-rad;if(s>.004)discard;vec2 uv=q/hs*.5+.5;vec3 N=normalize(vN),V=normalize(cameraPosition-vP);
      float w=useWave>.5?waveIn():0.;float m=max(mixB,w);vec3 c;if(m<=0.)c=texture(a,uv,-.6).rgb;else if(m>=1.)c=texture(b,uv,-.6).rgb;else c=mix(texture(a,uv,-.6).rgb,texture(b,uv,-.6).rgb,m);c*=lum;
      float S=keyS(N),O=ambS(N);c*=mix(1.,(.45+.55*S)*(.6+.4*O),shade);
      float hd=length(q-vec2(0.,hs.y-.255));c=mix(c,vec3(.002),hole*(1.-smoothstep(.088,.094,hd)));
      if(sweep.z>0.){float t=(q.x*.42+q.y-sweep.x)/sweep.y;c+=vec3(.75,.8,1.)*sweep.z*exp(-t*t);}
      if(flash.w>0.){float fd=length(q-flash.xy)-flash.z;c+=vec3(.6,.9,.95)*flash.w*exp(-fd*fd*5.);}
      c=mix(vec3(.004,.004,.007),c,smoothstep(.002,-.008,s));float nv=max(dot(N,V),0.);float F=.04+.9*pow(1.-nv,5.);c+=E(reflect(-V,N),.05)*F*envI*.6*mix(.35,1.,O);o=vec4(c,1.);}`;
    const g=new THREE.PlaneGeometry(w+.02,h+.02);const m=new THREE.Mesh(g,this.mat(v,f,U));m.userData.U=U;return this.add(m,null)}

  /** A soft round tube along points, for the cable. */
  tube(col,rad,seg=90,rs=12){const n=(seg+1)*rs,g=new THREE.BufferGeometry();const P=new THREE.Float32BufferAttribute(new Float32Array(n*3),3),N=new THREE.Float32BufferAttribute(new Float32Array(n*3),3);g.setAttribute('position',P);g.setAttribute('normal',N);const I=[];for(let i=0;i<seg;i++)for(let j=0;j<rs;j++){const a=i*rs+j,b=i*rs+(j+1)%rs;I.push(a,a+rs,b,b,a+rs,b+rs)}g.setIndex(I);
    const T=new THREE.Float32BufferAttribute(new Float32Array(n),1);g.setAttribute('along',T);for(let i=0;i<=seg;i++)for(let j=0;j<rs;j++)T.array[i*rs+j]=i/seg;
    const U={col:{value:new V3(...col)},pulse:{value:new THREE.Vector4(-1,.04,0,0)},glow:{value:new V3(1,1,1)}};const m=new THREE.Mesh(g,this.mat(`in float along;out float al;void main(){al=along;put((modelMatrix*vec4(position,1.)).xyz,normalize(mat3(modelMatrix)*normal));}`,`uniform vec3 col,glow;uniform vec4 pulse;in float al;void main(){vec3 N=normalize(vN),V=normalize(cameraPosition-vP);Lit l=light(N);float p=pulse.z*(exp(-pow((al-pulse.x)/pulse.y,2.)));if(pulse.w>0.){float k=fract(al*7.-pulse.x*7.);p=pulse.z*exp(-pow((k-.5)/.18,2.));}o=vec4(col*l.dif+gloss(N,V,vec3(.045),.38,l)+glow*p,1.);}`,U));m.userData.U=U;
    const c=new V3(),d=new V3(),up=new V3(0,0,1),a=new V3(),b=new V3();m.userData.along=(curve)=>{for(let i=0;i<=seg;i++){const t=i/seg;curve.getPoint(t,c);curve.getTangent(t,d);a.crossVectors(d,up).normalize();b.crossVectors(a,d);for(let j=0;j<rs;j++){const k=j/rs*Math.PI*2,cs=Math.cos(k),sn=Math.sin(k),q=(i*rs+j)*3;const nx=a.x*cs+b.x*sn,ny=a.y*cs+b.y*sn,nz=a.z*cs+b.z*sn;N.array[q]=nx;N.array[q+1]=ny;N.array[q+2]=nz;P.array[q]=c.x+nx*rad;P.array[q+1]=c.y+ny*rad;P.array[q+2]=c.z+nz*rad}}P.needsUpdate=N.needsUpdate=true};
    return this.add(m,this.depthMat(`void main(){put((modelMatrix*vec4(position,1.)).xyz,vec3(0.));}`))}

  lamp(dir,target,rt,span,G){const c=this.lc;c.left=c.bottom=-span;c.right=c.top=span;c.near=1;c.far=90;c.updateProjectionMatrix();c.position.copy(target).addScaledVector(dir,42);c.up.set(0,1,0);if(Math.abs(dir.y)>.97)c.up.set(1,0,0);c.lookAt(target);c.updateMatrixWorld();G.value.multiplyMatrices(c.projectionMatrix,c.matrixWorldInverse.copy(c.matrixWorld).invert());
    for(const[m,d]of this.casters)m.material=d;const hid=[];this.scene.traverseVisible(o=>{if(o.isMesh&&!this.casters.some(q=>q[0]===o)){hid.push(o)}});hid.forEach(o=>o.visible=false);
    this.r.setRenderTarget(rt);this.r.clear();this.r.render(this.scene,c);hid.forEach(o=>o.visible=true);for(const[m]of this.casters)m.material=m.userData.lit}

  /** set(t, i, n) puts the world in place for one exposure. shot = {n, shutter, aperture, focus, lampSize, target, span}. */
  expose(set,t,shot){const{r,cam,G}=this;const n=shot.n||8;r.setRenderTarget(this.acc);r.setClearColor(0,0);r.clear();const ax=new V3(),ay=new V3(),d=new V3(),tan=new V3();
    for(let i=0;i<n;i++){const j=i+1;const u=(i+.5)/n;set(t+(u-.5)*(shot.shutter??.5)/30,i,n);cam.updateMatrixWorld();cam.updateProjectionMatrix();G.turn.value=(i*.61803)%1;
      // the lamp has a size, and the sky is everywhere
      const s=shot.lampSize??.16,a1=halton(j,2)*Math.PI*2,r1=Math.sqrt(halton(j,3))*s;ax.crossVectors(this.key,new V3(0,1,0)).normalize();ay.crossVectors(ax,this.key);d.copy(this.key).addScaledVector(ax,Math.cos(a1)*r1).addScaledVector(ay,Math.sin(a1)*r1).normalize();G.L.value.copy(d);
      const z=1-.82*((i+.5)/n),ph=i*2.399963+.7,rr=Math.sqrt(1-z*z);tan.set(Math.cos(ph)*rr,Math.sin(ph)*rr*.85+.22,z).normalize();G.La.value.copy(tan);
      const span=shot.span||this.span,tg=shot.target||new V3();this.lamp(d,tg,this.sK,span,G.lmK);this.lamp(tan,tg,this.sA,span,G.lmA);
      const px=halton(j,2)-.5,py=halton(j,3)-.5;const e=cam.projectionMatrix.elements;const la=(shot.aperture||0)*Math.sqrt((i+.5)/n),lp=i*2.399963;const dx=Math.cos(lp)*la,dy=Math.sin(lp)*la;const f=shot.focus||20;
      e[8]+=px*2/this.W-dx*e[0]/f;e[9]+=py*2/this.H-dy*e[5]/f;cam.projectionMatrixInverse.copy(cam.projectionMatrix).invert();
      const right=new V3().setFromMatrixColumn(cam.matrixWorld,0),upv=new V3().setFromMatrixColumn(cam.matrixWorld,1);const keep=cam.position.clone();const mw=cam.matrixWorld.elements;mw[12]+=right.x*dx+upv.x*dy;mw[13]+=right.y*dx+upv.y*dy;mw[14]+=right.z*dx+upv.z*dy;cam.matrixWorldInverse.copy(cam.matrixWorld).invert();cam.matrixWorldAutoUpdate=false;
      r.setRenderTarget(this.hdr);r.setClearColor(0,1);r.clear();r.render(this.scene,cam);cam.matrixWorldAutoUpdate=true;cam.position.copy(keep);
      this.fs.material=this.mAdd;this.mAdd.uniforms.k.value=1/n;r.setRenderTarget(this.acc);r.render(this.fsS,this.fsC)}
    const pass=(m,to)=>{this.fs.material=m;r.setRenderTarget(to);r.render(this.fsS,this.fsC)};pass(this.mDown,this.b0);
    for(const k of[1,2.4]){const B=this.mBlur.uniforms;B.t.value=this.b0.texture;B.d.value.set(k/this.b0.width,0);pass(this.mBlur,this.b1);B.t.value=this.b1.texture;B.d.value.set(0,k/this.b0.height);pass(this.mBlur,this.b0)}
    const F=this.mFin.uniforms;F.ex.value=this.exposure;F.bl.value=this.bloom;F.vg.value=this.vig;F.gr.value=this.grain;F.seed.value=0;pass(this.mFin,null);r.getContext().readPixels(0,0,1,1,6408,5121,this.px)}
}
/** A stack of pictures for the files, all brought to one size. */
export function tileStack(list,size=512){const c=document.createElement('canvas');c.width=c.height=size;const x=c.getContext('2d',{willReadFrequently:true});const d=new Uint8Array(size*size*4*list.length);list.forEach((im,i)=>{x.imageSmoothingQuality='high';x.setTransform(1,0,0,-1,0,size);x.drawImage(im,0,0,size,size);d.set(x.getImageData(0,0,size,size).data,i*size*size*4)});const t=new THREE.DataArrayTexture(d,size,size,list.length);t.colorSpace=THREE.SRGBColorSpace;t.generateMipmaps=true;t.minFilter=THREE.LinearMipmapLinearFilter;t.magFilter=THREE.LinearFilter;t.anisotropy=1;t.needsUpdate=true;return t}
export function picture(src,{flip=true,mip=true,aniso=4}={}){const t=new THREE.Texture(src);t.colorSpace=THREE.SRGBColorSpace;t.flipY=flip;t.generateMipmaps=mip;t.minFilter=mip?THREE.LinearMipmapLinearFilter:THREE.LinearFilter;t.anisotropy=aniso;t.needsUpdate=true;return t}
