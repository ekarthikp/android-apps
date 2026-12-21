// Stills: node shoot.mjs v 0.5,1.2,3.4 [n] [out]
import { chromium } from 'playwright-core'; import fs from 'fs'; import { serve } from './srv.mjs';
const [fmt,times,n,out='/tmp/st']=process.argv.slice(2); const port=8140+Math.floor(Math.random()*400); const s=await serve(port);
const b=await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--use-angle=swiftshader','--enable-unsafe-swiftshader','--ignore-gpu-blocklist','--no-sandbox','--enable-webgl']}); const p=await b.newPage({viewport:{width:1920,height:1920}});
p.on('console',m=>{if(!/useProgram|404/.test(m.text())&&['error','warning'].includes(m.type())&&!/GPU stall|swiftshader/i.test(m.text()))console.log(m.type(),m.text().slice(0,1500))}); p.on('pageerror',e=>console.log('PAGE',e.message));
await p.goto(`http://127.0.0.1:${port}/film.html?fmt=${fmt}`); await p.waitForFunction('window.ready||window.boom',null,{timeout:120000}); const boom=await p.evaluate('window.boom'); if(boom){console.log(boom);process.exit(1)}
for(const t of times.split(',')){const ms=await p.evaluate(async([t,n])=>{const o=n?{n}:{};if(film.prep)await film.prep(t);return film.time(t,o)},[+t,+n||0]); const d=await p.evaluate(()=>film.jpg(.93)); fs.writeFileSync(`${out}-${fmt}-${t}.jpg`,Buffer.from(d,'base64')); console.log(t,Math.round(ms)+' ms')}
await b.close(); s.close();
