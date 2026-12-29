#!/usr/bin/env python3
"""Random loop fuzzer: optimizer on vs off, AST vs compiled.

The reference is AST mode with the optimizer off. Every program has small sizes and prints every
array element and scalar, including after later writes. Failures are shrunk and saved.

Usage: CP=<class dir> python3 fuzz_loops.py [--count N] [--seed S] [--out DIR] [--seconds T]
Replay one seed:  python3 fuzz_loops.py --seed 123 --count 1   (same flags as the original run)
"""
import argparse, os, random, re, shutil, subprocess, sys, tempfile, time

CP = os.environ.get('CP', '/home/claude/out')
CONFIGS = [('ast-noopt', True, False), ('ast-opt', True, True),
           ('compiled-noopt', False, False), ('compiled-opt', False, True)]

# A program is a list of nodes: str (a line) or (header, body) or (header, body, else_body).

class Gen:
    def __init__(self, seed, flat_if=False):
        self.flat_if = flat_if
        self.r = random.Random(seed)
        self.n = self.r.randint(6, 14)            # arrays have indices 0..n
        self.arrays = ['a', 'b', 'c'][:self.r.randint(1, 3)]
        self.scalars = ['s', 't']
        self.tmp = 0

    def atom(self, it, lo, hi, depth, temps):
        r = self.r
        k = r.randrange(8)
        if k == 0: return str(r.randint(-4, 9))
        if k == 1 and it: return it
        if k == 2: return 'k'
        if k in (3, 4, 5) and it:
            offs = [o for o in (-2, -1, 0, 0, 0, 1, 2) if lo + o >= 0 and hi + o <= self.n]
            if offs:
                o = r.choice(offs)
                idx = it if o == 0 else '%s %s %d' % (it, '+' if o > 0 else '-', abs(o))
                return '%s[%s]' % (r.choice(self.arrays), idx)
        if k == 6 and temps: return r.choice(temps)
        if k == 7 and it: return it
        return str(r.randint(0, 5))

    def expr(self, it, lo, hi, depth=0, temps=()):
        r = self.r
        if depth >= 2 or r.random() < 0.45:
            return self.atom(it, lo, hi, depth, list(temps))
        op = r.choice(['+', '+', '-', '*', '%'])
        left = self.expr(it, lo, hi, depth + 1, temps)
        if op == '%':
            return '(%s) %% %d' % (left, r.randint(2, 7))
        right = str(r.randint(-3, 4)) if op == '*' else self.expr(it, lo, hi, depth + 1, temps)
        return '(%s %s %s)' % (left, op, right)

    def cond(self, it, lo, hi, temps):
        r = self.r
        k = r.randrange(4)
        if k == 0: return '%s %% %d == %d' % (it, r.randint(2, 4), r.randint(0, 1))
        if k == 1: return '%s %s %d' % (it, r.choice(['<', '>', '<=', '>=', '==', '!=']), r.randint(0, self.n))
        return '%s %s %s' % (self.atom(it, lo, hi, 0, list(temps)), r.choice(['<', '>', '==']),
                             self.atom(it, lo, hi, 0, list(temps)))

    def range_(self):
        r = self.r
        lo, hi = sorted((r.randint(0, self.n), r.randint(0, self.n)))
        if r.random() < 0.5: lo, hi = r.randint(0, 2), self.n - r.randint(0, 2)
        step = r.choice([None, None, None, 1, 2, 3])
        down = r.random() < 0.25
        a, b = (hi, lo) if down else (lo, hi)
        text = '%d to %d' % (a, b)
        if step: text += ' by %d' % (-step if down else step)
        return text, lo, hi

    def body(self, it, lo, hi, depth, temps):
        r = self.r
        out = []
        temps = list(temps)
        for _ in range(r.choice([1, 1, 1, 2, 2, 3])):
            k = r.randrange(10)
            if k < 4:
                out.append('%s[%s] = %s' % (r.choice(self.arrays), it, self.expr(it, lo, hi, 0, temps)))
            elif k < 6:
                s = r.choice(self.scalars)
                # polynomial accumulators are what the closed forms target
                term = r.choice([it, '%s * %s' % (it, it), '%s * %s * %s' % (it, it, it), '3 * %s - 2' % it,
                                 'k', '1', self.expr(it, lo, hi, 0, temps)])
                out.append('%s = %s %s %s' % (s, s, r.choice(['+', '+', '-']), term))
            elif k < 7:
                self.tmp += 1
                name = 'v%d' % self.tmp
                out.append('let %s = %s' % (name, self.expr(it, lo, hi, 0, temps)))
                temps.append(name)
            elif k < 9 and depth < (1 if self.flat_if else 2):
                c = self.cond(it, lo, hi, temps)
                then = self.body(it, lo, hi, depth + 1, temps)
                if r.random() < 0.5:
                    out.append(('if %s' % c, then, self.body(it, lo, hi, depth + 1, temps)))
                else:
                    out.append(('if %s' % c, then))
            elif depth < 1:
                self.tmp += 1
                j = 'j%d' % self.tmp
                jl, jh = r.randint(0, 2), r.randint(2, 5)
                s = r.choice(self.scalars)
                term = r.choice([j, '%s * %s' % (it, j), '%s + %s' % (it, j), '%s * %s' % (j, j)])
                out.append(('for %s of %d to %d' % (j, jl, jh), ['%s = %s + %s' % (s, s, term)]))
            else:
                out.append('%s = %s + %s' % ((r.choice(self.scalars),) * 2 + (it,)))
        return out

    def program(self):
        r = self.r
        p = ['let k = %d' % r.randint(-3, 6)]
        for a in self.arrays:
            p.append('let %s = (0 to %d).collect()' % (a, self.n))
        for s in self.scalars:
            p.append('let %s = %d' % (s, r.randint(0, 5)))
        for _ in range(r.randint(1, 4)):
            text, lo, hi = self.range_()
            p.append(('for i of %s' % text, self.body('i', lo, hi, 0, [])))
            # later writes and partial reads between loops: stale lazy formulas show up here
            x = r.random()
            if x < 0.25:
                p.append('%s[%d] = %d' % (r.choice(self.arrays), r.randint(0, self.n), r.randint(50, 99)))
            elif x < 0.35:
                p.append('k = %d' % r.randint(7, 12))
            if r.random() < 0.3:
                p.append('out("mid " + %s[%d])' % (r.choice(self.arrays), r.randint(0, self.n)))
        for a in self.arrays:
            p.append(('for z of 0 to %d' % self.n, ['out("%s " + z + " " + %s[z])' % (a, a)]))
        for s in self.scalars:
            p.append('out("%s " + %s)' % (s, s))
        return p


def render(nodes, ind=1):
    lines = []
    pad = '    ' * ind
    for n in nodes:
        if isinstance(n, str):
            lines.append(pad + n)
        else:
            lines.append(pad + n[0] + ' {')
            lines += render(n[1], ind + 1)
            if len(n) == 3:
                lines.append(pad + '} else {')
                lines += render(n[2], ind + 1)
            lines.append(pad + '}')
    return lines


def source(prog):
    return 'unit test.fz\n\nshare class Fz {\n\nshare main() {\n%s\n}\n\n}\n' % '\n'.join(render(prog))


class Runner:
    def __init__(self):
        self.root = tempfile.mkdtemp(prefix='codfuzz')
        os.makedirs(self.root + '/src/main/test/fz')
        os.makedirs(self.root + '/src/bin')
        self.file = 'src/main/test/fz/Fz.cod'

    def run(self, src, ast, opt):
        for f in os.listdir(self.root + '/src/bin'):
            os.remove(self.root + '/src/bin/' + f)
        with open(self.root + '/' + self.file, 'w') as fh:
            fh.write(src)
        cmd = ['java', '-XX:TieredStopAtLevel=1', '-Dcoderive.optimize=%s' % str(opt).lower(),
               '-cp', CP, 'cod.Main', self.file, '--quiet'] + (['--ast'] if ast else [])
        try:
            p = subprocess.run(cmd, cwd=self.root, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, timeout=15, universal_newlines=True)
        except subprocess.TimeoutExpired:
            return ('timeout', [])
        lines, status = [], 'ok'
        for l in p.stdout.splitlines():
            if re.match(r'(mid|[abcst]) ', l):
                lines.append(l)
            elif '[ERROR]' in l or 'Exception in thread' in l or 'Syntax Error' in l or 'Parse error' in l:
                status = 'error'
                lines.append(re.sub(r'^\[[\d:.]+\] ', '', l)[:120])
        return (status, lines)

    def check(self, prog, only=None):
        """Returns (reference, {config: result}) for configs that differ from the reference."""
        src = source(prog)
        ref = self.run(src, True, False)
        if ref[0] != 'ok':
            return ref, {}          # the plain loop itself fails: counted separately, not compared
        bad = {}
        for name, ast, opt in CONFIGS[1:]:
            if only and name not in only:
                continue
            res = self.run(src, ast, opt)
            if res != ref:
                bad[name] = res
        return ref, bad


def variants(nodes):
    """Smaller programs: drop a node, unwrap a block, or shrink inside it."""
    for i, n in enumerate(nodes):
        yield nodes[:i] + nodes[i + 1:]
        if isinstance(n, str):
            continue
        for part in range(1, len(n)):
            if n[0].startswith('if'):
                yield nodes[:i] + list(n[part]) + nodes[i + 1:]
            for v in variants(n[part]):
                if not v:
                    continue          # empty blocks can trade one bug for another
                yield nodes[:i] + [n[:part] + (v,) + n[part + 1:]] + nodes[i + 1:]
        if len(n) == 3:
            yield nodes[:i] + [(n[0], n[1])] + nodes[i + 1:]


def declared_ok(prog):
    """False when shrinking removed the declaration of a name that is still used."""
    code = re.sub(r'"[^"]*"', '""', source(prog))
    have = set(re.findall(r'\blet (\w+)', code))
    return all(n in have for n in re.findall(r'\b([abcstk]|v\d+)\b', code))


def shrink(runner, prog, configs, limit=250):
    tries, changed = 0, True
    while changed and tries < limit:
        changed = False
        for v in variants(prog):
            if not declared_ok(v):
                continue
            tries += 1
            _, bad = runner.check(v, configs)
            if set(bad) == set(configs):
                prog, changed = v, True
                break
            if tries >= limit:
                break
    return prog


def first_diff(ref, res):
    for x, y in zip(ref[1], res[1]):
        if x != y:
            return 'expected "%s", got "%s"' % (x, y)
    if res[0] != 'ok':
        return '%s: %s' % (res[0], res[1][-1:] or '')
    return 'output length %d vs %d' % (len(ref[1]), len(res[1]))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--count', type=int, default=100)
    ap.add_argument('--seed', type=int, default=1)
    ap.add_argument('--seconds', type=int, default=280)
    ap.add_argument('--flat-if', action='store_true', help='no if inside if (avoids a known compiled bug)')
    ap.add_argument('--no-shrink', action='store_true', help='count failures quickly')
    ap.add_argument('--out', default='fuzz_failures')
    args = ap.parse_args()
    runner, start = Runner(), time.time()
    done = fails = refbad = 0
    tally = {}
    os.makedirs(args.out, exist_ok=True)
    for seed in range(args.seed, args.seed + args.count):
        if time.time() - start > args.seconds:
            break
        prog = Gen(seed, args.flat_if).program()
        ref, bad = runner.check(prog)
        done += 1
        if ref[0] != 'ok':
            refbad += 1
            if refbad <= 3:
                print('REFERENCE', ref[0], 'seed', seed, ref[1][-2:])
            continue
        if not bad:
            continue
        fails += 1
        for c in bad:
            tally[c] = tally.get(c, 0) + 1
        configs = sorted(bad)
        small = prog if args.no_shrink else shrink(runner, prog, configs)
        ref2, bad2 = runner.check(small, configs)
        msg = '; '.join('%s %s' % (c, first_diff(ref2, bad2[c])) for c in sorted(bad2))
        with open('%s/seed%d.cod' % (args.out, seed), 'w') as fh:
            fh.write(source(small) + '\n// seed %d\n// %s\n' % (seed, msg.replace('\n', ' ')))
        print('FAIL seed %d [%s] %s' % (seed, ','.join(configs), msg[:200]), flush=True)
    shutil.rmtree(runner.root)
    for name, count in sorted(tally.items()):
        print('  %-15s differs in %d' % (name, count))
    print('programs=%d failures=%d reference_errors=%d next_seed=%d' % (done, fails, refbad, args.seed + done))
    sys.exit(1 if fails else 0)


if __name__ == '__main__':
    main()
