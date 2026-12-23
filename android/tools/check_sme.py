"""Counts SME and SME2 instructions in the arm64 libraries of an APK or AAR.

Usage: python tools/check_sme.py app.apk [more.aar ...]   (all counts should be 0)
"""
import sys,zipfile,struct,numpy as np
# counts processor instructions that only exist with SME / SME2
def scan(b):
    # executable sections from the ELF program headers
    off,=struct.unpack_from('<Q',b,32); es,n=struct.unpack_from('<HH',b,54); out=[];al=[]
    for i in range(n):
        t,f,o,_,_,fs,_,a=struct.unpack_from('<IIQQQQQQ',b,off+i*es)
        if t==1: al.append(a)
        if t==1 and f&1: out.append(np.frombuffer(b[o:o+fs//4*4],'<u4'))
    w=np.concatenate(out)
    return dict(smstart=int(np.isin(w,[0xD503477F,0xD503437F,0xD503457F]).sum()), rdsvl=int(((w&0xFFFFF800)==0x04BF5800).sum()), sme2_zt0=int(((w&0xFFFFFC1F)==0xE11F8000).sum()), align=hex(min(al)))
for p in sys.argv[1:]:
    z=zipfile.ZipFile(p)
    for i in z.namelist():
        if 'arm64-v8a' in i and i.endswith('.so'):
            print(p.split('/')[-1], i.split('/')[-1], z.getinfo(i).file_size, scan(z.read(i)))
