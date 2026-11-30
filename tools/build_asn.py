# Vyrobí app/src/main/assets/asn.bin.gz z origin-asn (sapics/ip-location-db, PDDL 1.0).
# Stáhnout: https://github.com/sapics/ip-location-db/releases/download/latest/origin-asn-ipv4.csv a origin-asn-ipv6.csv
# Spustit: python build_asn.py  (ve složce s oběma CSV), výsledek asn.bin.gz zkopírovat do app/src/main/assets.
import csv, ipaddress, struct, gzip
def load(fn, v6):
    rows=[]
    with open(fn, newline='', encoding='utf-8') as f:
        for r in csv.reader(f):
            a=int(ipaddress.ip_address(r[0])); b=int(ipaddress.ip_address(r[1]))
            if v6: a>>=64; b>>=64
            rows.append((a,b,int(r[2]),r[3].strip()))
    rows.sort()
    out=[]
    for a,b,asn,name in rows:
        if out and out[-1][2]==asn and out[-1][1]+1>=a:
            out[-1]=(out[-1][0],max(out[-1][1],b),asn,name)
        elif out and a<=out[-1][1]:
            continue  # překryv: necháme první (širší) záznam, binární hledání chce nepřekrývající se úseky
        else: out.append((a,b,asn,name))
    return out
v4=load('origin-asn-ipv4.csv',False); v6=load('origin-asn-ipv6.csv',True)
names={}
for _,_,asn,name in v4+v6: names.setdefault(asn,name)
asns=sorted(names); idx={a:i for i,a in enumerate(asns)}
blob=bytearray(); offs=[]
for a in asns:
    offs.append(len(blob)); blob+=names[a].encode('utf-8')[:120]
offs.append(len(blob))
b=bytearray(b'ASN2')+struct.pack('>iii',len(asns),len(v4),len(v6))
for s,e,asn,_ in v4: b+=struct.pack('>IIi',s,e,idx[asn])
for s,e,asn,_ in v6: b+=struct.pack('>QQi',s,e,idx[asn])
for a in asns: b+=struct.pack('>i',a)
for o in offs: b+=struct.pack('>i',o)
b+=blob
open('asn.bin','wb').write(b)
with gzip.open('asn.bin.gz','wb',9) as g: g.write(b)
import os
print('v4',len(v4),'v6',len(v6),'asn',len(asns),'bin',len(b),'gz',os.path.getsize('asn.bin.gz'))
# kontrola: překryvy a pořadí
for t in (v4,v6):
    assert all(t[i][1] < t[i+1][0] for i in range(len(t)-1))
print('ok, bez překryvů')
