import random,subprocess,sys,os
CP=sys.argv[1]; N=int(sys.argv[2])
def expr(r,arr):
    i=r.choice(['i','i * 2','i + 7','3'])
    o='b' if arr=='a' else 'a'
    return r.choice([i,i,i+' + %s[i]'%o, '%s[i-1] + 1'%arr, '%s[i-2] + i'%arr, '%s[i-1] + %s[i]'%(o,o)])
def stmt(r):
    a=r.choice('ab'); k=r.randrange(6)
    lo=r.randrange(2,8); hi=r.randrange(lo,12)
    if k==0: return '%s[%d] = %d'%(a,r.randrange(12),r.randrange(50))
    if k==1: return '%s[%d to %d] = %d'%(a,lo,hi,r.randrange(50))
    if k<4: return 'for i of %d to %d { %s[i] = %s }'%(lo,hi,a,expr(r,a))
    if k==4: return 'for i of %d to %d { if i %% %d == 0 { %s[i] = %s } }'%(lo,hi,r.randrange(2,4),a,expr(r,a))
    return 'for i of %d to %d { if i > %d { %s[i] = %s } else { %s[i] = %d } }'%(lo,hi,r.randrange(12),a,expr(r,a),a,r.randrange(50))
def prog(seed):
    r=random.Random(seed)
    body=['let a = (0 to 11).collect()','let b = (0 to 11).collect()']
    for _ in range(r.randrange(2,7)):
        body.append(stmt(r))
        if r.random()<0.25: body.append('out("m=" + a[%d] + "," + b[%d])'%(r.randrange(12),r.randrange(12)))
    body.append('for k of 0 to 11 { out("" + a[k] + " " + b[k]) }')
    return 'unit test.fz\n\nshare class Fz {\nshare run() {\n'+'\n'.join(body)+'\n}\nshare main() {\n run()\n}\n}\n'
def run(f,mode,opt):
    p=subprocess.run(['java','-Xss16m','-Dcoderive.optimize='+opt,'-cp',CP,'cod.Main',f,'--quiet']+mode,capture_output=True,text=True,timeout=60,cwd=d)
    return '\n'.join(l for l in p.stdout.splitlines() if l.startswith('m=') or l[:1].isdigit() or 'ERROR' in l and 'Duration' not in l)
base='/tmp/fz_'+os.path.basename(CP); d=base+'/src/main/test/fz'; os.makedirs(d,exist_ok=True)
bad=[]
for s in range(N):
    open(d+'/Fz.cod','w').write(prog(s))
    ref=run('Fz.cod',['--ast'],'false')
    for name,m,o in (('ast',['--ast'],'true'),('comp',[],'true'),('comp-noopt',[],'false')):
        os.system('find '+base+' -name "*.codc" -delete')
        if run('Fz.cod',m,o)!=ref: bad.append((s,name))
print(len(bad),'mismatches of',N, bad)
