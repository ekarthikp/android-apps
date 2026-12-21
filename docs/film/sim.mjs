// Files falling into the frame. Usage: node sim.mjs v|h
import RAPIER from '@dimforge/rapier3d-compat'; import fs from 'fs'; import { execSync } from 'child_process';
await RAPIER.init();
const fmt=process.argv[2]||'v'; const tiles=JSON.parse(fs.readFileSync('out/tiles/tiles.json'));
let a=fmt==='v'?77:91; const rnd=()=>{a|=0;a=a+0x6D2B79F5|0;let t=Math.imul(a^a>>>15,1|a);t=t+Math.imul(t^t>>>7,61|t)^t;return((t^t>>>14)>>>0)/4294967296};
const HX=fmt==='v'?2.95:9.2, FLOOR=-5.35, HZ=.92, G=48, Y0=7.4, V0=-13, HZT=120;
const w=new RAPIER.World({x:0,y:-G,z:0}); w.timestep=1/HZT; w.integrationParameters.numSolverIterations=8;
const fix=(x,y,z,hx,hy,hz)=>w.createCollider(RAPIER.ColliderDesc.cuboid(hx,hy,hz).setTranslation(x,y,z).setFriction(.35).setRestitution(.12));
fix(0,FLOOR-1,0,30,1,10); fix(-HX-1,10,0,1,30,10); fix(HX+1,10,0,1,30,10); const back=fix(0,10,-HZ-1,30,30,1), front=fix(0,10,HZ+1,30,30,1); back.setFriction(.05); front.setFriction(.05);
const fall=(Math.sqrt(V0*V0+2*G*(Y0-FLOOR-1))+V0)/G;           // time from the top edge to the floor
// Landings on the beat first, then faster and faster.
let land=[.02,.5,.75,1.0,1.125,1.25,1.375,1.5]; const many=fmt==='v'?116:360;
if(fmt==='h'){land=[.02,.25,.5,.5,.75,.75,1.0,1.0,1.0,1.125,1.125,1.25,1.25,1.3125,1.375,1.4375,1.5,1.5]}
const spawn=land.map(t=>t-fall); const s0=fmt==='v'?1.0:.98, s1=2.34; for(let i=0;i<many;i++){const u=(i+.5)/many; spawn.push(s0+(s1-s0)*Math.pow(u,.8)-.0)}
const cards=[]; const order=tiles.map((_,i)=>i); let lastX=0;
spawn.forEach((t,i)=>{const k=i<tiles.length?i:Math.floor(rnd()*tiles.length); const T=tiles[k]; const asp=T.w/T.h; const area=3.5*(.82+rnd()*.42)*(T.w/T.h<.62||T.w/T.h>2?.72:1); const hy=Math.sqrt(area/asp)/2,hx=hy*asp; const r=Math.hypot(hx,hy); let x; const lim=HX-Math.min(hx,r*.8); for(let q=0;q<9;q++){x=(rnd()*2-1)*lim; if(Math.abs(x-lastX)>HX*.42)break} lastX=x; cards.push({k,t,hx,hy,hz:.052,x,z:(rnd()*2-1)*(HZ-.25),rz:(rnd()-.5)*(i<9?.7:1.5),rx:(rnd()-.5)*.35,ry:(rnd()-.5)*.35,vx:(rnd()-.5)*2.4,wz:(rnd()-.5)*5})});
const T0=-.6,T1=3.2,steps=Math.round((T1-T0)*HZT); const n=cards.length; const out=new Float32Array((steps+1)*n*7); const hits=[]; const prev=new Array(n).fill(null); const vol=new Array(n).fill(0);
const ev=new RAPIER.EventQueue(true);
for(let s=0;s<=steps;s++){const t=T0+s/HZT;
 cards.forEach((c,i)=>{ if(!c.b&&t>=c.t){const e=Math.hypot(1,1); const cy=Math.cos(c.rz/2),sy=Math.sin(c.rz/2),cx=Math.cos(c.rx/2),sx=Math.sin(c.rx/2),cz=Math.cos(c.ry/2),sz=Math.sin(c.ry/2);
   const q={x:sx*cz*cy-cx*sz*sy,y:cx*sz*cy+sx*cz*sy,z:cx*cz*sy-sx*sz*cy,w:cx*cz*cy+sx*sz*sy};
   const bd=RAPIER.RigidBodyDesc.dynamic().setTranslation(c.x,Y0+(i%3)*.35,c.z).setRotation(q).setLinvel(c.vx,V0,0).setAngvel({x:(rnd()-.5)*1.4,y:(rnd()-.5)*1.4,z:c.wz}).setCcdEnabled(true).setAngularDamping(.5); c.b=w.createRigidBody(bd);
   w.createCollider(RAPIER.ColliderDesc.roundCuboid(c.hx-.02,c.hy-.02,c.hz-.02,.02).setFriction(.42).setRestitution(.1).setDensity(1),c.b)}});
 cards.forEach((c,i)=>{const o=(s*n+i)*7; if(c.b){const p=c.b.translation(),q=c.b.rotation(),v=c.b.linvel(); out.set([p.x,p.y,p.z,q.x,q.y,q.z,q.w],o); if(prev[i]){const d=Math.hypot(v.x-prev[i].x,v.y-prev[i].y+G/HZT,v.z-prev[i].z); if(d>3.2&&t-vol[i]>.12){hits.push([+t.toFixed(4),+d.toFixed(2),+p.x.toFixed(2),i]); vol[i]=t}} prev[i]={...v}} else out.set([c.x,Y0+30,c.z,0,0,0,1],o)});
 w.step(ev)}
fs.mkdirSync('out/sim',{recursive:true}); fs.writeFileSync(`out/sim/${fmt}.bin`,Buffer.from(out.buffer)); fs.writeFileSync(`out/sim/${fmt}.json`,JSON.stringify({n,steps,hz:HZT,t0:T0,HX,cards:cards.map(c=>({k:c.k,hx:c.hx,hy:c.hy,hz:c.hz})),hits}));
// how high is the pile, and what of the frame is still open
const hgt=(t)=>{const s=Math.round((t-T0)*HZT);let cov=0,tot=0;for(let gx=-2.7;gx<=2.71;gx+=.2)for(let gy=-4.9;gy<=4.91;gy+=.2){tot++;for(let i=0;i<n;i++){const o=(s*n+i)*7;const dx=gx-out[o],dy=gy-out[o+1];const z=2*(out[o+6]*out[o+5]+out[o+3]*out[o+4]),wq=1-2*(out[o+4]**2+out[o+5]**2);const l=Math.hypot(z,wq)||1,cs=wq/l,sn=z/l;const lx=dx*cs+dy*sn,ly=-dx*sn+dy*cs;if(Math.abs(lx)<cards[i].hx&&Math.abs(ly)<cards[i].hy){cov++;break}}}return (cov/tot).toFixed(3)};
console.log(fmt,'cards',n,'fall',fall.toFixed(3),'hits',hits.length,'cover',[.5,1,1.25,1.5,1.75,2,2.25,2.5,2.75].map(t=>t+':'+hgt(t)).join(' '));
