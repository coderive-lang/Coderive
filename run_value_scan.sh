#!/bin/sh
# Scans every non-Invalid demo in AST and compiled mode for FAIL lines and "x=.. expected=.." mismatches.
cd "$(cd "$(dirname "$0")" && pwd)"
for m in --ast ""; do
  echo "### mode '$m'"
  for f in $(find demo/src/main/test -name "*.cod" | sort); do
    case $f in *Invalid*) continue;; esac
    rm -f demo/src/bin/*.codc
    timeout 60 java -cp ${CP:-/home/claude/out} cod.Main $f --quiet $m 2>&1 | python3 -c "
import sys,re
n='$f'
for l in sys.stdin:
    l=l.rstrip()
    if l.startswith('FAIL'): print(n,'|',l[:100])
    mm=re.search(r'=(\S+) expected=(\S+)\$',l)
    if mm and mm.group(1)!=mm.group(2): print(n,'|',l[:100])
"
  done
done
