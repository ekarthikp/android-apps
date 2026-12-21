# what a measuring ear can say about the sound: mono, small speaker, clicks, DC, loudness second by second
import subprocess,sys,numpy as np
f=sys.argv[1]
def lufs(filt=''):
    r=subprocess.run(['ffmpeg','-hide_banner','-i',f,'-af',(filt+',' if filt else '')+'ebur128=peak=true','-f','null','-'],capture_output=True,text=True).stderr
    i=[l for l in r.splitlines() if 'I:' in l][-1].split()[1]; p=[l for l in r.splitlines() if 'Peak:' in l][-1].split()[1]; lra=[l for l in r.splitlines() if 'LRA:' in l][-1].split()[1]; return i,p,lra
print('stereo          ',lufs()); print('mono            ',lufs('pan=mono|c0=.5*c0+.5*c1')); print('phone speaker   ',lufs('pan=mono|c0=.5*c0+.5*c1,highpass=f=350:p=2,highpass=f=350:p=2,lowpass=f=12000'))
raw=subprocess.run(['ffmpeg','-loglevel','error','-i',f,'-f','f32le','-ar','48000','-ac','2','-'],capture_output=True).stdout
a=np.frombuffer(raw,np.float32).reshape(-1,2); print('length',len(a)/48000,'DC',a.mean(0),'first/last sample',a[0],a[-1])
d=np.abs(np.diff(a,axis=0)).max(1); k=np.argsort(-d)[:4000]; seen=[]
for i in k:
    if all(abs(i-j)>2400 for j in seen): seen.append(i)
    if len(seen)>=12: break
# a click: a jump that is far above the jumps around it
loc=np.array([d[max(0,i-480):i+480].mean() for i in seen]); print('biggest jumps (s, size, against neighbours):',[(round(i/48000,3),round(float(d[i]),3),round(float(d[i]/l),1)) for i,l in zip(seen,loc)])
L,R=a[:,0],a[:,1]; print('left-right correlation',round(float(np.corrcoef(L,R)[0,1]),3))
m=a.mean(1); n=24000; print('level per half second (dB):',' '.join('%d'%(20*np.log10(np.sqrt((m[i:i+n]**2).mean())+1e-9)) for i in range(0,len(m)-n+1,n)))
