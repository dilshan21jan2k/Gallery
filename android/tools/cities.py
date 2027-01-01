# Packs GeoNames cities (all-the-cities, CC BY 4.0) into a small binary table sorted by latitude.
import sys,struct,math
b=open(sys.argv[1],'rb').read(); p=0
def vi():
    global p; s=r=0
    while True:
        c=b[p]; p+=1; r|=(c&127)<<s; s+=7
        if c<128: return r
z=lambda v:(v>>1)^-(v&1)
lat=lon=0; out=[]
while p<len(b):
    end=vi(); end+=p; c={}
    while p<end:
        t=vi(); f,w=t>>3,t&7
        if w==2: n=vi(); c[f]=b[p:p+n]; p+=n
        elif w==0: c[f]=vi()
        else: raise SystemExit("wire %d"%w)
    lon+=z(c.get(10,0)); lat+=z(c.get(11,0))
    if c.get(7,b'')in(b'PPLX',b'PPLH',b'PPLQ',b'PPLW',b'PPLCH'): continue
    if not c.get(3) or not c.get(2): continue
    out.append((round(lat/1e3),round(lon/1e3),c.get(9,0),c[3].decode(),c[2].decode()))
out.sort(); cc=sorted({o[3] for o in out})
d=bytearray(struct.pack('>IH',len(out),len(cc))); d+=''.join(cc).encode()
for o in out: d+=struct.pack('>hh',o[0],o[1])
for o in out: d.append(min(255,int(math.log10(max(o[2],1))*30)))
for o in out: d.append(cc.index(o[3]))
for o in out: n=o[4].encode()[:255]; d.append(len(n)); d+=n
open(sys.argv[2],'wb').write(d); print(len(out),len(cc),len(d))
print([o for o in out if o[4] in('Colombo','Kandy','Paris','Galle') and o[2]>50000])
