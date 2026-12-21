// The phone and everything that happens to it after the horn has landed.
import {THREE,lin} from './engine.js';
const V3=THREE.Vector3,Q=THREE.Quaternion,M4=THREE.Matrix4,E3=THREE.Euler;
export const SW=4.1143,SH=8.8229,DP=.01;                                   // the screen in units of 100 dp
export const px=(x,y)=>[x/350-SW/2,SH/2-y/350];                            // a pixel of a 1440 x 3088 picture, as a place on the phone
export class Phone{
  constructor(S){this.S=S;const g=this.g=new THREE.Group();S.scene.add(g);const put=(m,x=0,y=0,z=0)=>{g.add(m);m.position.set(x,y,z);return m};
    this.body=put(S.slab({half:[SW/2+.095,SH/2+.095,.235],r:.47,e:.13,col:lin('#A9A4C6'),metal:1,rough:.27,nc:14,ne:6}));
    this.glass=put(S.slab({half:[SW/2+.05,SH/2+.05,.246],r:.425,e:.045,col:[.003,.003,.005],rough:.05,nc:14,ne:4,cast:false}));
    this.scr=put(S.screen(SW,SH,.37),0,0,.2475);this.u=this.scr.userData.U;
    const side=x=>put(S.slab({half:[.03,x,.065],r:.028,e:.02,col:lin('#A9A4C6'),metal:1,rough:.28,nc:4,ne:3,cast:false}));
    side(.72).position.set(SW/2+.11,1.95,0);side(.40).position.set(SW/2+.11,.55,0);
    for(const[i,y]of[[0,3.55],[1,2.5],[2,1.45]]){const r=put(S.slab({half:[.4,.4,.05],r:.4,e:.03,col:lin('#C9C5DE'),metal:1,rough:.2,nc:12,ne:3,cast:false}),1.35,y,-.26);const l=put(S.slab({half:[.31,.31,.05],r:.31,e:.04,col:[.004,.004,.01],rough:.04,nc:12,ne:3,cast:false}),1.35,y,-.285)}
    for(const m of g.children)m.renderOrder=-1;this.scr.renderOrder=-3;this.glass.renderOrder=-2;const p=put(S.slab({half:[.19,.03,.07],r:.028,e:.01,col:[.004,.004,.006],rough:.3,nc:4,ne:2,cast:false}),0,-SH/2-.083,0);this.g.visible=false}
  pose(p){this.g.visible=true;this.g.position.set(p.x,p.y,p.z);this.g.rotation.set(p.rx,p.ry,p.rz);this.g.scale.setScalar(p.s);this.g.updateMatrixWorld(true)}
  at(x,y,z=0,o=new V3()){return o.set(x,y,z).applyMatrix4(this.g.matrixWorld)}
  show(a,b=null,mix=0,wave=0){this.u.a.value=a;this.u.b.value=b||a;this.u.mixB.value=mix;this.u.useWave.value=wave}
}
/** The card that is swiped away: the picture of it from the real screen, on a slab of its own. */
export class Card{constructor(S){this.m=S.slab({half:[1.8371,2.5843,.035],r:.26,e:.03,col:lin('#23213A'),rough:.24,nc:12,ne:3,map:null});this.m.userData.U.hasMap.value=1;this.m.visible=false}}
/** Plug, cable and the box at the other end. */
export class Cable{constructor(S){this.plug=new THREE.Group();S.scene.add(this.plug);const put=(g,m,x=0,y=0,z=0)=>{g.add(m);m.position.set(x,y,z);return m};
    put(this.plug,S.slab({half:[.265,.36,.125],r:.11,e:.06,col:lin('#F2A65A'),rough:.42,nc:8,ne:5}),0,-.36);put(this.plug,S.slab({half:[.155,.17,.052],r:.05,e:.03,col:lin('#d9d8e4'),metal:1,rough:.18,nc:6,ne:3}),0,.13);
    this.cord=S.tube(lin('#F2A65A'),.075,96,14);
    this.box=new THREE.Group();S.scene.add(this.box);const c=document.createElement('canvas');c.width=1300;c.height=800;const x=c.getContext('2d');x.save();x.translate(650,400);x.rotate(-.045);x.fillStyle='#fbf7ec';x.beginPath();x.roundRect(-330,-130,660,250,16);x.fill();x.fillStyle='#2b2543';x.font='800 190px Gab';x.textAlign='center';x.letterSpacing='-4px';x.fillText('Attic',0,58);x.restore();
    const t=new THREE.CanvasTexture(c);t.colorSpace=THREE.SRGBColorSpace;t.generateMipmaps=true;t.minFilter=THREE.LinearMipmapLinearFilter;t.anisotropy=4;this.shell=put(this.box,S.slab({half:[1.3,.8,.2],r:.22,e:.13,col:lin('#6D5FC4'),rough:.38,nc:10,ne:6,map:t}));this.led=put(this.box,S.slab({half:[.05,.05,.02],r:.05,e:.01,col:lin('#7FE0D2'),emit:1,nc:8,ne:2,cast:false}),1.05,.56,.19);
    this.vis(false)}
  vis(v){this.plug.visible=this.cord.visible=this.box.visible=v}
  lay(){this.plug.updateMatrixWorld(true);this.box.updateMatrixWorld(true);const a=new V3(0,-.70,0).applyMatrix4(this.plug.matrixWorld),da=new V3(0,-1,0).transformDirection(this.plug.matrixWorld),b=new V3(-1.28,0,0).applyMatrix4(this.box.matrixWorld),db=new V3(-1,0,0).transformDirection(this.box.matrixWorld);const d=a.distanceTo(b);this.curve=new THREE.CubicBezierCurve3(a,a.clone().addScaledVector(da,d*.42),b.clone().addScaledVector(db,d*.62),b);this.cord.userData.along(this.curve)}}
/** The app's own icon, built instead of drawn: a folder with a horn growing out of it. */
export class Logo{constructor(S,hornShape){this.g=new THREE.Group();S.scene.add(this.g);const put=(m,x=0,y=0,z=0)=>{this.g.add(m);m.position.set(x,y,z);return m};
    // The measures of ic_launcher_foreground.xml, one unit for every 10.8 of its own.
    this.back=put(S.slab({half:[1.99,.80,.10],r:.36,e:.08,col:lin('#C9772F'),rough:.42,nc:10,ne:4}),-.05,-.59,-.62);this.tab=put(S.slab({half:[.86,.70,.10],r:.36,e:.08,col:lin('#C9772F'),rough:.42,nc:10,ne:4}),-1.18,-.03,-.62);
    this.front=put(S.slab({half:[2.32,1.01,.13],r:.34,e:.11,col:lin('#F2A65A'),rough:.36,nc:10,ne:5}),0,-1.655,.66);this.front.rotation.x=.07;
    this.shape=hornShape(4.05,2.0,7,.05);this.horn=S.horn(this.shape);this.horn.mesh.visible=false;const c=['#17A398','#7FE0D2'].map(lin),w=lin('#F6F2FF');this.cols=this.shape.map((_,i)=>i===6?w:c[i%2]);this.g.visible=false}
  /** k(i): how far ridge i has grown; glow(i): how bright it still flashes. */
  pose(m,k,glow){const M=this.horn.M;M.makeTranslation(-.16,-1.05,0).multiply(new M4().makeRotationZ(1.325));M.premultiply(m);for(let i=0;i<7;i++){const c=this.cols[i];this.horn.P.setXYZW(i,0,0,0,Math.max(k(i),1e-4));this.horn.C.setXYZW(i,c[0],c[1],c[2],glow(i));this.horn.S.setXYZW(i,.60,1,0,0)}this.horn.touch()}}
