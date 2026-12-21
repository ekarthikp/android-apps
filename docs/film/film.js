import {THREE,Stage,lin,hornShape,tileStack,picture} from './engine.js';
import {fonts} from './art.js';
import {Phone,Card,Cable,Logo,SW,SH,px} from './scenes.js';
const V3=THREE.Vector3,Q=THREE.Quaternion,M4=THREE.Matrix4,E3=THREE.Euler;
const q=new URLSearchParams(location.search);const FMT=q.get('fmt')||'v';const VERT=FMT==='v';
export const W=VERT?1080:1920,H=VERT?1920:1080,FPS=30,END=25;const K=+q.get('k')||1,PW=Math.round(W*K),PH=Math.round(H*K);      // K: a small, quick preview
// ---------------------------------------------------------------- small maths
const cl=(x,a=0,b=1)=>Math.min(b,Math.max(a,x)),mix=(a,b,t)=>a+(b-a)*t,seg=(t,a,b)=>cl((t-a)/(b-a));
const line=x=>x,out3=x=>1-Math.pow(1-x,3),out5=x=>1-Math.pow(1-x,5),in3=x=>x*x*x,in2=x=>x*x,smooth=x=>x*x*(3-2*x),smoother=x=>x*x*x*(x*(6*x-15)+10);
const back=x=>1+2.4*Math.pow(x-1,3)+1.4*Math.pow(x-1,2);
const spring=(t,f=3.2,z=.42)=>{if(t<=0)return 0;const w=f*Math.PI*2,wd=w*Math.sqrt(1-z*z);return 1-Math.exp(-z*w*t)*(Math.cos(wd*t)+z*w/wd*Math.sin(wd*t))};
const pulse=(t,a,d)=>t<a?0:Math.exp(-(t-a)/d);
const rng=s=>()=>{s|=0;s=s+0x6D2B79F5|0;let t=Math.imul(s^s>>>15,1|s);t=t+Math.imul(t^t>>>7,61|t)^t;return((t^t>>>14)>>>0)/4294967296};
const track=(t,ks)=>{let i=0;while(i<ks.length-1&&t>=ks[i+1][0])i++;if(i>=ks.length-1)return ks[ks.length-1][1];const[a,p]=ks[i],[b,w,e=smoother]=ks[i+1];const k=e(seg(t,a,b)),r={};for(const c in p)r[c]=mix(p[c],w[c],k);return r};
const P=o=>({x:0,y:0,z:0,rx:0,ry:0,rz:0,s:1,...o});
// ---------------------------------------------------------------- the beats (120 a minute)
const CUT=2.5,DROP=3.5,DOCK=6.0,SWIPE=7.5,DRIVE=11.5,PLUG=12.0,MOVED=13.5,YOURS=14.5,NOTE=17.5,DARK=20.5,FINAL=23.5;
const SWIPES=[8,8.5,9,9.5,10,10.5,11],KEEP=3,BIN=['','2.3','5.4','10.0','10.0','11.8','12.7','15.6'];
const PALS=['bubblegum-light','blueprint-dark','matcha-light','cola-dark','reef-light','marigold-light'];const PALT=PALS.map((_,i)=>YOURS+i*.5);
const TICKS=[19.5,19.75,20.0],TYPE0=17.9,TYPE1=19.25;
const EDGES=[CUT,DROP,DOCK,PLUG,12.55,MOVED,DARK,FINAL,...PALT,...TICKS];const snap=(t,tf)=>{for(const e of EDGES){if(tf>=e-1e-6&&t<e)t=e;else if(tf<e-1e-6&&t>=e)t=e-1e-5}return t};
export const beats={CUT,DROP,DOCK,SWIPE,DRIVE,PLUG,MOVED,YOURS,NOTE,DARK,FINAL,SWIPES,KEEP,PALT,TICKS,TYPE0,TYPE1,END};
// ---------------------------------------------------------------- loading
const blob=async u=>{const r=await fetch(u);if(!r.ok)throw new Error(u);return r.blob()};
const img=async(u,o={})=>createImageBitmap(await blob(u),{premultiplyAlpha:'none',colorSpaceConversion:'none',...o});
const json=async u=>(await fetch(u)).json();
await fonts();
const PAL=await json('palettes.json');const tilesMeta=await json('out/tiles/tiles.json');
const tileImgs=await Promise.all(tilesMeta.map(t=>img(`out/tiles/${t.n}.png`)));
const sim=await json(`out/sim/${FMT}.json`);const simD=new Float32Array(await(await fetch(`out/sim/${FMT}.bin`)).arrayBuffer());
const S=new Stage(PW,PH,{span:VERT?7.2:11.5,shadow:VERT?1536:2048});export const stage=S;
/** Pictures of the real app, loaded when a frame needs them and let go when many others came since. */
const shelf=new Map();const REEL='reel/';
async function need(name){let e=shelf.get(name);if(e){shelf.delete(name);shelf.set(name,e);return e}const seq=/^(drive|move|type)-\d+$/.test(name);const b=await img(REEL+(seq?'seq/'+name+'.png':name+'.webp'),{imageOrientation:'flipY'});const t=picture(b,{flip:false,aniso:seq&&name[0]!=='t'?4:1});shelf.set(name,t);while(shelf.size>18){const[k,o]=shelf.entries().next().value;o.dispose();o.image?.close?.();shelf.delete(k)}return t}
const tex=n=>shelf.get(n);
// ---------------------------------------------------------------- words that hang in the room
function words(lines,{px=300,w=800,col='#fff',lead=.98,align='center',font='Gab',track=-.02}={}){const c=document.createElement('canvas'),x=c.getContext('2d');const f=`${w} ${px}px ${font}`;x.font=f;x.letterSpacing=(track*px)+'px';const ws=lines.map(l=>x.measureText(l).width),pad=px*.18;c.width=Math.ceil(Math.max(...ws)+2*pad);c.height=Math.ceil(px*lead*lines.length+2*pad);x.font=f;x.letterSpacing=(track*px)+'px';x.fillStyle=col;x.textBaseline='alphabetic';lines.forEach((l,i)=>x.fillText(l,align==='left'?pad:(c.width-ws[i])/2,pad+px*(.79+lead*i)));return {tex:picture(c),w:c.width/px,h:c.height/px}}
// ---------------------------------------------------------------- the worlds: wall in the light, wall in the corners, ink for the words
const WORLD={opal:['#352F66','#110F22','#FFFFFF'],violet:['#6A5BD6','#251F57','#FFFFFF'],bubblegum:['#FF93C8','#D8408F','#FFFFFF'],blueprint:['#3F78FF','#0E2A86','#FFFFFF'],matcha:['#C3DE92','#7FA848','#1B2610'],cola:['#D8344A','#5F0D1C','#FFFFFF'],reef:['#FFB09D','#DE5B47','#3A0E08'],phosphor:['#3ACB72','#0B4F27','#FFFFFF'],marigold:['#FFDC78','#EEA019','#33210A'],night:['#100E1D','#050409','#FFFFFF']};
const wc=k=>WORLD[k].slice(0,2).map(lin);
// ---------------------------------------------------------------- the set
const wall=S.wall();
const cards=S.cards(sim.n+48,tileStack(tileImgs));
const SHAPE=hornShape(3.7143,.48,32,.016);const horn=S.horn(SHAPE);horn.mesh.visible=false;
const HC=PAL['opal-dark'].horn.map(lin),HV=['#14B8A6','#3D7BFF','#FF4F8E','#FFB020'].map(lin);const GROUP=[[0,5],[5,19],[19,30],[30,32]];const gOf=i=>GROUP.findIndex(g=>i<g[1]);
const T1=VERT?words(['Your phone','is full.'],{px:300,lead:.94}):words(['Your phone is full.'],{px:300});const sFull=S.sign(T1.tex,T1.w,T1.h,{lit:1,order:6});{const s=VERT?1.13:1.9;sFull.scale.setScalar(s);sFull.position.set(0,VERT?1.35:.9,-.9)}
const T2=words(['Of what?'],{px:300});const sWhat=S.sign(T2.tex,T2.w,T2.h,{order:20});const WHAT=VERT?1.12:1.75;sWhat.position.set(0,VERT?.5:.25,3.2);
const hero=new Phone(S),left=new Phone(S),right=new Phone(S),phones=[hero,left,right];
const flick=[new Card(S),new Card(S),new Card(S)];const cable=new Cable(S);const logo=new Logo(S,hornShape);
const GX=-SW/2+.20,GY=SH/2-2.230;                                         // where the app draws its horn

// ---------------------------------------------------------------- the falling files
const rec=(i,t)=>{const f=cl((t-sim.t0)*sim.hz,0,sim.steps-1e-3),a=Math.floor(f),k=f-a,o=(a*sim.n+i)*7,p=o+sim.n*7;const d=simD;let s=d[o+3]*d[p+3]+d[o+4]*d[p+4]+d[o+5]*d[p+5]+d[o+6]*d[p+6]<0?-1:1;const r=[];for(let j=0;j<3;j++)r.push(mix(d[o+j],d[p+j],k));let q=[];for(let j=3;j<7;j++)q.push(mix(d[o+j],s*d[p+j],k));const l=Math.hypot(...q);return [r[0],r[1],r[2],q[0]/l,q[1]/l,q[2]/l,q[3]/l]};
const kindG={app:0,video:1,photo:2,other:3};
const goal=(()=>{const out=[];const load=new Array(32).fill(0);const per=Math.ceil(sim.n/32);const pick=g=>{let best=-1;for(let r=GROUP[g][0];r<GROUP[g][1];r++)if(best<0||load[r]<load[best])best=r;return best};
  const idx=sim.cards.map((c,i)=>i).sort((a,b)=>rec(a,CUT)[1]-rec(b,CUT)[1]);for(const i of idx){let g=kindG[tilesMeta[sim.cards[i].k].k];let r=pick(g);if(load[r]>=per){for(const h of[0,3,2,1]){const q=pick(h);if(load[q]<load[r])r=q}}load[r]++;out[i]=r}return out})();
export const ridgeAt=i=>{const g=gOf(i),[a,b]=GROUP[g];const s=[3.72,4.0,4.5,5.0][g],e=[4.0,4.5,5.0,5.125][g];return s+(e-s)*((i-a+1)/(b-a))};
const fx=(()=>{const R=rng(9);return Array.from({length:sim.n+48},()=>({l:R(),a:R()*6.283,s:(R()-.5)*2}))})();
const f0=Array.from({length:30},(_,i)=>(i+.5*rng(i+3)())/30);const photoTiles=tilesMeta.map((t,i)=>[t,i]).filter(([t])=>t.k==='photo').map(([,i])=>i);
// Nearest first: what is behind is then never painted, which halves the time a full frame takes.
const ORD=[],TMP={};function order(n){ORD.length=n;const p=cards.pos.array;for(let i=0;i<n;i++)ORD[i]=i;ORD.sort((a,b)=>p[b*4+2]-p[a*4+2]);for(const k of['pos','quat','half','fx','tint']){const a=cards[k].array,t=(TMP[k]||=new Float32Array(a.length));t.set(a.subarray(0,n*4));for(let i=0;i<n;i++){const o=ORD[i]*4,d=i*4;a[d]=t[o];a[d+1]=t[o+1];a[d+2]=t[o+2];a[d+3]=t[o+3]}}}

// ---------------------------------------------------------------- where the phone is
const TAU=Math.PI*2;
const HERO=VERT?[
  [5.12,P({y:-11,rx:-1.0,ry:.55,s:1.24})],[5.95,P({y:-1.30,rx:.02,ry:-.10,s:1.24}),out3],[6.95,P({y:-1.12,ry:.07,s:1.30}),line],
  [7.65,P({y:-1.36,ry:TAU-.20,s:.80})],[11.25,P({y:-1.44,ry:TAU+.20,s:.845}),line],
  [11.95,P({y:-.02,z:-.6,rx:-.80,ry:TAU-.10,rz:.02,s:.87})],[13.42,P({y:-.10,z:-.6,rx:-.74,ry:TAU+.06,rz:-.015,s:.87}),line],[14.16,P({y:-1.12,z:.2,rx:-.38,ry:TAU+.05,rz:-.01,s:.86})],
  [14.56,P({y:-1.36,ry:TAU,s:.80})],[17.3,P({y:-1.36,ry:TAU,s:.80})],[17.95,P({x:.92,y:-4.50,ry:TAU-.10,rz:.012,s:1.52})],[20.4,P({x:1.02,y:-4.52,ry:TAU+.02,rz:-.008,s:1.58}),line],
  [20.4999,P({x:1.02,y:-4.52,ry:TAU+.02,rz:-.008,s:1.58})],[20.5,P({y:-2.05,z:-1,rx:.10,ry:TAU-.62,rz:.07,s:.64})],[22.45,P({y:-1.85,z:-1,rx:.02,ry:TAU-.16,rz:.03,s:.64}),line],[22.66,P({x:.05,y:3.1,z:0,rx:.05,ry:TAU-.22,rz:-.02,s:.40}),smoother],[22.92,P({x:.05,y:-.10,z:0,rx:.06,ry:TAU-.26,rz:0,s:.15}),in2]
]:[
  [5.12,P({y:-13,rx:-1.0,ry:.55,s:1.72})],[5.95,P({y:-3.35,rx:.02,ry:-.08,s:1.72}),out3],[6.95,P({y:-3.05,ry:.05,s:1.80}),line],
  [7.65,P({x:3.7,y:0,ry:TAU-.34,s:.96})],[11.25,P({x:3.5,y:0,ry:TAU+.06,s:1.02}),line],
  [11.95,P({x:3.1,y:1.55,z:-.8,rx:-.82,ry:TAU-.16,rz:.05,s:1.06})],[13.42,P({x:3.1,y:1.38,z:-.8,rx:-.75,ry:TAU+.0,rz:.0,s:1.06}),line],[14.16,P({x:3.1,y:.1,z:.6,rx:-.40,ry:TAU-.02,rz:.0,s:1.10})],
  [14.56,P({x:3.1,y:0,ry:TAU,s:.96})],[17.3,P({x:3.1,y:0,ry:TAU,s:.96})],[17.9,P({x:3.7,y:-2.55,ry:TAU-.20,s:1.42})],[20.4,P({x:3.7,y:-2.40,ry:TAU-.08,s:1.46}),line],
  [20.4999,P({x:3.7,y:-2.40,ry:TAU-.08,s:1.46})],[20.5,P({x:4.6,y:-.2,z:-1,rx:.10,ry:TAU-.75,rz:.07,s:.80})],[22.45,P({x:4.6,y:0,z:-1,rx:.02,ry:TAU-.34,rz:.03,s:.80}),line],[22.68,P({x:.05,y:3.2,z:0,rx:.05,ry:TAU-.22,rz:-.02,s:.36}),smoother],[22.92,P({x:.05,y:-.2,z:0,rx:.06,ry:TAU-.26,rz:0,s:.13}),in2]
];
const SIDE=VERT?{x:3.35,y:-1.75,z:-2.6,ry:.42,s:.84}:{x:4.15,y:-.1,z:-2.9,ry:.40,s:.98,dx:3.1};
function heroPose(t){const p={...track(t,HERO)};
  if(t>SWIPE&&t<11.3){SWIPES.forEach((s,i)=>{const d=i===KEEP?1:-1;p.ry+=d*.15*pulse(t,s-.03,.13)*seg(t,s-.03,s+.02);p.x+=d*.10*pulse(t,s-.03,.12)*seg(t,s-.03,s+.02)});p.ry+=.05*Math.sin((t-7.6)*1.6)}
  if(t>DOCK){p.z-=.20*pulse(t,DOCK,.10)*Math.cos((t-DOCK)*26);p.rx+=.030*pulse(t,DOCK,.12)*Math.sin((t-DOCK)*30)}
  if(t>PLUG&&t<14.0){p.y+=.16*pulse(t,PLUG,.09);p.rx-=.05*pulse(t,PLUG,.10)}
  if(t>=YOURS-.02&&t<17.35)for(const b of PALT){p.s*=1+.035*pulse(t,b,.11);p.z+=.25*pulse(t,b,.12)}
  if(t>NOTE&&t<DARK)for(const b of TICKS)p.y-=.05*pulse(t,b,.07);
  return p}
// ---------------------------------------------------------------- where the horn is
const A=new V3(),B=new V3(),C=new V3(),X0=new V3(),X1=new V3(),X2=new V3(),qA=new Q(),qB=new Q(),mA=new M4(),mB=new M4(),sA=new V3(),sB=new V3();
function whirlPose(t,m){const roll=Math.sin((t-DROP)*1.1)*.35;const s=VERT?2.28:3.5,ang=VERT?1.02:.36;qA.setFromEuler(new E3(roll*.6,-.42+.1*(t-DROP),ang+.02*(t-DROP),'ZYX'));A.set(VERT?.15:.9,VERT?-.95:-.9,1.0);m.compose(A,qA,B.set(s,s,s));return m.multiply(mB.makeTranslation(-1.86,0,0))}
function hornPose(t,m){whirlPose(t,m);const k=smoother(seg(t,5.12,DOCK-.02));if(k<=0)return m;mA.copy(hero.g.matrixWorld).multiply(mB.makeTranslation(GX,GY,.262));if(k>=1)return m.copy(mA);
  m.decompose(A,qA,sA);const c0=new V3(1.86,0,0).applyMatrix4(m),c1=new V3(1.86,0,0).applyMatrix4(mA);mA.decompose(B,qB,sB);qA.slerp(qB,k);sA.lerp(sB,k);c0.lerp(c1,k);c0.z+=2.6*Math.sin(Math.PI*k);m.compose(new V3(),qA,sA);const o=new V3(1.86,0,0).applyMatrix4(m);m.setPosition(c0.sub(o));return m}

// ---------------------------------------------------------------- the swipe screen, put together from the real pictures the way the app does it
const swc=document.createElement('canvas');swc.width=1440;swc.height=3088;const sx=swc.getContext('2d');let swT=null;const CR={x:77,y:744,w:1287,h:1809,r:91};const cardPic=[],cardTex=[];
async function swipeKit(){if(cardPic.length)return;for(let i=0;i<8;i++){const b=await img(`${REEL}swipe-${i}.webp`);cardPic.push({full:b})}for(let i=0;i<8;i++){const c=document.createElement('canvas');c.width=CR.w;c.height=CR.h;const x=c.getContext('2d');x.beginPath();x.roundRect(0,0,CR.w,CR.h,CR.r);x.clip();x.drawImage(cardPic[i].full,-CR.x,-CR.y);const art=ARTOF[i];if(art){const a=await img(`out/big/${art}.jpg`);const h=2325-CR.y;const s=Math.max(CR.w/a.width,h/a.height);x.save();x.beginPath();x.rect(0,0,CR.w,h);x.clip();x.imageSmoothingQuality='high';x.drawImage(a,(CR.w-a.width*s)/2,(h-a.height*s)/2,a.width*s,a.height*s);x.restore();x.strokeStyle='#3B3A53';x.lineWidth=3.5;x.beginPath();x.roundRect(1.75,1.75,CR.w-3.5,CR.h-3.5,CR.r-1.75);x.stroke()}cardPic[i].card=c;
    const d=document.createElement('canvas');d.width=c.width;d.height=c.height;const y=d.getContext('2d');y.drawImage(c,0,0);const keep=i===KEEP;const w=keep?300:246;y.fillStyle=keep?'#4DC7BC':'#FB7475';y.beginPath();y.roundRect(keep?63:CR.w-63-w,63,w,150,56);y.fill();y.fillStyle=keep?'#0C2B28':'#3A0F12';y.font='700 74px Gab';y.textAlign='center';y.letterSpacing='-1.4px';y.fillText(keep?'Keep':'Bin',keep?63+w/2:CR.w-63-w/2,63+100);cardTex.push([picture(c),picture(d)])}
  swT=picture(swc)}
const ARTOF=['fireworks','fireworks2','concert','birthday','pocket','snow','fireworks3',null];
const LEAVE=.34;const goAt=(t,i)=>in2(seg(t,SWIPES[i]-.10,SWIPES[i]-.10+LEAVE));                 // how far card i has gone
function swipeScreen(t){let n=0;while(n<7&&goAt(t,n)>=1)n++;const go=n<7?goAt(t,n):0;const x=sx;x.setTransform(1,0,0,1,0,0);x.globalAlpha=1;const base=cardPic[Math.min(n+(go>.55?1:0),7)].full;x.drawImage(base,0,0);x.fillStyle='#18162C';x.fillRect(0,CR.y-6,1440,2590-CR.y+6);
  const cx=CR.x+CR.w/2,cy=CR.y+CR.h/2;for(let k=Math.min(n+2,7);k>n;k--){const d=(k-n)-go,s=1-.05*d;x.setTransform(s,0,0,s,cx*(1-s),cy*(1-s)+56*d);x.drawImage(cardPic[k].card,CR.x,CR.y)}
  x.setTransform(1,0,0,1,0,0);if(n>=7||go<=0)x.drawImage(cardPic[Math.min(n,7)].card,CR.x,CR.y);swT.needsUpdate=true;return n}

// ---------------------------------------------------------------- which pictures a moment needs
const typeN=t=>cl(Math.round(mix(0,film.typeMax,seg(t,TYPE0,TYPE1))),0,film.typeMax);
const pad=(n,k)=>String(n).padStart(k,'0');
function screens(t){                                                          // a, b: hero phone (m: how much of b); l, r: its neighbours
  const fade=(x,y,t0,t1)=>({a:x,b:y,m:smooth(seg(t,t0,t1))});
  if(t<DOCK-1e-6)return{a:'home-hollow'};if(t<7.3)return{a:'home-full'};if(t<11.55)return{a:'*swipe'};if(t<11.76)return fade('*swipe','drive-000',11.55,11.74);
  if(t<PLUG+.03)return{a:'drive-000'};if(t<12.55)return{a:'drive-'+pad(cl(Math.round((t-PLUG-.03)*75),0,54),3)};if(t<MOVED-1e-6)return{a:'move-'+pad(cl(Math.round(seg(t,12.62,MOVED-.06)*48),0,48),3)};
  const o='opal-dark',m='marigold-light';if(t<YOURS-1e-6)return{a:'moved',l:'files-'+o,r:'photos-'+o,lb:'files-'+o,rb:'photos-'+o};
  if(t<17.4){const i=cl(Math.floor((t-YOURS)/.5+1e-6),0,PALS.length-1);const f=i?PALS[i-1]:o,g=PALS[i];return{a:i?'styled-'+f:'moved',b:'styled-'+g,l:'files-'+f,lb:'files-'+g,r:'photos-'+f,rb:'photos-'+g,wave:1}}
  if(t<17.74)return{...fade('styled-'+m,'type-000',17.54,17.72),l:'files-'+m,lb:'files-'+m,r:'photos-'+m,rb:'photos-'+m};
  if(t<DARK-1e-6){let n='type-'+pad(typeN(t),3);TICKS.forEach((k,i)=>{if(t>=k+.02)n='ticked-'+(i+1)});return{a:n}}
  return{a:'home-opal-dark'}}
export async function prep(t){if(t<4.9)return;const s=screens(t);if(t>7&&t<11.8){await swipeKit();swipeScreen(t)}for(const k of['a','b','l','lb','r','rb'])if(s[k]&&s[k][0]!=='*')await need(s[k])}
const pick=n=>n==='*swipe'?swT:tex(n);

// ---------------------------------------------------------------- how each moment is photographed
export const shotAt=t=>{const z=new V3();if(t<CUT)return{n:20,shutter:.42,aperture:.10,focus:22,target:z};if(t<DROP)return{n:8,shutter:0,aperture:.16,focus:18.6};if(t<5.1)return{n:18,shutter:.5,aperture:.05,focus:20.6};
  const span=VERT?7.6:12;const near=(b,a=.12,d=.42)=>t>b-a&&t<b+d;
  if(t<DOCK+.1)return{n:14,shutter:.5,aperture:.03,focus:21,span};if(t<7.02)return{n:8,shutter:.4,aperture:.03,focus:21,span};if(t<7.7)return{n:16,shutter:.5,span,focus:21};
  if(t<11.3)return{n:SWIPES.some(s=>near(s))?14:8,shutter:.5,aperture:.05,focus:21.4,span};if(t<YOURS+.1)return{n:t>12.5&&t<13.6?14:9,shutter:.5,aperture:.10,focus:20.6,span};if(t<17.35)return{n:PALT.some(b=>near(b,.02,.2))?9:7,shutter:.4,aperture:.09,focus:21.4,span};
  if(t<17.95)return{n:12,shutter:.5,aperture:.05,focus:21,span};if(t<DARK)return{n:7,shutter:.3,aperture:.04,focus:20.8,span};if(t<22.45)return{n:9,shutter:.3,aperture:.12,focus:21.6,span};return{n:t<23.0?16:t<23.7?12:9,shutter:.45,aperture:.05,focus:20.6,span}};
const D=10/(2*Math.tan(13*Math.PI/180));
const ease3=(t,a,b)=>smooth(seg(t,a,b));
/** The colour of the room at t: [now, coming, radius of the wave in pixels, centre]. */
function room(t){const far=Math.hypot(PW,PH)*.62;const w=(a,b,t0,d,c)=>({a,b,r:t<t0?-10:far*1.12*out3(seg(t,t0,t0+d)),c});
  if(t<YOURS)return w('violet','violet',99,1);if(t<17.4){const i=cl(Math.floor((t-YOURS)/.5+1e-6),0,5);const n=k=>PALS[k].split('-')[0];return w(i?n(i-1):'violet',n(i),PALT[i],.42,i===0?'button':'phone')}if(t<DARK)return w('marigold','marigold',99,1);if(t<FINAL)return w('night','night',99,1);return w('night','violet',FINAL,.55,'logo')}
export const waveNow=t=>room(t);
const proj=v=>{const c=S.cam;c.updateMatrixWorld();v.project(c);return[(v.x*.5+.5)*PW,(v.y*.5+.5)*PH]};
export function set(t){const tf=S.frameT??t;t=snap(t,tf);const G=S.G,c=S.cam;
  // while the phone spins its flat sides mirror one studio light after the other: silver then, not green and brown
  G.envS.value=smooth(seg(t,6.98,7.08))*(1-smooth(seg(t,7.48,7.58)));
  c.fov=26;c.up.set(0,1,0);S.vig=.32;S.exposure=1;S.bloom=.10;
  let camX=0,camY=0,push=1,lookY=0;
  if(t<DROP)push=mix(1.03,.975,smooth(seg(t,0,DROP)));else if(t<DOCK)push=mix(.975,1.0,smoother(seg(t,DROP,4.9)));
  const shake=.05*pulse(t,DROP,.09)*Math.sin(t*90)+.02*pulse(t,DOCK,.06)*Math.sin(t*110)+.02*pulse(t,PLUG,.05)*Math.sin(t*100)+.03*pulse(t,FINAL,.08)*Math.sin(t*90);
  if(t>SWIPE&&t<DRIVE){camX=.35*Math.sin((t-SWIPE)*.7);}if(t>=YOURS&&t<NOTE){camX=mix(-.5,.5,(t-YOURS)/3)}if(t>=FINAL-.8)push=mix(1.02,.965,smooth(seg(t,FINAL-.8,END)));
  c.position.set(camX+shake,camY,D*push);c.lookAt(camX*.35,lookY,0);
  // the phones
  const showing=t>5.12&&t<22.93;for(const p of phones)p.g.visible=false;if(showing)hero.pose(heroPose(t));
  const sideK=t>14.2&&t<17.9?out3(seg(t,14.24,14.9))*(1-in3(seg(t,17.28,17.72))):0;if(sideK>0){const h=heroPose(t),o=(1-sideK)*(VERT?5:9);const sway=.05*Math.sin((t-14)*1.7);
    left.pose(P({x:(VERT?0:SIDE.dx)-SIDE.x-o,y:SIDE.y,z:SIDE.z,ry:SIDE.ry+sway,rz:.05,s:SIDE.s*(h.s/HERO.find(k=>k[0]===17.3)[1].s)}));right.pose(P({x:(VERT?0:SIDE.dx)+SIDE.x+o,y:SIDE.y+.25,z:SIDE.z,ry:-SIDE.ry+sway,rz:-.05,s:SIDE.s*(h.s/HERO.find(k=>k[0]===17.3)[1].s)}))}
  // the room
  const R=room(S.frameT??t);let wa=wc(R.a),wb=wc(R.b);const wu=wall.userData.U;if(t<6){const k=smoother(seg(t,DROP,5.6)),o=wc('opal');wa=wb=wa.map((c,i)=>c.map((v,j)=>mix(o[i][j],v,k)))}wu.a0.value.set(...wa[0]);wu.a1.value.set(...wa[1]);wu.b0.value.set(...wb[0]);wu.b1.value.set(...wb[1]);
  let on=1;if(t>=CUT&&t<DROP)on=.035;if(t>=DROP&&t<6)on=1+.9*pulse(t,DROP,.12);if(t>=DARK&&t<FINAL)on=.10;if(t>=FINAL)on=1+.35*pulse(t,FINAL,.12);
  let wx=VERT?0:0,wy=1.5;if(t>5.3){const hp=hero.g.position;wx=VERT?0:hp.x*.6;wy=VERT?.6:.4}if(t>=22.5)wx=0;
  wu.pool.value.set(wx,wy,VERT?6:9,1);wu.dark.value=t>=DARK&&t<FINAL?Math.max(on,.62):on;const wk=smoother(seg(t,DROP,4.6));wall.position.z=mix(-.96,-6.2,wk);wu.soft.value.set(mix(3,34,wk),mix(.006,.045,wk));
  G.keyI.value=1.42*on;G.ambI.value=.56*on;G.envI.value=t>=DARK&&t<FINAL?.55:on;const ab=lin(WORLD[R.b][0]);G.ambC.value.set(.75,.78,1).lerp(new V3(...ab).multiplyScalar(1.1),t>YOURS&&t<DARK?.35:0);
  // the middle of the wave stays put while the shutter is open
  let cx=PW/2,cy=PH/2;if(S.waveAt&&S.waveAt[0]===S.frameT&&S.waveAt[1]===R.c)[,,cx,cy]=S.waveAt;else{if(R.c==='button'){[cx,cy]=proj(hero.at(...px(1112,247),.25))}else if(R.c==='phone'){[cx,cy]=proj(hero.at(0,.3,.25))}else if(R.c==='logo'){[cx,cy]=proj(new V3(0,VERT?1.3:1.2,0))}S.waveAt=[S.frameT,R.c,cx,cy]}
  G.wave.value.set(cx,cy,R.r,1.2);S.waveNow=[cx,cy,R.r];
  sFull.visible=t<DROP;sWhat.visible=t>=CUT&&t<DROP;sFull.userData.U.k.value=.97*on;if(sWhat.visible)sWhat.scale.setScalar(WHAT*(1+.035*smooth(seg(t,CUT,DROP))));
  // the files
  let n=0;const put=(p,s,qx,qy,qz,qw,card,f0,f1,f2,tint)=>{cards.pos.setXYZW(n,p.x,p.y,p.z,s);cards.quat.setXYZW(n,qx,qy,qz,qw);cards.half.setXYZW(n,card.hx,card.hy,card.hz,card.k);cards.fx.setXYZW(n,f0,f1,f2,0);cards.tint.setXYZW(n,tint[0],tint[1],tint[2],0);n++};
  if(t>=DROP&&t<DOCK+.4)hornPose(t,horn.M);
  if(S.poster)for(let i=0;i<sim.n;i++){const cd=sim.cards[i],g=(r,z=0)=>{A.set(r[0],r[1],r[2]+z);put(A,1,r[3],r[4],r[5],r[6],cd,0,0,1,[1,1,1])};const low=rec(i,3.15),top=low[1]+Math.hypot(cd.hx,cd.hy)*.92;if(low[1]<11&&top<(VERT?.10:-.55))g(low);const hi=rec(i,VERT?1.40:1.17);if(hi[1]<5.8&&hi[1]>(VERT?3.75:3.35))g(hi)}
  else if(t<5.2)for(let i=0;i<sim.n;i++){const cd=sim.cards[i];const r=rec(i,Math.min(t,CUT));if(r[1]>12)continue;A.set(r[0],r[1],r[2]);
    if(t<DROP){put(A,1,r[3],r[4],r[5],r[6],cd,0,0,1,[1,1,1]);continue}
    const g=goal[i],te=ridgeAt(g),f=fx[i];if(t>=te)continue;const sh=SHAPE[g],col=HV[gOf(g)];
    // Everything leaps off the pile into a whirl round the horn, and each file is pulled in when its turn comes.
    const k=smoother(seg(t,DROP+f.l*.07,DROP+.42+f.l*.1)),pull=seg(t,te-.26,te),pin=in3(pull)*.6+in2(pull)*.4;
    B.set((sh.l+sh.r)/2,0,0).applyMatrix4(horn.M);X0.setFromMatrixColumn(horn.M,0).normalize();X1.set(0,0,1).addScaledVector(X0,-X0.z).normalize();X2.crossVectors(X0,X1);
    const om=f.a+(t-DROP)*(5.2-1.4*f.l),Rr=(VERT?mix(1.25,2.35,f.l):mix(1.7,3.9,f.l))*(1-pin),ax=(f.s*(VERT?.9:1.8))*(1-pin);const p=B.clone().addScaledVector(X0,ax).addScaledVector(X1,Math.cos(om)*Rr).addScaledVector(X2,Math.sin(om)*Rr);
    A.z+=2.2*Math.sin(Math.PI*k);A.lerp(p,k);
    qA.set(r[3],r[4],r[5],r[6]);qB.setFromEuler(new E3(.35*Math.sin(om+f.a),.75*Math.sin(om),f.s*.5+.35*Math.sin(om*.7)));qA.slerp(qB,k);
    const s=mix(1,VERT?.42:.40,k)*mix(1,.22,smooth(pull)),m=smooth(seg(pull,.15,.95));put(A,s,qA.x,qA.y,qA.z,qA.w,cd,m,.9*m*m,1,col)}
  // photos leaving for the drive
  const drive=t>DRIVE-.1&&t<14.3;cable.vis(drive);if(drive){const inn=smoother(seg(t,11.55,PLUG)),bump=in3(seg(t,11.72,PLUG)),outk=in3(seg(t,13.58,14.1));
    const bx=VERT?P({x:.80,y:-3.86,z:1.5,rx:-.72,ry:.10,rz:.14,s:.90}):P({x:-2.2,y:-3.2,z:1.4,rx:-.70,ry:.16,rz:.10,s:1.2});const g=cable.box;g.position.set(bx.x+(1-inn)*2.5,bx.y-(1-inn)*4-outk*6+.05*Math.sin(t*2.1),bx.z);g.rotation.set(bx.rx,bx.ry+.05*Math.sin(t*1.3),bx.rz);g.scale.setScalar(bx.s);
    let shock=0;for(let i=0;i<30;i++)shock+=pulse(t,13.0+f0[i]*.44,.04)*.016;g.position.y-=shock;
    hero.at(0,-SH/2-.095-mix(2.6,0,bump)*(1-0)-outk*5,0,A);cable.plug.position.copy(A);cable.plug.quaternion.copy(hero.g.quaternion);cable.plug.scale.setScalar(hero.g.scale.x*1.12);cable.lay();
    const pu=cable.cord.userData.U.pulse.value;if(t<12.55)pu.set(1-(t-PLUG)*3.2,.05,t>PLUG?1.6:0,0);else pu.set((t-12.55)*.75,.05,t<13.52?.9:0,1);cable.led.userData.U.emit.value=t>PLUG?1.2+Math.sin(t*50)*.8*(t>12.7&&t<13.5?1:0):.05;
    if(t>12.5&&t<13.6)for(let i=0;i<30;i++){const a=12.50+f0[i]*.40,u=seg(t,a,a+.50+.14*fx[i+7].l);if(u<=0||u>=1)continue;const f=fx[i+7],k=photoTiles[(i*5)%photoTiles.length],T=tilesMeta[k],asp=T.w/T.h,hy=Math.sqrt(1/asp)*.62,hx=hy*asp;const e=u*u*(1.6-.6*u);hero.at(mix(-1.2,1.5,f.l),GY-(f.s*.7)-.6,.3,A);B.set(0,.1,.35).applyMatrix4(g.matrixWorld);C.copy(A).lerp(B,.42);C.z+=3.2+f.l*2.6;C.x+=(VERT?1.5:2.2)+f.s*1.7;C.y+=1.5+f.l*.8;const p=A.clone().multiplyScalar((1-e)*(1-e)).addScaledVector(C,2*e*(1-e)).addScaledVector(B,e*e);
      qB.setFromEuler(new E3(-.4+f.s*1.6*u,f.s*2.2*u,f.s*2.6*u));const s=Math.min(1,u*7)*mix(1,.30,smooth(seg(e,.6,1)));put(p,s*(VERT?.85:1),qB.x,qB.y,qB.z,qB.w,{hx,hy,hz:.045,k},0,.12,1,[1,1,1])}}
  order(n);cards.count=n;cards.touch();cards.mesh.visible=n>0;
  // the horn
  horn.mesh.visible=t>=DROP&&t<DOCK+.16;if(horn.mesh.visible){const flat=smooth(seg(t,DOCK-.03,DOCK+.10)),cm=smooth(seg(t,5.5,DOCK));for(let i=0;i<32;i++){const te=ridgeAt(i),a=t-te;const s=a<0?0:spring(a,3.4,.36);const g=gOf(i),h=HV[g],w=HC[g];const wv=t>5.1&&t<DOCK?.55*Math.exp(-Math.pow((i/32-seg(t,5.15,5.6)*1.3+.1)/.09,2)):0;horn.P.setXYZW(i,0,0,0,Math.max(s,1e-4));horn.C.setXYZW(i,mix(h[0],w[0],cm),mix(h[1],w[1],cm),mix(h[2],w[2],cm),1.5*pulse(t,te,.13)+wv+1.1*pulse(t,DOCK,.10)*(1-flat*.6));horn.S.setXYZW(i,mix(1,.05,flat),1,flat,0)}horn.touch()}
  // what the phones show
  if(showing){const s=screens(tf),u=hero.u;hero.show(pick(s.a),s.b?pick(s.b):null,s.m||0,s.wave||0);if(sideK>0){left.show(tex(s.l),tex(s.lb),0,s.wave||0);right.show(tex(s.r),tex(s.rb),0,s.wave||0)}
    u.sweep.value.set(mix(7,-7,seg(t,DOCK,DOCK+.55)),.75,t>DOCK&&t<DOCK+.6?.22:0,0);if(t>=MOVED&&t<MOVED+.5)u.sweep.value.set(mix(6,-6,seg(t,MOVED,MOVED+.45)),.7,.25,0);u.flash.value.set(0,-SH/2,(t-PLUG)*16,t>PLUG&&t<PLUG+.6?.17*(1-seg(t,PLUG,PLUG+.6)):0);u.shade.value=t<DARK?.3:0;u.lum.value=t>22.3?1-seg(t,22.4,22.5):1}
  // cards on their way out
  for(const f of flick)f.m.visible=false;if(t>7.3&&t<11.9&&cardTex.length)SWIPES.forEach((b,i)=>{const t0=b-.10,u=(t-t0)/.62;if(u<=0||u>=1)return;const m=flick[i%3].m,keep=i===KEEP,d=keep?1:-1;m.visible=true;const e=in2(seg(u,0,.55))*.62+seg(u,.2,1)*.55*seg(u,.2,1);hero.at(0,-.2986,.27,A);X0.setFromMatrixColumn(hero.g.matrixWorld,0).normalize();const reach=VERT?8.4:(keep?9.5:13.5);const s=hero.g.scale.x;
    m.position.copy(A).addScaledVector(X0,d*reach*e);m.position.y+=.55*Math.sin(Math.PI*Math.min(1,e*1.1))-1.2*e*e;m.position.z+=3.1*smooth(seg(u,.02,.8));qA.copy(hero.g.quaternion);qB.setFromEuler(new E3(.12*e,d*1.05*smooth(e),-d*.42*e));m.quaternion.copy(qA).multiply(qB);m.scale.setScalar(s);const U=m.userData.U;U.map.value=cardTex[i][u>.10?1:0];U.emit.value=mix(.55,.18,smooth(u));m.updateMatrixWorld(true)});
  // the icon
  const lg=t>22.4;logo.g.visible=lg;logo.horn.mesh.visible=lg;if(lg){const k=back(seg(t,22.55,23.0)),y=mix(-9,0,back(seg(t,22.46,22.86)))-.22*pulse(t,22.90,.07)*seg(t,22.88,22.92);const sway=.10*Math.sin((t-22.5)*1.1)-.08;logo.g.position.set(0,(VERT?1.50:1.30)+y,0);logo.g.rotation.set(.06,-.30+sway+.10*pulse(t,FINAL,.2),0);logo.g.scale.setScalar(VERT?.92:.80);logo.g.updateMatrixWorld(true);logo.pose(logo.g.matrixWorld,i=>{const a=t-(22.93+i*.078);return a<0?0:spring(a,3.2,.38)},i=>1.6*pulse(t,22.93+i*.078,.14)+.7*pulse(t,FINAL,.16))}
}

// ---------------------------------------------------------------- words on the glass: drawn last, always sharp
const out=document.createElement('canvas');out.width=PW;out.height=PH;const o2=out.getContext('2d');document.body.appendChild(out);
const L=VERT?{x:92,y:372,big:122,lead:1.0,w:900}:{x:128,y:468,big:138,lead:1.0,w:900};
function say(x,t,lines,t0,t1,{size=L.big,y=L.y,left=L.x,col='#fff',align=VERT?'center':'left',step=.07,font='800',lead=L.lead,alpha=1,fam='Gab',per='word',glow=0}={}){if(t<t0||t>t1+.16)return;x.font=`${font} ${size}px ${fam}`;x.letterSpacing=(-.02*size)+'px';x.textBaseline='alphabetic';let i=0;const go=seg(t,t1,t1+.14);lines.forEach((ln,r)=>{const w=x.measureText(ln).width;let cx=align==='center'?(W-w)/2:left;const parts=per==='word'?ln.split(/(?<= )/):[ln];for(const p of parts){const a=t-t0-i*step;i++;if(a>=0){const k=out5(cl(a/.34)),al=cl(a/.09)*(1-go);x.save();x.globalAlpha=al*alpha;x.fillStyle=col;if(glow){x.shadowColor='rgba(20,16,52,.85)';x.shadowBlur=size*.30*K}x.translate(cx,y+r*size*lead+(1-k)*size*.42-go*size*.16);x.fillText(p,0,0);x.restore()}cx+=x.measureText(p).width}})}
// the phone comes up and shoves the three answers out of the picture; they blur with it
const ANS=VERT?{sz:112,y:372}:{sz:120,y:250};let shove=[0,0];
function push(t){set(t);const top=Math.min(...[100,900].map(x=>H-proj(hero.at(...px(x,0),.12))[1]/K));const g=top-58-(ANS.y+2*ANS.sz*1.04),r=24;return -r*Math.log1p(Math.exp(-g/r))}
const pads=[0,1].map(()=>{const c=document.createElement('canvas');c.width=PW;c.height=PH;return c.getContext('2d')});
function smear(x,n,draw){const[a,b]=pads;for(const c of pads){c.setTransform(1,0,0,1,0,0);c.globalAlpha=1;c.globalCompositeOperation='source-over';c.clearRect(0,0,PW,PH)}b.globalCompositeOperation='lighter';b.globalAlpha=1/n;for(let k=0;k<n;k++){a.setTransform(1,0,0,1,0,0);a.clearRect(0,0,PW,PH);a.setTransform(K,0,0,K,0,0);draw(a,k);b.drawImage(a.canvas,0,0)}x.save();x.setTransform(1,0,0,1,0,0);x.drawImage(b.canvas,0,0);x.restore()}
function glass(x,t,ink){
  // the answer
  const ans=[['Apps','37 GB',4.0,'#4DC7BC'],['Videos','97 GB',4.5,'#95C0FF'],['Photos','78 GB',5.0,'#FA9EBD']];const three=(c,dy)=>ans.forEach(([a,b,t0,col],i)=>say(c,t,[a+' '+b],t0,5.66,{size:ANS.sz,glow:1,y:ANS.y+i*ANS.sz*1.04+dy,left:VERT?84:120,align:'left',col,step:.05}));
  if(t>=4&&t<5.9){const[p,q]=shove,n=Math.min(12,Math.ceil(Math.abs(q-p)/3));if(n<2)three(x,(p+q)/2);else smear(x,n,(c,k)=>three(c,mix(p,q,(k+.5)/n)))}
  say(x,t,VERT?['Swipe it clean.']:['Swipe','it clean.'],SWIPE+.04,11.28,{col:ink});
  let n=0;SWIPES.forEach((s,i)=>{if(t>=s+.04)n=i+1});if(n>0&&t<11.42){const pop=pulse(t,SWIPES[n-1]+.04,.07);const s=VERT?66:74;x.save();const y=VERT?L.y+98:L.y+L.big*1.0+104;const cx=VERT?W/2:L.x;x.translate(cx,y);x.scale(1+.10*pop*(n-1===KEEP?0:1),1+.10*pop*(n-1===KEEP?0:1));x.translate(-cx,-y);say(x,t,[BIN[n]+' GB for the bin'],SWIPES[0]+.04,11.28,{size:s,y,font:'700',col:n-1===KEEP&&t<9.98?'#7FE0D2':'#FFB3B4',per:'line'});x.restore()}
  say(x,t,VERT?['Plug in a drive.']:['Plug in','a drive.'],DRIVE+.04,PLUG+.42,{col:ink});say(x,t,['There it is.'],PLUG+.54,13.34,{col:ink});say(x,t,['And breathe.'],MOVED+.02,14.30,{col:ink,step:.10});
  say(x,t,VERT?['Make it yours.']:['Make it','yours.'],YOURS+.02,17.3,{col:ink});
  say(x,t,VERT?['It takes notes, too.']:['It takes','notes, too.'],NOTE+.06,DARK-.16,{col:ink,size:VERT?108:L.big});
  const e=VERT?{y:520,size:138}:{y:430,size:150};say(x,t,['No ads.','No account.'],DARK,21.44,{...e,per:'line',step:.5,lead:1.04});say(x,t,VERT?['It can’t even','go online.']:['It can’t even','go online.'],21.5,22.52,{...e,step:.05,lead:1.04});
  const f=VERT?{y:1372,size:216}:{y:868,size:190};say(x,t,['Unicorn'],FINAL,99,{...f,align:'center',per:'line'});say(x,t,['Files and notes for Android'],FINAL+.34,99,{size:VERT?62:58,y:f.y+(VERT?112:98),font:'600',fam:'Atk',align:'center',col:'#CFCBE8',step:.05});
}
function overlay(t){o2.setTransform(1,0,0,1,0,0);o2.globalAlpha=1;o2.drawImage(S.r.domElement,0,0);o2.setTransform(K,0,0,K,0,0);const R=room(t),ia=WORLD[R.a][2],ib=WORLD[R.b][2];const[cx,cy,r]=(S.waveNow||[0,0,-10]).map(v=>v/K);if(ia===ib||r<=0)glass(o2,t,ia);else{const yy=H-cy;o2.save();o2.beginPath();o2.rect(0,0,W,H);o2.arc(cx,yy,r,0,TAU,true);o2.clip('evenodd');glass(o2,t,ia);o2.restore();o2.save();o2.beginPath();o2.arc(cx,yy,r,0,TAU);o2.clip();glass(o2,t,ib);o2.restore()}}

export const frame=(f,o={})=>{const t=f/FPS;S.frameT=t;const shot={...shotAt(t),...o};S.expose(set,t,shot);if(t>5.1&&t<5.9){const d=(shot.shutter??.5)/FPS/2;shove=[push(t-d),push(t+d)]}else shove=[0,0];set(t);overlay(t)};
/** The picture people see before they press play: the first line, whole, and the pile already half way up. */
const poster=()=>{S.poster=true;S.frameT=1;S.expose(set,1,{n:28,shutter:0,aperture:.06,focus:21,target:new V3(0,0,0)});overlay(1);S.poster=false};
const film=window.film={poster,W,H,FPS,END,frame,prep,beats,ridges:SHAPE.map((_,i)=>ridgeAt(i)),typeMax:64,at:(t,o)=>frame(t*FPS,o),jpg:(quality=.95)=>out.toDataURL('image/jpeg',quality).split(',')[1],time:(t,o)=>{const a=performance.now();frame(t*FPS,o);return performance.now()-a}};window.ready=1;
