import { chromium } from 'playwright-core'; import fs from 'fs'; import { serve } from './srv.mjs';
const s=await serve(8130); const b=await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--no-sandbox']}); const p=await b.newPage(); p.on('pageerror',e=>console.log('ERR',e.message));
await p.goto('http://127.0.0.1:8130/art.html'); await p.waitForFunction('window.ready',null,{timeout:60000});
fs.mkdirSync('out/big',{recursive:true}); fs.mkdirSync('out/tiles',{recursive:true});
for(const n of ['fireworks','fireworks2','fireworks3','concert','birthday','pocket','snow']){const d=await p.evaluate(n=>big(n),n); fs.writeFileSync(`out/big/${n}.jpg`,Buffer.from(d.split(',')[1],'base64'))}
const t=await p.evaluate('tiles()'); const m=[]; for(const [n,k,w,h,d] of t){fs.writeFileSync(`out/tiles/${n}.png`,Buffer.from(d.split(',')[1],'base64')); m.push({n,k,w,h})} fs.writeFileSync('out/tiles/tiles.json',JSON.stringify(m));
console.log('tiles',m.length); await b.close(); s.close();
