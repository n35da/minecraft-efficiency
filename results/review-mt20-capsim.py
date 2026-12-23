# One player, vanilla distances, strict per-mob cap of 70: how many monsters stand in the test's square?
import random, math, sys
def run(seed, ticks=4000):
    r=random.Random(seed); px,pz=r.randrange(16)+.5,r.randrange(16)+.5
    near=lambda x,z:((x//16)*16+8-px)**2+((z//16)*16+8-pz)**2<16384
    chunks=[(cx,cz) for cx in range(-9,11) for cz in range(-9,11) if near(cx*16,cz*16)]
    mobs=[]; counts=[]; extra=[]
    for t in range(ticks):
        counted=sum(near(m[0],m[1]) for m in mobs)
        for cx,cz in r.sample(chunks,len(chunks)) if counted<70 else ():
            if counted>=70: break
            if r.random()>.05: continue      # most attempts fail on light, height or blocks
            x0,z0=cx*16+r.randrange(16),cz*16+r.randrange(16)
            for _ in range(3):
                x,z=x0,z0
                for _ in range(math.ceil(r.random()*4)):
                    x+=r.randrange(6)-r.randrange(6); z+=r.randrange(6)-r.randrange(6)
                    d=(x+.5-px)**2+(z+.5-pz)**2
                    if not 576<d<16384 or (near(x,z) and counted>=70): continue
                    mobs.append([x+.5,z+.5,0]); counted+=near(x,z)
        keep=[]
        for m in mobs:
            m[2]+=1
            if m[2]<100 and r.random()<1/120: m[0]+=r.uniform(-10,10); m[1]+=r.uniform(-10,10)
            d=(m[0]-px)**2+(m[1]-pz)**2
            if d>16384 or (m[2]>600 and d>1024 and r.random()<1/800): continue
            keep.append(m)
        mobs=keep; n=sum(abs(m[0]-px)<=128.5 and abs(m[1]-pz)<=128.5 for m in mobs)
        counts.append(n)
    return counts
N=60; late=[]; stuck=0; over=0; mx=0
for s in range(N):
    c=run(s)[300:]; late+=c; stuck+=min(c)>70; over+=max(c)>70; mx=max(mx,max(c))
late.sort(); print(f"{N} runs: average {sum(late)/len(late):.1f}, median {late[len(late)//2]}, highest {mx}; over 70 in {100*sum(v>70 for v in late)/len(late):.0f}% of ticks; ever over in {over} runs; over for all of the last 3700 ticks in {stuck}")
