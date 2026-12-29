# Loop fuzzer findings

## Status (22 Dec 2026): the bugs below are fixed
Regression demo: `Coderive/demo/src/main/test/fuzzfound/FuzzFound.cod`.

1. Compiled: a comparison chain evaluated only its first operand, so nested `if`s ran when they should not.
2. Optimizer: a sum in an `else` beside an array write was lost.
3. Optimizer: reading `a[i-2]` after an earlier loop on the same array gave 0.
4. Optimizer: a later loop did not override an earlier one.
5. Optimizer: a false condition stored 0 (compiled) or a temporary's value (AST).
6. Optimizer: a second write to an element in the same iteration was ignored.
7. AST: `5 to 5 by -1` ran zero times.

Cost of fixes 3 and 4: a second loop over an already written array now runs as a plain loop.

## Running the fuzzer
From the folder that holds `Coderive/` and `tools/`:

    mkdir -p /tmp/codclasses
    java -m jdk.compiler/com.sun.tools.javac.Main -nowarn -d /tmp/codclasses $(find Coderive/app/src/main/java -name "*.java")
    CP=/tmp/codclasses python3 tools/fuzz_loops.py

## Not covered by the fuzzer
Object fields, method calls, `break`/`skip`, fractions, multi-dimensional arrays and huge ranges.
