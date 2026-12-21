"""The film's music and every sound in it, made from nothing: 120 beats a minute, E flat, one piece.
Usage: python3 music.py v|h OUT.wav"""
import sys, json, numpy as np
from scipy import signal
from scipy.io import wavfile
SR=48000; END=25.0; N=int(SR*(END+2.0)); rng=np.random.default_rng(7)
fmt=sys.argv[1]; OUT=sys.argv[2]
sim=json.load(open(f'../out/sim/{fmt}.json'))
CUT,DROP,DOCK,SWIPE,DRIVE,PLUG,MOVED,YOURS,NOTE,DARK,FINAL=2.5,3.5,6.0,7.5,11.5,12.0,13.5,14.5,17.5,20.5,23.5
SWIPES=[8,8.5,9,9.5,10,10.5,11]; KEEP=3; TICKS=[19.5,19.75,20.0]; TYPE0,TYPE1=17.9,19.25
def ridge(i):
    g=[k for k,(a,b) in enumerate([(0,5),(5,19),(19,30),(30,32)]) if a<=i<b][0]; a,b=[(0,5),(5,19),(19,30),(30,32)][g]; s=[3.72,4.0,4.5,5.0][g]; e=[4.0,4.5,5.0,5.125][g]; return s+(e-s)*((i-a+1)/(b-a))
hz=lambda m:440*2**((m-69)/12)
NAMES={'C':0,'Db':1,'D':2,'Eb':3,'E':4,'F':5,'Gb':6,'G':7,'Ab':8,'A':9,'Bb':10,'B':11}
def n(s): p,o=(s[:-1],int(s[-1])); return 12*(o+1)+NAMES[p]
class Bus:
    def __init__(s): s.x=np.zeros((N,2),np.float32)
    def put(s,t,y,g=1.0,pan=0.0):
        i=int(round(t*SR)); 
        if y.ndim==1: a=(pan+1)*np.pi/4; y=np.stack([y*np.cos(a),y*np.sin(a)],1)*1.0
        if i<0: y=y[-i:]; i=0
        m=min(len(y),N-i)
        if m>0: s.x[i:i+m]+=(y[:m]*g).astype(np.float32)
bed,drum,bass,keys,fx,wet,big=[Bus() for _ in range(7)]            # wet: into the room; big: into the hall
T=lambda d:np.arange(int(d*SR))/SR
def fade(y,a=.002,r=.01):
    y=y.copy(); k=int(a*SR); q=int(r*SR)
    if k: y[:k]*=np.linspace(0,1,k)[:,None] if y.ndim>1 else np.linspace(0,1,k)
    if q: y[-q:]*=np.linspace(1,0,q)[:,None] if y.ndim>1 else np.linspace(1,0,q)
    return y
def filt(y,kind,f,order=2):
    return signal.sosfilt(signal.butter(order,f,kind,fs=SR,output='sos'),y,axis=0)
def noise(d): return rng.standard_normal(int(d*SR))
def sweep(d,f0,f1,bw=1.0,gain=lambda u:np.sin(np.pi*u),curve=1.0,seed=None):
    """Noise that moves from one pitch to another: wind, whooshes, risers. bw in octaves."""
    y=noise(d+.1); f,t,Z=signal.stft(y,SR,nperseg=1024,noverlap=768); u=np.clip(t/d,0,1); c=np.log2(f0)+(np.log2(f1)-np.log2(f0))*u**curve
    L=np.log2(np.maximum(f,20))[:,None]; Z=Z*np.exp(-((L-c[None])/bw)**2)*gain(u)[None]
    _,o=signal.istft(Z,SR,nperseg=1024,noverlap=768); return fade(o[:int(d*SR)],.003,.01)
def wind(d,f0,f1,**k): a=sweep(d,f0,f1,**k); b=sweep(d,f0,f1,**k); return np.stack([a,b],1)
def glass(m,d=1.6,bright=1.0,vel=1.0):
    t=T(d); f=hz(m); y=np.zeros_like(t)
    for r,a,dc in [(1,1,.9),(2.0,.28,.55),(2.756,.34*bright,.32),(5.404,.20*bright,.13),(8.93,.09*bright,.06)]:
        if f*r<17000: y+=a*np.sin(2*np.pi*f*r*t+rng.random()*.3)*np.exp(-t/(dc*d*.42))
    y+=.10*bright*filt(noise(d),'high',6000)*np.exp(-t/.006); return fade(y*vel*.5,.0008,.03)
def pluck(m,d=.5,bright=1.0,det=.0,body=1.0):
    """A saw whose upper tones die first, like a filter closing."""
    t=T(d); f=hz(m)*(1+det); y=np.zeros_like(t); k=1
    while f*k<11000 and k<40: y+=np.sin(2*np.pi*f*k*t+.3*k)/k*np.exp(-t*(3.2+k*1.35/bright)/(d*1.15)); k+=1
    return fade(y*.42*body,.002,.02)
def pad(ms,d,cut=1400,at=.25,rel=.35):
    t=T(d); L=np.zeros_like(t); R=np.zeros_like(t)
    for m in ms:
        for det,pn in [(-.0042,.2),(.0037,.8),(.0011,.5)]:
            f=hz(m)*(1+det); y=np.zeros_like(t); ph=rng.random()*6.28
            for k in range(1,18):
                if f*k>9000: break
                y+=np.sin(2*np.pi*f*k*t+ph*k)/k*(1/(1+(f*k/cut)**2.2))
            L+=y*np.cos(pn*np.pi/2); R+=y*np.sin(pn*np.pi/2)
    e=np.minimum(1,t/at)*np.minimum(1,(d-t)/rel); return np.stack([L,R],1)*e[:,None]*.13
def kick(v=1.0,d=.36): t=T(d); f=46+132*np.exp(-t/.026)+30*np.exp(-t/.006); y=np.sin(2*np.pi*np.cumsum(f)/SR)*np.exp(-t/.13)*np.minimum(1,(d-t)/.05); y=np.tanh(y*1.9)*.8+.16*filt(noise(d),'high',2500)*np.exp(-t/.0035); return y*v
def clap(v=1.0):
    d=.32; t=T(d); o=[]
    for c in range(2):
        x=filt(filt(noise(d),'high',750),'low',7500); e=sum(np.where(t>=a,np.exp(-(t-a)/.007),0)*g for a,g in[(0,.7),(.011,.8),(.022,1.)])+np.where(t>=.028,np.exp(-(t-.028)/.075),0)*.55; o.append(x*e)
    return np.stack(o,1)*.42*v
def hat(v=1.0,op=False): d=.22 if op else .06; t=T(d); return filt(noise(d),'high',7800,4)*np.exp(-t/(.062 if op else .014))*.235*v
def thump(f0=95,f1=42,d=.5,v=1.0): t=T(d); f=f1+(f0-f1)*np.exp(-t/.045); return fade(np.tanh(np.sin(2*np.pi*np.cumsum(f)/SR)*1.5)*np.exp(-t/(d*.32)),.001,.05)*v
def tok(m,v=1.0):
    """A file landing on the others: wood with a pitch."""
    d=.16; t=T(d); f=hz(m); y=np.sin(2*np.pi*f*t*(1+.03*np.exp(-t/.004)))*np.exp(-t/.030)+.42*np.sin(2*np.pi*f*2.71*t)*np.exp(-t/.012)+.35*filt(filt(noise(d),'high',900),'low',5200)*np.exp(-t/.007); return fade(y*v*.5,.0006,.02)
def click(f=2600,v=1.0,d=.03): t=T(d); return fade((filt(noise(d),'band',[f*.6,min(f*1.7,20000)])*np.exp(-t/.0035)*1.6+np.sin(2*np.pi*f*t)*np.exp(-t/.0028)*.5)*v,.0003,.004)
def low(t,m,d,v=1.0):
    x=T(d); f=hz(m); y=np.sin(2*np.pi*f*x)+.42*np.sin(4*np.pi*f*x)*np.exp(-x/.12)+.20*np.sin(6*np.pi*f*x)*np.exp(-x/.07); bass.put(t,fade(np.tanh(y*1.25)*np.minimum(1,np.exp(-(x-.05)/(d*1.4))),.004,.025),.40*v)
def switch(t):                                                       # the lights
    fx.put(t-.004,click(1900,.75)); fx.put(t+.011,click(900,.55,.05)); big.put(t,thump(120,40,.6,.8)); fx.put(t,thump(120,40,.42,.75))

# ---------------------------------------------------------------- 1. the pile
PENTA=[n(x) for x in ('C3','Eb3','F3','G3','Bb3','C4','Eb4','F4','G4','Bb4','C5','Eb5','G5')]
hits=sorted(h for h in sim['hits'] if h[0]<CUT); HX=sim['HX']; k0=1.0 if fmt=='v' else .62
for i,(t,s,x,c) in enumerate(hits):
    if t<0: continue
    dens=sum(1 for h in hits if abs(h[0]-t)<.12); v=min(1.,.42+s/22)/(1+.11*dens)**.75*k0*(1.55 if t<1.3 else 1.0); up=min(1,t/CUT)
    m=PENTA[int(np.clip((x/HX*.5+.5)*7+up*5.4+rng.random()*.8,0,12))]; pan=float(np.clip(x/HX*.75,-1,1)); fx.put(t,tok(m,v*1.05),1.0,pan); wet.put(t,tok(m,v),.30,pan)
    if dens<5: fx.put(t,thump(110,55,.20,v*.55),1.0,pan*.3)
bed.put(0,pad([n('Eb2'),n('Bb2')],CUT,cut=500,at=.8,rel=.004),.8); low(0,n('Eb1'),1.2,.55); low(1.25,n('Eb1'),1.2,.7)
bed.put(.9,pad([n('Eb3'),n('Bb3'),n('Db4'),n('F4')],CUT-.9,cut=1500,at=1.5,rel=.004),1.25)
fx.put(.8,wind(CUT-.8,260,5200,bw=.9,gain=lambda u:u**2.6,curve=1.25),.62)
t=T(CUT-1.0); f=hz(n('Eb3'))*2**(2*(t/(CUT-1.0))**1.7); ph=2*np.pi*np.cumsum(f)/SR; fx.put(1.0,fade(sum(np.sin(ph*k)/k for k in range(1,7))*(t/(CUT-1.0))**2.4*.16,.01,.004))
for i in range(14): fx.put(CUT-14*.0625+i*.0625,hat(.25+.05*i),.9,(-1)**i*.35)
# ---------------------------------------------------------------- 2. of what?
switch(CUT); bed.put(CUT+.05,pad([n('Eb1'),n('Eb2')],DROP-CUT-.05,cut=170,at=.3,rel=.05),.55)
rev=glass(n('Eb5'),1.0,1.2)+glass(n('Bb5'),1.0,1.)+glass(n('G5'),1.0,1.); rev=rev[::-1][-int(.42*SR):]; fx.put(DROP-.42,fade(rev*np.linspace(0,1,len(rev))**2,.01,.002),.55); fx.put(DROP-.40,wind(.40,700,7500,bw=.9,gain=lambda u:u**2.2),.42)
# ---------------------------------------------------------------- 3. the whirl, one glass note for each ridge
fx.put(DROP,thump(150,36,1.1,1.15)); big.put(DROP,thump(150,36,.7,.7)); drum.put(DROP,kick(1.0)); fx.put(DROP,wind(1.5,5200,420,bw=1.1,gain=lambda u:np.exp(-u*3.4)*np.minimum(1,u*60)),.75)
tt=T(1.75); wh=np.stack([sweep(1.75,500,1500,bw=.8,gain=lambda u:np.sin(np.pi*u)**.7) for _ in range(2)],1); ro=2*np.pi*.83*tt*1.6; wh[:len(tt)]*=np.stack([.55+.45*np.cos(ro),.55-.45*np.cos(ro)],1)[:len(wh)]; fx.put(DROP+.05,wh,.55)
SCALE=[0,2,4,5,7,9,11]; root=n('Eb3')
for i in range(32):
    m=root+12*(i//7)+SCALE[i%7]; 
    if m>n('Eb7'): m-=12
    y=glass(m,1.25,.75,.5+.012*i); keys.put(ridge(i),y,.40,-.7+1.4*i/31); big.put(ridge(i),y,.26,-.7+1.4*i/31); fx.put(ridge(i),click(3200+90*i,.10),1,-.7+1.4*i/31)
CH={'Ab':['Ab2','Eb3','G3','Bb3','C4','Eb4'],'Bb':['Bb2','F3','Ab3','C4','D4','F4'],'Cm':['C3','G3','Bb3','D4','Eb4','G4'],'Eb':['Eb3','G3','Bb3','D4','F4','Bb4'],'Fm':['F3','Ab3','C4','Eb4','G4','C5'],'Gm':['G3','Bb3','D4','F4','Bb4','D5'],'Ab2':['Ab3','C4','Eb4','G4','Bb4','Eb5'],'Bb2':['Bb3','D4','F4','Ab4','C5','F5'],'C':['C4','E4','G4','B4','D5','G5'],'Bb11':['Bb2','Ab3','C4','Eb4','F4','Ab4']}
def stab(t,ch,v=1.0,d=.55,bright=1.0,hall=.35):
    for i,s in enumerate(CH[ch]):
        for det,pn in((-.0035,-.55),(.0035,.55)): y=pluck(n(s),d,bright,det); keys.put(t+i*.0015,y,.20*v,pn); wet.put(t,y,.20*v*hall,pn)
for t,c in((4.0,'Ab'),(4.5,'Bb'),(5.0,'Cm')): stab(t,c,1.1,.9,1.5); fx.put(t,thump(100,50,.3,.55)); drum.put(t,kick(.8))
bed.put(DROP,pad([n(x) for x in CH['Ab']],2.05,cut=1300,at=.5,rel=.1),.75)
fx.put(4.6,wind(.9,500,6500,bw=.8,gain=lambda u:u**2.4),.42)
for i in range(4): drum.put(5.25+i*.0625,clap(.25+.13*i))
# ---------------------------------------------------------------- 4. the groove
bars=[(5.5,'Ab',2.0),(7.5,'Bb',2.0),(9.5,'Cm',2.0),(11.5,'Ab',2.0),(13.5,'Bb11',1.0)]
kicks=[t for t in np.arange(5.5,17.5,.5)]+[17.5,18.0,18.5,19.0,19.5,20.0]
for t in kicks: drum.put(t,kick(1.0 if t<17.5 else .72))
for t in np.arange(6.0,17.5,1.0): drum.put(t,clap(1.0)); wet.put(t,clap(.8),.35)
for t in(18.0,19.0,20.0): drum.put(t,clap(.45)); wet.put(t,clap(.5),.4)
for t in np.arange(5.5,17.5,.5): drum.put(t+.25,hat(.72,True),1,.18)
for k,t in enumerate(np.arange(5.5,20.45,.125)):
    v=[.55,.24,.40,.30][k%4]*(1 if t<17.5 else .62); drum.put(t+(.012 if k%2 else 0),hat(v),1,-.30 if k%2 else .26)
for t in(7.25,7.375,11.25,11.3125,11.375,14.25,14.3125,14.375,14.4375): drum.put(t,clap(.42))
roots={'Ab':'Ab1','Bb':'Bb1','Cm':'C2','Bb11':'Bb1'}
for t0,c,L in bars:
    r=n(roots[c]); 
    for st,dg,ln,v in((2,0,.16,1.),(3,0,.10,.7),(6,0,.17,1.),(7,12,.09,.6),(10,0,.16,1.),(11,0,.10,.7),(14,0,.13,1.),(15,7,.10,.8)):
        if st*.125<L: low(t0+st*.125,r+dg,ln,v)
    for st,v in((0,1.),(3,.72),(6,.86),(11,.70),(14,.80)):
        if st*.125<L: stab(t0+st*.125,c,.62*v,.34,.8+.25*(t0>7))
    bed.put(t0,pad([n(x) for x in CH[c]],L+.05,cut=950,at=.05,rel=.08),.62)
# a small tune on top: the horn's own voice
for t,s,v in((5.5,'Eb5',.6),(5.875,'G5',.5),(6.25,'Bb5',.6),(6.75,'Eb6',.55),(7.0,'D6',.45),(7.25,'Bb5',.45),(11.5,'Eb5',.5),(12.375,'G5',.5),(12.5,'Bb5',.5),(12.75,'Eb6',.5)):
    y=glass(n(s),1.1,.7,v); keys.put(t,y,.34,.2); big.put(t,y,.22,-.2)
# the horn lands
fx.put(DOCK,click(1500,.9,.05)); fx.put(DOCK+.012,thump(170,62,.30,.95)); fx.put(DOCK-.30,wind(.30,600,2600,bw=.8,gain=lambda u:u**2),.35)
for s in('Eb5','Bb5','Eb6','G6'): y=glass(n(s),1.8,1.1,.6); keys.put(DOCK,y,.26); big.put(DOCK,y,.30)
fx.put(7.0,wind(.62,350,2400,bw=.85,gain=lambda u:np.sin(np.pi*u)**1.4),.52)                       # the phone turns round
# ---------------------------------------------------------------- 5. swiping
for i,(t,s) in enumerate(zip(SWIPES,('G5','F5','Eb5',None,'D5','C5','Bb4'))):
    d=1 if i==KEEP else -1; w=sweep(.34,1100,5200 if d>0 else 3600,bw=.75,gain=lambda u:np.sin(np.pi*np.minimum(1,u*1.15))**1.2,curve=.7); m=len(w); p=np.linspace(0,1,m); L,R=((1-p*.85),(.35+p*.65)) if d>0 else ((.35+p*.65),(1-p*.85)); fx.put(t-.13,np.stack([w*L,w*R],1),.80)
    fx.put(t-.10,click(1300,.35,.04),1,0)
    if i==KEEP:
        for q,a in(('Bb5',.0),('Eb6',.03),('G6',.06),('Bb6',.09)): y=glass(n(q),2.2,.8,.7); keys.put(t+a,y,.34); big.put(t+a,y,.40)
    else: y=glass(n(s),.7,.9,.7); keys.put(t,y,.42,-.35); wet.put(t,y,.25,-.35); fx.put(t+.27,thump(120,64,.16,.42),1,-.8)
# ---------------------------------------------------------------- 6. the drive
fx.put(11.55,wind(.45,300,1500,bw=.8,gain=lambda u:u**2.2),.45)
fx.put(PLUG-.012,click(3400,.8)); fx.put(PLUG+.022,click(1700,1.0,.05)); fx.put(PLUG+.022,thump(200,70,.22,.9)); wet.put(PLUG+.02,click(1700,.8,.05),.5)
for q,a in(('Bb5',.07),('Eb6',.17)): y=glass(n(q),1.2,.35,.9); keys.put(PLUG+a,y,.46); big.put(PLUG+a,y,.22)
arp=['Bb3','C4','D4','F4','G4','Bb4','C5','D5','F5','G5','Bb5','C6']
for i,a in enumerate(json.load(open('photos.json'))):
    y=glass(n(arp[min(11,int(i/30*12))]),.35,.6,.42); keys.put(a,y,.30,.45*np.sin(i*1.7)); fx.put(a,click(2400+40*i,.12),1,.4*np.sin(i*1.7)); fx.put(a,thump(150,80,.06,.16))
fx.put(12.5,wind(1.0,420,2600,bw=.7,gain=lambda u:np.sin(np.pi*np.minimum(1,u*.9+.05))),.32)
for s in('Bb4','D5','F5','Ab5','C6','F6'): y=glass(n(s),1.6,1.0,.7); keys.put(MOVED,y,.24); big.put(MOVED,y,.26)
br=wind(.78,1500,620,bw=.45,gain=lambda u:np.minimum(1,u*7)*(1-u)**1.5)+.6*wind(.78,3300,2100,bw=.35,gain=lambda u:np.minimum(1,u*7)*(1-u)**1.8); fx.put(MOVED+.10,br,.62); wet.put(MOVED+.10,br,.25)
fx.put(14.05,wind(.45,600,7000,bw=.8,gain=lambda u:u**2.4),.50)
# ---------------------------------------------------------------- 7. six colours, six chords, one step up each time
for i,c in enumerate(('Eb','Fm','Gm','Ab2','Bb2','C')):
    t=YOURS+i*.5; stab(t,c,1.35,.62,1.5+.16*i,.6); stab(t+.25,c,.55,.22,1.0+.1*i); stab(t+.375,c,.42,.18,1.0+.1*i); bed.put(t,pad([n(x) for x in CH[c]],.52,cut=1500+260*i,at=.01,rel=.05),.75)
    r=n(['Eb2','F2','G1','Ab1','Bb1','C2'][i]); low(t+.125,r,.10,.8); low(t+.25,r,.16); low(t+.375,r+12,.09,.7)
    fx.put(t-.03,wind(.40,900+180*i,5200,bw=.95,gain=lambda u:np.exp(-u*4.2)*np.minimum(1,u*22)),.62)
    y=glass(n(['G5','Ab5','Bb5','C6','D6','E6'][i]),1.0,1.0,.8); keys.put(t,y,.42); big.put(t,y,.24)
# ---------------------------------------------------------------- 8. a note
bed.put(17.5,pad([n(x) for x in CH['Ab2']],2.05,cut=1250,at=.05,rel=.1),.72); bed.put(19.5,pad([n(x) for x in CH['Bb2']],1.0,cut=1250,at=.05,rel=.02),.72)
for t0,r in((17.5,'Ab1'),(18.0,'Ab1'),(18.5,'Ab1'),(19.0,'Ab1'),(19.5,'Bb1'),(20.0,'Bb1')): low(t0+.25,n(r),.18,.85)
for t0,c in((17.5,'Ab2'),(18.375,'Ab2'),(19.5,'Bb2')): stab(t0,c,.55,.5,.7,.6)
q=TYPE0; k=0
while q<TYPE1:
    fx.put(q,click(1500+rng.random()*900,.34+.12*(k%4==0),.035),1,-.25+.5*rng.random()); fx.put(q,thump(230,130,.05,.10),1,0); q+=(TYPE1-TYPE0)/27*(1+.25*(rng.random()-.5)); k+=1
for t,s in zip(TICKS,('Bb5','D6','F6')): y=glass(n(s),1.3,.9,.9); keys.put(t+.02,y,.46); big.put(t+.02,y,.30); fx.put(t,click(2900,.5)); fx.put(t+.03,click(1900,.3))
# ---------------------------------------------------------------- 9. lights out, and quiet
switch(DARK); bed.put(DARK+.06,pad([n('C2'),n('G2'),n('Eb3'),n('Bb3'),n('D4')],.94,cut=620,at=.25,rel=.12),.85)
for t,ss in((DARK+.02,('C3','G3','Eb4')),(21.0,('Bb2','F3','D4'))):
    for s in ss: y=pluck(n(s),1.6,.45); keys.put(t,y,.26); big.put(t,y,.26)
for s in('Ab2','Eb3','G4'): y=pluck(n(s),1.5,.35); keys.put(21.5,y,.22); big.put(21.5,y,.34)
for t,q in((22.02,'G4'),(22.15,'Eb4')): y=glass(n(q),.35,.15,.55); keys.put(t,y,.20); wet.put(t,y,.12)
# ---------------------------------------------------------------- 10. the icon
fx.put(22.92,wind(.58,360,5600,bw=.95,gain=lambda u:u**2.0),.50); fx.put(22.44,wind(.34,420,1700,bw=.85,gain=lambda u:np.sin(np.pi*u)**1.2),.50); fx.put(22.66,wind(.24,1900,500,bw=.8,gain=lambda u:u**1.4),.40); fx.put(22.89,thump(170,58,.28,1.0)); fx.put(22.885,click(900,.5,.05)); fx.put(22.84,thump(120,70,.14,.35))
for i,s in enumerate(('Eb4','G4','Bb4','Eb5','G5','Bb5','Eb6')): y=glass(n(s),1.6,.9,.8); t=22.93+i*.078; keys.put(t,y,.42,-.4+.13*i); big.put(t,y,.30,-.4+.13*i); fx.put(t,click(2600+200*i,.2))
fx.put(FINAL,thump(150,34,1.5,1.2)); big.put(FINAL,thump(150,36,.9,.8)); drum.put(FINAL,kick(1.0)); drum.put(FINAL,clap(.6)); big.put(FINAL,clap(.7),.6)
fx.put(FINAL,wind(1.5,7000,900,bw=1.2,gain=lambda u:np.exp(-u*4.0)*np.minimum(1,u*60)),.50)
bed.put(FINAL,pad([n(x) for x in('Eb2','Bb2','Eb3','G3','Bb3','F4','G4')],1.9,cut=1700,at=.01,rel=1.2),1.15); stab(FINAL,'Eb',1.4,1.5,1.4,.8); low(FINAL,n('Eb1'),1.3,1.1)
for i,s in enumerate(('G5','Bb5','Eb6','F6','Bb6')): y=glass(n(s),2.4,.8,.7); keys.put(FINAL+.02*i,y,.30,-.4+.2*i); big.put(FINAL+.02*i,y,.36,-.4+.2*i)
for t,s in((23.875,'G6'),(24.0,'Bb6'),(24.25,'Eb7')): y=glass(n(s),1.6,.5,.35); keys.put(t,y,.22,.4); big.put(t,y,.30,-.4)

# ---------------------------------------------------------------- the rooms
def hall(sec,cut,seed,pre=.012):
    r=np.random.default_rng(seed); t=T(sec); o=[]
    for c in range(2):
        x=r.standard_normal(len(t)); lo=filt(x,'low',900); mid=filt(filt(x,'high',900),'low',4200); hi=filt(filt(x,'high',4200),'low',cut); y=lo*np.exp(-t/(sec*.20))+mid*np.exp(-t/(sec*.16))+hi*np.exp(-t/(sec*.085)); o.append(np.concatenate([np.zeros(int(pre*SR)),y]))
    i=np.stack(o,1); return i/np.sqrt((i**2).sum(0)).mean()
def room(x,ir): return np.stack([signal.fftconvolve(filt(x[:,c],'high',180),ir[:,c])[:N] for c in range(2)],1)
W1=room(wet.x,hall(.9,9000,1)); W2=room(big.x,hall(3.0,8000,2,.022))
# silence is part of the tune: nothing rings on across the two switches
def gate(x,a,b,fl=.0):
    i,j=int(a*SR),int(b*SR); r=int(.012*SR); e=np.ones(N); e[i:i+r]=np.linspace(1,fl,r); e[i+r:j]=fl; e[j:]=1; return x*e[:,None]
# ---------------------------------------------------------------- the pump: everything breathes with the kick
d=np.zeros(N); 
for t in list(kicks)+[DROP,FINAL,4.0,4.5,5.0]:
    i=int(t*SR); m=int(.30*SR); u=np.arange(m)/m; d[i:i+m]=np.maximum(d[i:i+m],(1-u)**1.6)
duck=(1-.62*d)[:,None]; soft=(1-.30*d)[:,None]
B=gate(bed.x,CUT,CUT+.04)*duck; W1=gate(W1,CUT+.10,DROP-.45); W2=gate(W2,CUT+.55,DROP-.45)
def say(name,x):
    y=x[int(7.5*SR):int(17.5*SR)]; print(f'{name:6} rms {20*np.log10(np.sqrt((y**2).mean())+1e-9):6.1f} peak {20*np.log10(np.abs(y).max()+1e-9):6.1f}')
# the low middle belongs to the bass: everything held steps out of it
B=filt(B,'high',170); K=filt(keys.x,'high',190)*soft; W1=filt(W1,'high',260)*soft; W2=filt(W2,'high',260)*soft; bs=bass.x*(1-.5*d)[:,None]
BU=dict(bed=(B,.74),keys=(K,1.25),bass=(bs,1.0),drum=(drum.x,1.2),fx=(fx.x,1.0),room=(W1,.60),hall=(W2,.74))
for k,(x,g) in BU.items(): say(k,x*g)
mix=sum(x*g for x,g in BU.values())
# the last chord is the biggest thing in the film, but not by that much
a=np.ones(N); i=int(FINAL*SR); a[i:]=.70; a[int(DROP*SR):int((DROP+.25)*SR)]=.80; a=signal.sosfiltfilt(signal.butter(1,30,'low',fs=SR,output='sos'),a); mix=mix*a[:,None]
# a little air, a little less wool
wool=filt(filt(mix,'high',210),'low',420); air=filt(mix,'high',2600); mix=mix-.22*wool+.24*air
mix=filt(mix,'high',28)
sidelow=(mix[:,0]-mix[:,1])/2; sl=filt(sidelow,'low',140); mix[:,0]-=sl; mix[:,1]+=sl                # the deepest notes in the middle
mix=mix[:int(END*SR)]; k=int(.32*SR); mix[-k:]*=(np.cos(np.linspace(0,np.pi,k))*.5+.5)[:,None]
np.save(OUT.replace('.wav','.npy'),mix.astype(np.float32))
# ---------------------------------------------------------------- loud enough, never clipped
def limit(x,ceil):
    a=np.abs(signal.resample_poly(x,4,1,axis=0)).max(1)[:len(x)*4].reshape(-1,4).max(1); g=np.minimum(1,ceil/np.maximum(a,1e-9)); L=int(.004*SR); from scipy.ndimage import minimum_filter1d,uniform_filter1d
    g=minimum_filter1d(g,2*L+1); rel=np.exp(-1/(.09*SR)); g=g.copy(); 
    # release by hand would be a slow loop: a filter that only looks back does the same
    s=signal.lfilter([1-rel],[1,-rel],1-g); g=np.minimum(g,1-s); g=uniform_filter1d(g,L); return x*g[:,None]
import subprocess
def lufs(x):
    wavfile.write('/tmp/_l.wav',SR,x.astype(np.float32)); r=subprocess.run(['ffmpeg','-hide_banner','-i','/tmp/_l.wav','-af','ebur128=peak=true','-f','null','-'],capture_output=True,text=True).stderr; i=r.rindex('Summary'); s=r[i:]; import re; return float(re.search(r'I:\s+(-?[\d.]+)',s)[1]),float(re.search(r'Peak:\s+(-?[\d.]+)',s)[1])
g=1.0; ceil=10**(-1.3/20)
for _ in range(5):
    y=limit(np.tanh(mix*g*.92)/.92,ceil); L,Pk=lufs(y); g*=10**((-14.0-L)/20)
    if abs(L+14)<.12: break
print(fmt,'loudness',L,'peak',Pk,'gain',round(g,3)); wavfile.write(OUT,SR,(np.clip(y,-1,1)*32767).astype(np.int16))
