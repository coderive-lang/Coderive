#!/bin/sh
# Runs every demo. A demo's stdin comes from <n>.in beside it when present.
# Usage: run_demos.sh [--ast]
# Classes: OK, PARSE, RUNTIME, FAIL (a check printed "FAIL <label>"), TIMEOUT.
MODE="$1"
CP="${CP:-$(pwd)/out}"
cd "$(dirname "$0")"
for f in $(find demo/src/main/test -name "*.cod" | sort); do
  rm -f demo/src/bin/*.codc   # cache is project-wide, not per entry file: never reuse it across demos
  in="${f%.cod}.in"
  [ -f "$in" ] || in=/dev/null
  out=$(timeout 60 java -cp "$CP" cod.Main "$f" --quiet $MODE < "$in" 2>&1); rc=$?
  if [ $rc -eq 124 ]; then cat=TIMEOUT
  elif echo "$out" | grep -q "Parse error\|Syntax Error"; then cat=PARSE
  elif echo "$out" | grep -q "\[ERROR\]\|Exception in thread"; then cat=RUNTIME
  elif echo "$out" | grep -q "^FAIL "; then cat=FAIL
  else cat=OK; fi
  echo "$cat $f"
done
