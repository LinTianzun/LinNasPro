import re
SRC='app/src/main/java/com/linnaspro/app/ui/tabs/FileTabController.kt'
lines=open(SRC,encoding='utf-8').read().split('\n')

def brace_end(start):
    depth=0; started=False; i=start
    while i < len(lines):
        ln=lines[i]; k=0; in_block=False
        while k < len(ln):
            c=ln[k]
            if in_block:
                if ln.startswith('*/',k): in_block=False; k+=2; continue
                k+=1; continue
            if ln.startswith('//',k): break
            if ln.startswith('/*',k): in_block=True; k+=2; continue
            if ln.startswith('"""',k):
                k+=3
                while k<len(ln) and not ln.startswith('"""',k): k+=1
                k+=3; continue
            if c=='"':
                k+=1
                while k<len(ln):
                    if ln[k]=='\\': k+=2; continue
                    if ln[k]=='"': k+=1; break
                    k+=1
                continue
            if c=="'":
                k+=1
                while k<len(ln):
                    if ln[k]=='\\': k+=2; continue
                    if ln[k]=="'": k+=1; break
                    k+=1
                continue
            if c=='{': depth+=1; started=True
            elif c=='}':
                depth-=1
                if started and depth==0: return i+1
            k+=1
        i+=1
    return None

pat=re.compile(r'^    (?:private |internal |public )?(?:suspend )?fun ([A-Za-z_][A-Za-z0-9_]*)\s*\(')
res=[]
for i,l in enumerate(lines):
    m=pat.match(l)
    if not m: continue
    name=m.group(1)
    # signature span
    j=i; d=0
    while j < len(lines):
        d += lines[j].count('(')-lines[j].count(')')
        if d<=0: break
        j+=1
    tail='\n'.join(lines[i:j+1])
    after=tail[tail.rfind(')')+1:] if ')' in tail else ''
    if '{' not in after and '=' in after:
        e=j+1
    else:
        e=brace_end(i)
    res.append((name,i,e))
for name,s,e in res:
    print(f'{name}\t{s+1}\t{e}\t{e-s}')
