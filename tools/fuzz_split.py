#!/usr/bin/env python3
"""Random guarded-sum loops: optimizer on vs off, AST vs compiled.

Usage: CP=<class dir> python3 fuzz_split.py [count] [first_seed]
"""
import os, random, shutil, subprocess, sys, tempfile

CP = os.environ.get('CP', '/home/claude/out')
PER_PROGRAM = 12


def term(r, it):
    return r.choice([it, '1', 'k', '%s * %s' % (it, it), '3 * %s - 2' % it, '%s * %s * %s - k' % (it, it, it)])


def cond(r, it):
    if r.random() < 0.5:
        m = r.randint(1, 7)
        return '%s %% %d %s %d' % (it, m, r.choice(['==', '!=']), r.randrange(m))
    op = r.choice(['==', '!=', '<', '<=', '>', '>='])
    rhs = r.choice([str(r.randint(0, 40)), 'k', 'edge', '0 - 7'])
    if r.random() < 0.25:
        return '%s %s %s' % (rhs, op, it)
    return '%s %s %s' % (it, op, rhs)


def stmts(r, depth, pad):
    out = []
    for _ in range(r.choice([1, 1, 2, 3])):
        if depth < 2 and r.random() < 0.5:
            out.append('%sif %s {' % (pad, cond(r, 'i')))
            out += stmts(r, depth + 1, pad + '    ')
            x = r.random()
            if x < 0.25:
                out.append('%s} else if %s {' % (pad, cond(r, 'i')))
                out += stmts(r, depth + 1, pad + '    ')
                out.append('%s} else {' % pad)
                out += stmts(r, depth + 1, pad + '    ')
            elif x < 0.55:
                out.append('%s} else {' % pad)
                out += stmts(r, depth + 1, pad + '    ')
            out.append('%s}' % pad)
        else:
            s = r.choice(['s', 't', 'u'])
            out.append('%s%s = %s %s %s' % (pad, s, s, r.choice(['+', '+', '-']), term(r, 'i')))
    return out


def program(seed):
    lines = ['unit test.x', '', 'share class F {', '    share main() {']
    for n in range(PER_PROGRAM):
        r = random.Random(seed * 1000 + n)
        a, b = r.randint(-60, 60), r.randint(-60, 60)
        step = r.choice(['', '', ' by 1', ' by 2', ' by 3', ' by 5', ' by -1', ' by -4', ' by 7'])
        if step:
            a, b = sorted((a, b), reverse=step.startswith(' by -'))
        ind = '        '
        kind = r.random()
        lines.append('%sif true {' % ind)
        pad = ind + '    '
        lines += [pad + 'let k = %d' % r.randint(-5, 9), pad + 'let edge = %d' % r.randint(-20, 20),
                  pad + 'let s = %d' % r.randint(0, 5), pad + 'let t = 0', pad + 'let u = 1']
        if kind < 0.3:
            lines.append(pad + 'let i = 999')
        lines.append(pad + 'for i of %d to %d%s {' % (a, b, step))
        lines += stmts(r, 0, pad + '    ')
        lines.append(pad + '}')
        tail = ' + " i=" + i' if kind < 0.3 else ''
        lines.append(pad + 'out("%d: " + s + " " + t + " " + u%s)' % (n, tail))
        lines.append(ind + '}')
    lines += ['    }', '}', '']
    return '\n'.join(lines)


def run(root, mode, opt, extra=()):
    shutil.rmtree(os.path.join(root, 'src', 'bin'), ignore_errors=True)
    cmd = ['java', '-Dcoderive.optimize=%s' % opt, '-cp', CP, 'cod.Main', 'src/main/test/x/F.cod', '--quiet']
    cmd += mode + list(extra)
    p = subprocess.run(cmd, cwd=root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                       universal_newlines=True, timeout=120)
    return p.stdout


def results(text):
    return [l for l in text.splitlines() if l[:1].isdigit() and ': ' in l or 'ERROR' in l.replace('[ERROR]', 'ERROR')]


def main():
    count = int(sys.argv[1]) if len(sys.argv) > 1 else 40
    first = int(sys.argv[2]) if len(sys.argv) > 2 else 1
    root = tempfile.mkdtemp()
    os.makedirs(os.path.join(root, 'src', 'main', 'test', 'x'))
    bad = loops = reduced = 0
    for seed in range(first, first + count):
        with open(os.path.join(root, 'src', 'main', 'test', 'x', 'F.cod'), 'w') as f:
            f.write(program(seed))
        ref = results(run(root, ['--ast'], 'false'))
        got = {'ast-opt': run(root, ['--ast'], 'true', ['--explain']),
               'compiled-noopt': run(root, [], 'false'),
               'compiled-opt': run(root, [], 'true')}
        for line in got['ast-opt'].splitlines():
            if 'F.cod:' in line:
                loops += 1
                reduced += 'REDUCED' in line
        for name, text in got.items():
            res = [l for l in results(text) if 'F.cod' not in l]
            if res != ref or len(ref) < PER_PROGRAM:
                bad += 1
                diff = [x for x in zip(ref, res) if x[0] != x[1]][:2]
                print('MISMATCH seed=%d %s %s' % (seed, name, diff or (ref[-2:], res[-2:])))
    print('programs=%d mismatches=%d; AST reduced %d of %d loops' % (count, bad, reduced, loops))
    sys.exit(1 if bad else 0)


if __name__ == '__main__':
    main()
