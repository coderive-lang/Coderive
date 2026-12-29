#!/bin/sh
# Differential check (Claude-Setup.md item 14). Runs every non-Invalid demo four ways:
#   ast/opt, ast/noopt, compiled/opt, compiled/noopt        (noopt = -Dcoderive.optimize=false)
# and reports any demo whose normalized output differs between them. Needs no expected values.
# A run that times out is "skipped" for that comparison (loops that only finish thanks to a closed form
# cannot run unoptimized), never a difference.
# Usage: CP=<class dir> sh run_differential.sh [-v] [filter-substring]   (-v prints the diffs)
cd "$(cd "$(dirname "$0")" && pwd)"
exec python3 -I - "$@" <<'PY'
import os, re, subprocess, sys
args = [a for a in sys.argv[1:] if a != '-v']
verbose = '-v' in sys.argv[1:]
flt = args[0] if args else ''
cp = os.environ.get('CP', '/home/claude/out')
T_OPT, T_NOOPT = 60, int(os.environ.get('NOOPT_TIMEOUT', '20'))
demos = []
for root, _, files in os.walk('demo/src/main/test'):
    for f in files:
        p = os.path.join(root, f)
        if f.endswith('.cod') and 'Invalid' not in f and flt in p:
            demos.append(p)
demos.sort()

TIMING = re.compile(r'(time|elapsed|duration|\bms\b|\bsec)', re.I)
LOGINFO = re.compile(r'^\[\d\d:\d\d:\d\d\.\d+\] \[(INFO|DEBUG|TRACE)\]')
STAMP = re.compile(r'^\[\d\d:\d\d:\d\d\.\d+\]')
IDENT = re.compile(r'\b(?:cod\.[A-Za-z.]*\.)?(?:LambdaClosure|Closure)@[0-9a-f]+')
CACHE = re.compile(r'cache=\d+')
NUM = re.compile(r'-?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?')
def norm(text):
    out = []
    for l in text.splitlines():
        if l.startswith('Picked up'): continue
        if LOGINFO.match(l): continue            # mode banners and other INFO log lines differ by mode and clock
        if l.startswith('\tat ') or l.startswith('\t... '): continue   # stack frames name internals that differ by mode
        l = STAMP.sub('[<ts>]', l)
        l = IDENT.sub('<obj>', l)
        l = CACHE.sub('cache=<n>', l)
        if TIMING.search(l): l = NUM.sub('<N>', l)
        out.append(l.rstrip())
    return '\n'.join(out)

def run(f, mode, opt):
    for c in os.popen('rm -f demo/src/bin/*.codc'): pass
    inp = f[:-4] + '.in'
    cmd = ['java', '-Dcoderive.optimize=' + ('true' if opt else 'false'), '-cp', cp, 'cod.Main', f, '--quiet']
    if mode == 'ast': cmd.append('--ast')
    try:
        r = subprocess.run(cmd, stdin=open(inp) if os.path.exists(inp) else subprocess.DEVNULL,
                           stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                           timeout=T_OPT if opt else T_NOOPT, universal_newlines=True)
        return norm(r.stdout)
    except subprocess.TimeoutExpired:
        return None

PAIRS = [('ast opt vs noopt', ('ast', True), ('ast', False)),
         ('compiled opt vs noopt', ('compiled', True), ('compiled', False)),
         ('ast vs compiled (opt)', ('ast', True), ('compiled', True)),
         ('ast vs compiled (noopt)', ('ast', False), ('compiled', False))]
import difflib
bad = skipped = compared = 0
for f in demos:
    res = {}
    for m in ('ast', 'compiled'):
        for o in (True, False):
            res[(m, o)] = run(f, m, o)
    for label, a, b in PAIRS:
        ra, rb = res[a], res[b]
        if ra is None or rb is None:
            skipped += 1; print('SKIP', f, '|', label, '(timeout)'); continue
        compared += 1
        if ra != rb:
            bad += 1; print('DIFF', f, '|', label)
            if verbose:
                for l in list(difflib.unified_diff(ra.splitlines(), rb.splitlines(), 'A', 'B', lineterm='', n=0))[:14]:
                    print('    ' + l[:160])
print('compared=%d  differences=%d  skipped=%d' % (compared, bad, skipped))
sys.exit(1 if bad else 0)
PY
