# Original ambient score for the 228 s "小安·数字拐杖" product film.
# Pure numpy synthesis: warm pad, soft mallet motif, sub bass, transition bells.
import numpy as np, wave, math, os
BASE=os.path.dirname(os.path.abspath(__file__))

SR=44100; TOTAL=228.0; N=int(SR*TOTAL)
BPM=76.0; BEAT=60.0/BPM; BAR=4*BEAT; SEG=2*BAR
buf=np.zeros((N,2),dtype=np.float32)

def midi(m): return 440.0*2**((m-69)/12)

def env_ad(t, a, d, total):
    # smooth attack, exponential decay, short release at tail
    e=np.ones_like(t)
    ia=t<a; e[ia]=0.5-0.5*np.cos(np.pi*t[ia]/a)
    id_=t>d; e[id_]*=np.exp(-(t[id_]-d)/0.7)
    tail=total*0.16
    ir=t>total-tail; e[ir]*=0.5+0.5*np.cos(np.pi*(t[ir]-(total-tail))/tail)
    return e

def add(start, sigL, sigR, gain=1.0, pan=0.0):
    i0=int(start*SR)
    if i0>=N: return
    n=min(len(sigL),N-i0)
    gl=math.sqrt((1-pan)/2)*1.414; gr=math.sqrt((1+pan)/2)*1.414
    buf[i0:i0+n,0]+=sigL[:n]*gain*gl
    buf[i0:i0+n,1]+=sigR[:n]*gain*gr

CHORDS=[
 ([42,49,52,56,59,64],30),      # F#m9
 ([38,45,50,54,57,64],26),      # Dmaj9
 ([45,52,56,59,61,64],33),      # Amaj9
 ([40,47,51,54,56,63],28),      # E6/9
]
# section gain by start time
def sect(t):
    if t<12: return .62
    if t<36: return .82
    if t<59: return .88
    if t<85: return .90
    if t<112: return .82
    if t<141: return .84
    if t<170: return .90
    if t<197: return .96
    if t<216: return .88
    return .78

# --- pad + bass + mallet, 36 two-bar segments ---
for seg in range(int(math.ceil(TOTAL/SEG))):
    t0=seg*SEG; dur=min(SEG+1.1, TOTAL-t0+1.5)
    if t0>=TOTAL: break
    notes,root=CHORDS[seg%4]
    g=sect(t0)
    t=np.arange(int(dur*SR),dtype=np.float32)/SR
    length=min(SEG+1.0,dur)
    # pad: slow swell, each note slightly detuned L/R
    for j,m in enumerate(notes):
        f=midi(m)
        for ch,det in ((0,-0.0016),(1,0.0016)):
            ff=f*(1+det)
            ph=2*np.pi*ff*t
            s=(np.sin(ph)+0.16*np.sin(2*ph+0.3)+0.045*np.sin(3*ph+0.7)
               +0.02*np.sin(4*ph))
            # slow breathing modulation
            s*=1+0.06*np.sin(2*np.pi*0.085*t+j*0.7)
            a=1.35+0.12*j; rel=1.3
            e=env_ad(t,a,length-0.4,length)
            # lower register notes softer
            w=0.9 if m>50 else 0.65
            if ch==0: add(t0,s*e*0.040*w*g, np.zeros_like(s), 1.0, -0.25)
            else: add(t0,np.zeros_like(s), s*e*0.040*w*g, 1.0, 0.25)
    # sub bass: root sine + soft octave
    f=midi(root)
    sub=(np.sin(2*np.pi*f*t)+0.28*np.sin(2*np.pi*2*f*t+0.2))
    sub*=env_ad(t,0.9,length-0.5,length)
    add(t0,sub*0.042*g, sub*0.042*g)
    # opposite-side bass layer for width at low level
    sub2=np.sin(2*np.pi*f*1.004*t+1.1)*env_ad(t,1.1,length-0.5,length)
    add(t0,sub2*0.016*g, -sub2*0.016*g)
    # mallet motif: sparse arpeggio in upper chord tones
    motif=[(0,4),(1.5,5),(2.5,2),(4,4),(5.5,3),(6.5,5)] if seg%2==0 else [(0,5),(1,3),(3,4),(4.5,2),(6,5)]
    for k,(bt,idx) in enumerate(motif):
        nt=t0+bt*BEAT
        if nt>TOTAL-1.0: continue
        if t0<12 and k not in (0,3): continue
        m=notes[idx%len(notes)]+12
        f=midi(m)
        tt=np.arange(int(1.7*SR),dtype=np.float32)/SR
        p=2*np.pi*f*tt
        s=(np.sin(p)+0.33*np.sin(2*p+0.2)+0.10*np.sin(3*p+0.5)+0.035*np.sin(4.1*p))
        e=env_ad(tt,0.008,0.22,1.7)
        e*=np.exp(-tt/0.95)
        amp=(0.055 if m<80 else 0.040)*(1 if k%3 else 1.15)*g
        pan=(-0.28 if (k+seg)%2 else 0.28)
        add(nt,s*e*amp,s*e*amp*0.95,1.0,pan)
    # soft heartbeat pulse enters in later sections, very low
    if t0>=141 and t0<216:
        for b in (0,2):
            tt=np.arange(int(0.32*SR),dtype=np.float32)/SR
            f=58.0
            pulse=np.sin(2*np.pi*f*tt)*np.exp(-tt/0.075)*(1-np.exp(-tt/0.008))
            add(t0+b*BEAT,pulse*0.05*g,pulse*0.05*g)

# --- transition chimes ---
starts=[12,36,59,85,112,141,170,197,216.0]
for ti,st in enumerate(starts):
    notes,_=CHORDS[(int(st/SEG))%4]
    for k,dd in enumerate((0.0,0.085)):
        m=notes[4-k%3]+24
        f=midi(m)
        tt=np.arange(int(2.8*SR),dtype=np.float32)/SR
        s=(np.sin(2*np.pi*f*tt)+0.3*np.sin(2*np.pi*2.003*f*tt+0.4))*np.exp(-tt/1.05)*(1-np.exp(-tt/0.004))
        g=.032 if k==0 else .021
        add(st+dd,s*g,s*g,1.0,(-0.2 if k==0 else 0.2))
    # airy sweep: short filtered noise rise following the cut
    rng=np.random.default_rng(100+ti)
    n=int(0.9*SR); tt=np.arange(n,dtype=np.float32)/SR
    noise=rng.standard_normal(n).astype(np.float32)
    # gentle highpass by differencing and moving average lowpass
    hp=np.diff(noise,prepend=noise[0])
    lp=np.convolve(hp,np.ones(12,dtype=np.float32)/12,mode='same')
    env=(tt/0.9)**2*np.exp(-tt/0.25)*0.018
    sw=lp*env
    add(st-0.25,sw,sw[::-1]*0.6,1.0,0.0)

# --- gentle final fade and master ---
fade=int(4.5*SR)
tend=np.ones(N,dtype=np.float32)
tend[-fade:]=np.linspace(0,1,fade,dtype=np.float32)**1.8
env_in=np.ones(N,dtype=np.float32)
i0=int(1.2*SR); env_in[:i0]=np.linspace(0,1,i0,dtype=np.float32)**1.2
buf*=tend[:,None]*env_in[:,None]
# soft limiter
peak=float(np.max(np.abs(buf)))
buf=np.tanh(buf*2.4)/2.4
rms=float(np.sqrt(np.mean(buf.astype(np.float64)**2)))
print('peak',peak,'rms',rms,'peak_after',float(np.max(np.abs(buf))))
# normalise to about -19.5 dBFS RMS, keep peak under -3 dBFS
target=10**(-19.5/20)
buf*=target/max(rms,1e-6)
peak2=float(np.max(np.abs(buf)))
if peak2>10**(-3/20):
    buf*=10**(-3/20)/peak2
    print('peak-limited')
# write 16-bit stereo
out=np.clip(buf*32767.0,-32767,32767).astype('<i2')
with wave.open(os.path.join(BASE,'music.wav'),'wb') as w:
    w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR); w.writeframes(out.tobytes())
print('written',len(out)/SR,'s','peak',float(np.max(np.abs(buf))))
