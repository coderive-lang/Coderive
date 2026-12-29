## Unified index node
- `IndexAccess` now holds `List<Expr> indices` for every form (one index, one range, several of
  either). `MultiRangeIndex` is deleted. `RangeIndex` remains as one `start to end by step` entry.
- Meaning of commas is unchanged: a list starting with a range is multi-range; otherwise the indices
  apply in sequence.
- Parser: one path builds the list. Evaluation: `ArrayHandler.evaluateIndex`; compiled: `emitIndex`.
- AST codec VERSION 2 -> 3, marker for MultiRangeIndex removed. Old cached ASTs are rejected.
- Fixed: several ranges on a string (`s[0 to 1, 4 to 5]`) gave null compiled and threw in AST mode.
  Both now concatenate the slices.
- Behavior change: a trailing comma after one range (`a[0 to 1,]`) is now a plain single range.
- Checked: demos in both modes give the same per-file class as before (69 OK, 22 PARSE, 9 RUNTIME;
  the failures predate this change), plus a temporary indexing script. Codec round trip not tested.

## Loop-to-formula reduction (polynomial sums)
- New `cod.pattern.PolynomialSumPattern`: `s = s + P(i)` where P is any polynomial in the loop variable
  (`+ - *`, parentheses, unary minus, literals, loop-invariant names, degree up to 12). The additive
  chain is flattened, so `s = s + 3*i*i - 4*i + k - 1` and `s = s - i` both match. Nests of loops whose
  inner bounds are loop-invariant (rectangular) match too, to any depth.
- New `cod.vm.formula.PolynomialSum`: samples the term at degree+1 points and sums the progression
  exactly with Newton forward differences in BigInteger. Returns null (loop runs normally) for
  non-integer values, descending or empty ranges, or step <= 0.
- AST: `LoopHandler.tryPolynomialSum` runs before everything else in `executeForLoop`.
- Compiled: new opcode `FSUM` (flag = degree, dest = "applied" flag). The compiler emits FSUM, then
  `BRANCH_IF applied -> done`, then the ordinary loop, so a loop that cannot be reduced at run time
  behaves exactly as before. Nested sums compile the outer term as a lambda that contains the inner
  reduction. The pattern is checked before the side-effect gate (which treats any nested loop as one).
- Before: compiled mode never reduced scalar sums (generateAccumulationFormulaBytecode was a stub).
  3M iterations of `s = s + i*i`: ~7000 ms compiled, ~1000 ms AST. Now ~1 ms in both; 1e12 iterations
  and 1e6 x 1e6 nests are instant.

## Double-execution bug (AST, also hit compiled mode through library calls)
- `PatternHandler.applyPatterns` "falling back to normal execution" paths ran the loop and returned its
  null result, so `LoopHandler.executeForLoop` ran the loop a second time. Scalar sums, multi-variable
  recurrences, nested sums and recurrences like Fibonacci all gave wrong answers in AST mode, and
  compiled mode hit it whenever a method of another class was called (those run through the AST
  interpreter). Visible fallout: `Math.fibonacci(10)` printed 4181, `Math.binomial(5,2)` printed 100,
  BMark's checksum was wrong in both modes. The fallbacks now throw "not applicable" and the caller
  runs the loop once.
- The late `executeAccumulation` branch in `tryOptimizedExecution` is limited to FSUM; its NSUM and VEC
  results were wrong (it was effectively dead code before). Nested sums and recurrences run normally.
- Demo: `demo/src/main/test/polyreduction/PolyReduction.cod` (30 checks, both modes), including
  fallbacks (text, fractional, empty-start, two-statement bodies, triangular nests) and regressions for
  the double-execution bug.

## Open finding (not fixed)
- Compiled mode: `for i of 5 to 1 { ... }` with no explicit step still counts down; AST treats it as
  empty (see "Json range and escape fixes"). FSUM leaves such ranges to the loop, so this is unchanged.


## Config change
- Added cod.config.CoderiveConfig. ProjectOverview and four tests read storage.root / project.root /
  test.output from -D, environment, or coderive.properties instead of hardcoded /storage/emulated paths.
- Added coderive.properties.example; coderive.properties is git-ignored.

## Json range and escape fixes
- LoopHandler: a range with start > end and no explicit step is empty (was: counted down once).
- Text escapes \b and \f decoded in StringLexer, ExpressionParser, Interpreter and Compiler.
- Json.hex4 uses exact division; the Json demo passes all checks in AST mode.

## Local lambda calls
- Interpreter: `name(...)` with no method of that name calls the lambda held by the local `name`.
  Lambda demo passes in AST mode.

## Compiled lambda work (partial)
- Executor: name(...) falls back to a local holding a Function value.
- LambdaHandler: compiled Function callbacks run via bytecodeInvoker (set in Executor.setAstBridge).
- Compiler: lambdas with implicit placeholder params ($item) get those params.
- Still wrong in compiled mode: $item values, curried lambdas, reduce with init 0.

## Compiled lambdas, alternatives syntax, bool literals
- Compiled lambda values are cod.bytecode.Closure (function + captured frame). Lambda demos match AST.
- Lexer: `|"` after a value is the PIPE operator, not multiline text (StringLexer.isMultilineTextStart).
- Parser: `x == a|b|c` is any-of, `x != a|b|c` is none-of (BooleanChain). New demo: test/alternatives.
- Compiled bool literals are EQ of two immediates, so they are bool-typed (`out(true)` prints true).
- Open: comparison results still print 1/0 in compiled mode.

## std uses alternatives syntax
- std/json/Json.cod: same-subject any[x == a, x == b, ...] chains rewritten as x == a|b|...
  (hex digit tests, escape letters, whitespace). Json demo still passes in both modes.

## `is` is for types only
- Parser: a value (literal other than none, or a union of them) on the right of `is` is error R008.
  Type keywords (int, text, ...) and `none` stay valid. Invalid demo: test/isvalueinvalid.

## Language spec (draft)
- docs/language-spec.md: lexical structure, types, `is`/`==` split, alternatives, ranges, lambdas,
  declarations, library, error table, conformance. Each rule carries a status for AST and VM.

## Compiled-mode correctness (bools, is, none, double argument compile)
- Call arguments were compiled twice for global and targeted calls (side effects ran twice).
- BooleanChain (any/all) yields bool-typed values.
- `is` lowers to a run-time test (vm/types/IsTest.java); `none` is a literal-table entry.
- Comparisons with none: only none equals none; ordering raises an error.

## Static library calls in compiled mode
- VMEntry.run: compiled runs initialize the import resolver from the program's unit (was AST-only).
- Executor TCALL: method calls on object values go through Interpreter.invokeObjectMethod.
- Compiled Json, Math, SciMath and Import demos now run with no errors; suite 45 OK in compiled mode.

## Log family cleanup and accuracy fix (to-do item 8, plus a new bug found)
- Removed the non-standard `log1` alias from Math and Core (no callers existed).
- Math keeps its sqrt/cbrt/log wrappers on purpose: they are the public facade (`Math.sqrt`)
  over the implementations in Core, so they are not duplicates to delete.
- Fixed Core.log: it was wrong for x beyond about e (Math.log(1000) returned 979, so
  Math.log10(1000) returned 425.17). Newton's method now runs on a range-reduced argument in
  [1/e, e], where the Taylor exp is accurate. Results now match known values to about 1e-16.
- New regression demo test/math/LogAccuracy.cod: 8 tolerance checks. It fails on the old
  code and passes on the new code.
- AST suite: unchanged (47 OK, 3 PARSE, 10 RUNTIME). MathStandardLibraryComprehensive now
  prints log10(1000) = 3.
- Still open: Core.exp (20-term Taylor) loses accuracy near |x| = 5 (log(exp(5)) is off by
  about 4e-5). Fix by range-reducing exp the same way.

## Core.exp range reduction (closes the open item from the log fix)
- Core.exp halves x until |x| <= 0.5, runs the 20-term Taylor series, then squares the result
  back up. Before, the series was run on the raw argument and lost accuracy near |x| = 5
  (log(exp(5)) was off by about 4e-5). Now exp(5), exp(-10), and log(exp(5)) match known values
  to 1e-9 relative.
- New regression demo test/math/ExpAccuracy.cod (fails on the old exp, passes on the new).
- Language note: `||` is not an operator (it parses as a pipe). Use `any[a, b]` for OR.
- run_demos.sh now classifies a demo that prints "FAIL <label>" as FAIL. Before, check-style
  demos that failed were reported as OK, because the runner only looked for [ERROR] and
  exceptions.
- AST suite: 49 OK, 3 PARSE, 10 RUNTIME (the 2 new demos are OK; no existing demo changed).
- Compiled suite: the status set is identical with the old and new Math.cod (50 OK, 3 PARSE,
  9 RUNTIME). Both new accuracy demos pass in compiled mode.

## Small items
- Duplicate methods: confirmed rejected in both modes (ERROR D004). Added negative demo
  test/duplicatemethodinvalid/DuplicateMethodInvalid.cod.
- log1p / expm1 precision: not a problem. Arithmetic is exact rational, so tiny inputs keep
  full precision in both functions (the earlier note was wrong). Added tiny-input regression
  checks to LogAccuracy and ExpAccuracy; these guard against regressions but the old code
  already passed them.
- Unresolved names in compiled mode: still open. The compiler has no scope model, and static
  imports are resolved at run time, so a compile-time check needs that design first. Known
  repro: `out(undefinedThing + 1)` prints 1 in compiled mode and errors in AST mode.
- AST suite: 49 OK, 4 PARSE (includes the duplicate-method negative demo), 10 RUNTIME.

## Unresolved names in compiled mode (closes to-do item 13)
- Compiler records each bare identifier read and every name the type declares (parameters,
  locals, loop and lambda variables, fields, tuple and multi-target declarations). Reads with no
  declaration are stored on the artifact as unresolvedNames. Loop and conditional bodies are
  walked directly, since pattern-optimized loops compile without visiting their declarations.
- Artifact codec: unresolvedNames is written after sourceHash. VERSION is now 2, so older cached
  artifacts are rejected and recompiled (the rejection is logged at ERROR level).
- VMEntry.runCompiled checks each unresolved name with ImportResolver.findField, the same lookup
  AST mode uses, and raises "Undefined variable" before running. Works for cached artifacts too.
- Known limit: the check is per type, so a name declared anywhere in the type counts as declared
  everywhere in it. Out-of-scope use inside the same type is not caught.
- Repro demo test/unresolvedinvalid/UnresolvedNameInvalid.cod now fails in both modes.
- Compiled suite: 50 OK, 4 PARSE, 10 RUNTIME (matches baseline, plus the two new negative demos).
  AST suite: 49 OK, 4 PARSE, 11 RUNTIME (plus the unresolved negative demo).
- Java 7 scan of changed files (Compiler, ArtifactCodec, Artifact, VMEntry): clean.

## Unsafe code (AST)
- Interpreter: safe(obj.method(...)) now finds the method on the receiver object. Before, the check
  used the static/import lookup only, so `box.unbox` was reported as missing. The receiver lookup
  is one helper (receiverObjectOf / resolveInvokedMethod), shared by the call and the safe() check.
- Narrowing: values bound to sized integer or float types are converted at local declarations,
  fields, and method parameters (normalizeForDeclaredType). `let a: i8 = 260` gives 4. Before,
  only constructor parameters were converted.
- docs/language-spec.md: new section 7a (unsafe). Specifies declarations, narrowing, the safe()
  boundary, and marks pointers (7a.4) and the borrow checker (7a.5) as open.
- AST suite: 50 OK (UnsafeSafeCommit now passes), 4 PARSE, 10 RUNTIME. Remaining unsafe RUNTIME:
  UnsafePointerBasics (pointer model unspecified), BorrowCheckerUnsafe (borrow rules unspecified).
- Compiled mode: safe() is not implemented, so unsafe code cannot run compiled yet.
- Open question (not an unsafe issue): fields are not readable from outside their class
  (`box.value` fails in safe classes too). The spec does not say whether that is intended.

## Spec 1.4, 2.4 (2.3 pending a decision)
- 1.4 unknown escapes: the lexer rejects any backslash sequence outside the escape table with
  ParseError X010 (both string decoders). Previously it kept the letter. Verified:
  `"bad \q"` reports `Unknown escape \q`.
- 2.4 none: arithmetic (+ - * / %, unary -), ordering, and concatenation with text are runtime errors
  in both modes, each naming the operation. Fixes:
  - VM: the none literal converted to 0 in arithmetic. It is now an error.
  - VM: `none == ""` was an error in compiled mode (none was converted to Java null, then printed).
    none is now a NoneValue, and none-equality is decided before text or number conversion.
  - AST: `none < 1` reported an output error. It is now an ordering error.
- New demos: test/none/NoneEquality (checks), test/unknownescapeinvalid, test/noneconcatinvalid,
  test/nonearithmeticinvalid.
- Suites: AST 51 OK, 5 PARSE, 12 RUNTIME. Compiled 51 OK, 5 PARSE, 12 RUNTIME. Only the new demos
  differ from the previous run.
- 2.3 `is none` narrowing: not implemented. Design in docs/static-types.md, awaiting decisions.

## Static checking design (draft, no code)
- docs/static-types.md: design for the static pass behind `is none` narrowing (spec 2.3).
  Gradual: the checker rejects only what it can prove. Five open decisions are listed there
  (strictness for unnarrowed `x + 1`, assignment in branches, compound conditions, scope of
  declared-type checks, error prefix N). No code changed for this item.

## Docs: decisions and setup to-do
- docs/static-types.md: recorded decisions (full rejection of declared-type mismatches; `any`/`all`
  instead of `or`). Open questions reworded with options, pros, and cons.
- Claude-Setup.md section 7 rewritten to match the current state. Order: static checker, then
  constructors in compiled mode.

## Static checker decisions
- Strict: unnarrowed `x + 1` with `x: int|none` is a compile error.
- Assignment to `x` inside an `if x is none` branch is a compile error (the default pattern
  `if x is none { x = 0 }` is rejected by design).
- Open: whether `any[...]` and `all[...]` conditions narrow (working default: no).

## Checkpoint layout
- The checkpoint zip now mirrors the uploaded project under a `Coderive/` root. It includes
  `out/` (compiled classes). It excludes `Executor.bak`, `GR.bak`, and the generated
  `demo/src/bin/project.codc`. The earlier `cod/` nesting is removed.
- Finding (compiled mode): `ConstantReassignmentInvalid` and `TypeAliasNotConstantInvalid` run as OK
  in compiled mode, so the compiler does not reject those programs. Open.

## Static checker, first version (to-do item 1)
- New cod.compiler.semantic.StaticChecker, called once from Main.executeInterpretation before any index,
  compile or run, so it covers both modes. It is gradual: unknown types are accepted everywhere.
- Codes (ErrorLogger N-series): N001 declared-type mismatch (declarations and assignments; fully, per the
  decision), N002 a name that may be none used in arithmetic, ordering or concatenation (strict, per the
  decision), N004 else branch of `x is none` where x can only be none, N005 assignment to x inside the
  `x is none` branch (per decision B).
- Flow typing: current type per name, narrowing for `if x is none` (statement and expression form), early
  exit (`~>`, break, skip) narrows after the if, branch results are joined, names assigned in a loop are
  reset to their declared type on entry and exit. Same-class single-slot method calls give their slot type.
- Limits kept on purpose: literal `none` operands stay a runtime error (spec 2.4 demos still test it);
  lambda bodies and imported classes are not checked; fields are never narrowed; `any`/`all` do not narrow.
- Validation: the whole std library and every demo were run through the checker: only the intentional
  negative demos are flagged, and no internal failures. 13 new demos in test/staticcheck.
- Suites (both modes): 53 OK, 16 PARSE, 12 RUNTIME. Only the new demos differ from the previous run.
- run_demos.sh: resolves its folder from its own location, and removes the project-wide compiled cache
  before every demo (a stale cache from a neighbouring demo made three multiarray demos run the wrong
  program, which showed as 3 false RUNTIME results in compiled mode).
- Spec 2.3 and the section 7 error table updated; static-types.md records what is implemented and the limits.
- Java 7 scan of StaticChecker, ErrorLogger, Main: clean.

## Constructors in compiled mode (to-do item 2)
- New opcode `NEW` (Instruction, CTRL group, 12): class-name id, packed argument list, optional
  comma-joined argument names. Compiler.visit(ConstructorCall) emits it (was a CALL to a function
  named after the class, which failed with "Undefined function"). `_` arguments use the same skip
  marker as static calls. ArtifactInspector names the opcode.
- Executor `NEW` calls the new Interpreter.constructObject(className, args, argNames): the evaluated
  values are bound to synthetic locals and the call goes through the normal value-based
  ConstructorResolver, so overloads, named arguments, defaults, `_`, `super` and unsafe-class checks
  behave exactly as in AST mode. Constructor bodies still run in the AST interpreter.
- Duplicate constructors (same parameter types in order) are rejected at parse time with D004, in both modes.
- New demos: test/constructors/ConstructorValues (9 value checks; identical results in AST and compiled
  mode), test/duplicateconstructorinvalid (negative).
- Suites: AST 54 OK, 17 PARSE, 12 RUNTIME (only the two new demos differ). Compiled 56 OK, 17 PARSE,
  10 RUNTIME: OOPConstructor and SuperThis now pass; no regressions.
- Still open: UnsafeSafeCommit in compiled mode (compiled `safe(...)`).
- Java 7 scan of Instruction, Compiler, Executor, Interpreter, DeclarationParser, ArtifactInspector: clean.

## Compiled safe(...) (finishes to-do item 2)
- New opcode `UNSAFE` (CTRL 13, immediate 1 = open, 0 = close). Compiler.lowerSafeCommit wraps the
  argument: open, evaluate (constructor or method call), close. `safe()` with a wrong argument count or a
  non-call argument is a compile error with the AST messages.
- Executor opens/closes ExecutionContext's unsafe-commit allowance; VMEntry.runCompiled resets it in a
  finally block so an aborted safe(...) cannot leak the allowance.
- UnsafeSafeCommit now prints 4 in both modes. Unsafe constructors/methods outside safe(...) are still
  rejected in compiled mode. New negative demo test/unsafecallinvalid.
- Known limit: compiled mode does not verify that the safe() target is unsafe.
- Suites: AST 54 OK, 17 PARSE, 13 RUNTIME (only the new negative demo differs). Compiled 57 OK,
  17 PARSE, 10 RUNTIME (UnsafeSafeCommit moved to OK). Java 7 scan of changed files: clean.

## Compiled tail calls (to-do item 6)
- Cause: SELF (`^~`) called executeFunction recursively, so `countDown(20000, 0)` overflowed the Java stack.
- Compiler: a level-0 self call that is the whole value of a single-slot return (`~> (result: ^~(...))`)
  is emitted with the TAIL flag (Instruction.flags added as a decoder).
- Executor: executeFunction is now a trampoline over executeFunctionOnce. A SELF with TAIL stores the
  evaluated arguments and the current registers and returns TAIL_RESTART; the loop starts the next frame
  with them, exactly what the recursive call would have received. Non-tail self calls still recurse.
- New demo test/selfcall/TailCallValues (tail sum to 50000, non-tail factorial, branching tail parity):
  same results in AST and compiled mode.
- Suites: AST 55 OK, 17 PARSE, 13 RUNTIME (new demo only). Compiled 59 OK, 17 PARSE, 9 RUNTIME
  (TailCallOptimization and TailCallValues OK). Java 7 scan: clean.
- Limit: only the single-slot `~> (slot: ^~(...))` form is a tail call; other shapes recurse as before.

## Array arithmetic (to-do item 4, first part)
- Cause: `a * b` on arrays failed in both modes. The AST handler called `Values.multiply` directly and the
  compiled executor called `toNumeric`; the array code in TypeChecker (`applyArrayOperation`) was never
  called by anything, and did not know ranges (`[1 to 5]` is a RangeSpec).
- New `cod.vm.types.ArrayMath`: element-wise `+ - * /` for List, ArrayValue and RangeSpec, scalar
  broadcast, size-1 stretch, and trailing-dimension broadcast (`matrix + vector`). Used by
  ExpressionHandler (AST) and Executor.evaluateMath (compiled), so both modes agree.
- Spec 3.7 added. New demos: test/broadcast/ArrayArithmeticValues (10 checks, same in both modes) and
  test/arrayshapeinvalid (negative: sizes 3 and 2).
- Broadcast demo now passes its first four expectations in both modes. It still stops at `naturalGrid`
  (`[[1 to 3], [4 to 6]]` assignment) and would stop at `[1 to 2, 1 to 3]` and the lambda-valued
  `reduceResult` after that: these need semantics decisions (see Claude-Setup item 4).
- Suites: AST 56 OK, 17 PARSE, 14 RUNTIME. Compiled 60 OK, 17 PARSE, 10 RUNTIME. Only the two new demos
  differ from the previous run. Java 7 scan: clean.
- TypeChecker's unused array helpers (`applyArrayOperation` and friends) are now dead duplicates; remove
  them in a later cleanup.

## Arrays of ranges and Broadcast (finishes to-do item 4)
- Parser: inside `[...]`, a bare comma list of ranges (`[1 to 2, 1 to 3]`) was read as ONE tuple element, so the
  literal had a single entry. ExpressionParser.parseArrayLiteral now unpacks it (Tuple.bareRanges marks the
  comma-list form so a parenthesised tuple is untouched). It is now an array of two ranges.
- Tuple indexing steps into a RangeSpec row: AST read (ArrayHandler.applyTupleIndices), AST write
  (AssignmentHandler.assignTupleIndex), compiled LGET and LSET. Writes stay lazy (RangeSpec.set). Compiled mode
  used to skip range steps silently (it returned the whole row) and ignored bad indices; both now raise
  "Index out of bounds" / "Cannot apply index".
- Compiled lambda calls (`f()` on a local holding a lambda, and `__invoke`) now return the single slot's value,
  as AST does; before, they returned the slot map `{result=10}`.
- Broadcast.cod: the line `reduceResult = \() :: ... {}` stores a lambda, so it printed a closure, not 10. The demo
  now calls `reduceResult()` and expects 10. Known gap: an immediately-invoked lambda, `\() :: r: int { ... }()`,
  is not supported in either mode (AST: "findMethod called with null/empty name"; compiled: "Undefined function ID").
- New demo test/broadcast/RangeGridValues (8 checks, same in both modes).
- Suites: AST 58 OK, 17 PARSE, 13 RUNTIME. Compiled 62 OK, 17 PARSE, 9 RUNTIME. Broadcast is OK in both modes;
  no other demo changed. Java 7 scan of the changed files: clean.

## Notes update
- Recorded the array-of-ranges decisions and the open design points (flat vs nested single range, slice vs literal
  meaning, jagged-row rank) in docs/language-spec.md 3.7 and Claude-Setup.md item 4. No code change.

## Lazy map/filter/zip on ranges, compiled loop writes, large literals
- LiteralRegistry: map/filter/reduce/scan/zip accept a RangeSpec (liftRange makes a LazyArray and copies written values).
  The map, filter and zip views implement FormulaArray so ExecutionContext borrow tracking does not iterate them.
- Executor: FSEQ/FCOND lift a plain range target to a LazyArray (ensureLazyFormulaTarget) and store it back.
  Before, single-statement range-write loops lost every write in compiled mode.
- Instruction.IMM_MIN/IMM_MAX/fitsImmediate (21-bit field). Compiler uses them for numeric literals and int constants;
  Function.pack throws InternalError for an IMM that does not fit. Fixes truncated literals/indices above ~1M.
- LazyArray.evaluateSequenceFormulas: StackOverflowError in a recurrence is recovered by warming the cache upward
  in strides of 64 from the nearest cached element (outermost call only).
- New demo test/rangemap/RangeMapValues (8 checks). ConditionalFormulaOptimization passes in AST and compiled.
- Results: AST 60 OK, 17 PARSE, 12 RUNTIME; compiled 64 OK, 17 PARSE, 8 RUNTIME. Java 7 scan: clean.

## Notes and tooling
- Added run_value_scan.sh (value-mismatch scan over all non-Invalid demos, both modes).
- Claude-Setup.md: items 12 (follow-ups from the lazy-range work) and 13 (value scan) added; status counts current.

## Version
- Current version recorded as 0.9.8 (owner-stated). Not present in source or build files; app/build.gradle still has the template versionName "1.0". Update once the version's source of truth is confirmed.

## Static checks N006-N009 (closes the compiled-mode gaps in the negative demos)
- StaticChecker now rejects, in both modes, at compile time: N006 reassigning a `fin` local; N007 a `type` alias
  declared with `let`; N008 a local value used as a declaration's type; N009 a leveled self-call
  (`^~0(...)`, `^~name(...)`) outside a lambda body. Lambda bodies are not walked by the checker, so any such call
  it sees is outside a lambda. ErrorLogger has the new codes and factories.
- Before: compiled mode ran ConstantReassignmentInvalid, TypeAlias*Invalid and SelfCallLevelInMethodInvalid as OK
  (and printed 6 for the first). The AST interpreter's runtime errors are kept as a backstop.
- Limits: N006 covers plain single-name `fin` locals (not tuple/multi destructuring, fields, or parameters).
  N008 only fires when the type is a bare identifier that names a local that is not a `type` alias.
- Suites: AST 60 OK, 22 PARSE, 7 RUNTIME; compiled 60 OK, 22 PARSE, 7 RUNTIME. Only the five demos above changed
  (RUNTIME/OK -> PARSE). Value scan: clean in both modes.

## Immediately-invoked lambdas (to-do item 4, last code gap)
- ExpressionParser: a call directly on a lambda literal now builds an `__invoke` MethodCall (it had an empty name, which
  failed in AST with "findMethod called with null/empty name" and in compiled mode with "Undefined function ID").
  Both modes already handled `__invoke`.
- New demo test/lambdainvoke/LambdaInvoke (2 checks, same in both modes).
- Suites: AST 61 OK, 22 PARSE, 7 RUNTIME; compiled 61 OK, 22 PARSE, 7 RUNTIME. Value scan: clean.
- Found, not fixed: in compiled mode, `r = 10` inside a lambda whose return slot `r` was never assigned via `~>` and
  `r` is undeclared silently yields 0; AST reports "Variable 'r' not declared".

## `--explain`: was this loop reduced? (to-do item 3 of the loop-reduction list)
- New flag `--explain` (Main). After the run it prints a loop report to stderr: one row per loop site, with
  REDUCED (a formula produced the result), FORMULA (compiled mode emitted an array formula) or LOOP (ran
  iteration by iteration), the technique, a run count, and a `why:` line for every loop that was not reduced.
  Off by default: every hook is guarded by `LoopReport.isEnabled()`, so a normal run builds no strings.
- New `cod.runtime.LoopReport` (collector and printer). Hooks: `LoopHandler.executeForLoop` / `tryPolynomialSum` /
  `tryOptimizedExecution` (AST, per execution), `Compiler.visit(For)` (compile-time decision) and the `FSUM`
  opcode in `Executor` (applied or declined at run time). `PolynomialSumPattern.extract(node, why)` now returns a
  rejection reason (body size, non-assignment body, triangular nest, the first non-polynomial construct, ...).
- In compiled mode `--explain` skips the cached artifact for the entry unit, because a cache hit replays no compiler
  decisions. Loops that other classes run in the AST interpreter are tagged `AST interpreter`.
- What it showed in compiled mode: a loop matched by the accumulation pattern (e.g. two accumulators in one body)
  is compiled as an ordinary loop (`generateAccumulationFormulaBytecode` only emits the sequential loop). The
  report says so instead of implying a reduction.
- Bug found by the report and fixed: `for i of 1 to 100 by 2 { k = k + i }` printed 5050 in AST mode (correct:
  2500; compiled mode was right). `LoopHandler.executeAccumulation` assumed step +/-1 and ignored `range.step`;
  it now declines a stepped range, so the loop runs normally.
- Bug found while fixing that and fixed: in AST mode the closed-form polynomial sum declined whenever the term was
  a bare iterator (`s = s + i`), because the evaluator returns an Integer, not a Numeric. The old flat-sum path hid
  this for unit steps. `sumLevel` now accepts machine integers, so `by 2` sums reduce in AST mode too.
- Known mismatch, still open (the report makes it visible): a descending range without a step, `for i of 10 to 1`,
  is empty in AST mode and counts down in compiled mode (sum 0 vs 55). Spec decision needed.
- New demos: test/explain/ExplainLoops (nine loop shapes, run with `--explain`) and test/explain/StepSum
  (4 checks; the first two failed in AST mode before the fix).
- Suites: AST 65 OK, 22 PARSE, 9 RUNTIME; compiled 65 OK, 22 PARSE, 9 RUNTIME; both modes agree demo by demo.
  Value scan: clean. Java 7 scan of the changed files: clean.

## Descending ranges count down (spec decision) and conditional sums (loop-reduction item 1)
- Spec: a range with no explicit step counts by 1 toward its end, so `10 to 1` visits 10..1 in both modes. AST mode
  used to treat it as empty (LoopHandler.executeRangeLoop and estimateLoopSize); compiled mode already counted down.
  An explicit positive step on a descending range stays empty (`10 to 1 by 1`). docs/language-spec.md updated.
- Library loops that relied on the old empty rule now say `by 1`: std/json/Json.cod (9 loops, e.g. `0 to count - 1`,
  `1 to depth`), std/math/LinearAlgebra.cod (9), std/math/Math.cod (`2 to n`, `1 to exponent`; the latter would have
  looped for exponent 0). Loops over fixed constant ranges were left alone. User code with `0 to n - 1` and n == 0
  now counts down (0, -1); write `0 to n - 1 by 1` for "empty when n is 0".
- New `cod.pattern.ConditionalSumPattern`: `for i of a to b { if i % m == r { s = s + P(i) } }` (m > 0 and
  0 <= r < m integer literals, no else, range without a step, pure bounds). The passing values are an arithmetic
  progression, so the exact polynomial sum is taken with step m from the start aligned up to remainder r
  (PolynomialSum.alignStart). AST: LoopHandler.tryConditionalSum. Compiled: FSUM over a second range
  `first to end by m` whose start is computed by plain arithmetic (Compiler.generateConditionalSumBytecode), with
  the original loop as fallback. Counting loops (`c = c + 1`) are the degree-0 case. `!=`, else branches, `and`/`or`
  conditions and conditions on `i + k` still run as plain loops, and `--explain` says which part did not match.
- New demo test/explain/CondSum (9 checks, same in both modes, includes a 1e12 range). StepSum gained two
  count-down checks.
- Suites: AST 66 OK, 22 PARSE, 9 RUNTIME; compiled 66 OK, 22 PARSE, 9 RUNTIME; both agree. Value scan clean.
  Java 7 scan of the changed files: clean.

## No auto-unwrap of bracketed ranges
- `[a to b]` is no longer the range itself. Brackets always build a list, so it is a list holding one range.
  Removed the unwrap from `Interpreter.visit(Array)` and `Compiler.visit(Array)` (the compiler also unwrapped
  a lone RangeIndex/MultiRangeIndex; the interpreter never did). Removed the one-element-list fallback in
  `LoopHandler` and the `[a to b]` case in `PolynomialSumPattern.rangeOf`.
- `for x of [a to b]` now iterates the list (x is the range, once). `for x of a to b` and `for x of r` (a range
  value) still iterate the values.
- std (Stats, LinearAlgebra, SciMath, Methods) and the demos now write `(a to b).collect()` for the flat lazy
  array and `for i of a to b` for loops. `[[1 to 3], [4 to 6]]` demos became `[1 to 3, 4 to 6]`.
- New demo `test/rangebrackets` pins the rule in both modes. Spec 3.7 and Claude-Setup.md item 4 rewritten.
- Fixed (AST mode only; compiled mode was already correct): a loop over an array (a `.collect()` array or a list)
  with an accumulator that uses the element (`s = s + v`) was taken by the "flat sum" reducer, which summed the
  iterator over the indices 0..size-1, so 3..5 gave 3 and 1..10 gave 45. `LoopHandler.executeAccumulation` now only
  uses the closed form over an array when the addend ignores the iterator (a counter or constant). New demo
  `test/flatsumarray`.
- Fixed: array elements past the long range were lost or truncated. The `long[]` storage `LazyArray` uses for
  an `int` array has `Long.MIN_VALUE` as its "unset" marker, and `set` cast every value to `long`. So 2^63
  wrapped to the marker (the write read back as the default, the index) and larger values were cut off. The
  vector recurrence loops looked wrong only because their values pass 2^63 at index 125 (a[150] was 1024000,
  should be 3*2^74); the loop itself was fine. `LazyArray.set` now stores a value in the `long[]` only when it
  is an exact integer that fits and is not the marker; otherwise `demoteUnboxedStorage()` moves the array to
  the normal boxed cache (the `double[]` storage does the same for NaN). Same fix in both modes. The earlier
  note that this was a compiled-mode recurrence-engine bug was wrong. New demo `test/arraybigvalues`; the
  `VectorLinearRecurrenceOptimization` demo prints expected values for index 150.
- Checks run for this milestone: full demo suite in both modes (69 OK, 22 PARSE, 9 RUNTIME; the three new demos
  are rangebrackets, flatsumarray, arraybigvalues), `run_value_scan.sh` clean in both modes, and the output of
  the converted demos diffed against the pre-change build (only timings, labels, `expected=` text and the
  `[RangeSpec ...]` to `[LazyArray ...]` metadata string differ).


## Differential check, and break/skip in compiled mode
- New `run_differential.sh` (Claude-Setup.md item 14) and a new setting `optimize` (`-Dcoderive.optimize=false` or
  `CODERIVE_OPTIMIZE=false`; default on). `CoderiveConfig.optimizerEnabled()` is checked at the start of every
  pattern extractor (PolynomialSum, ConditionalSum, Sequence, Conditional, Accumulation), so both modes run plain
  loops when it is off.
- Result of the first run: optimizer on and off agree on every demo that finishes unoptimized (12 comparisons
  skipped by timeout, the closed-form-only demos). AST and compiled disagreed on three demos.
- Fixed: compiled mode emitted a NOP for `break` and `skip`, so `for i of 1 to 5 { if i == 2 { skip } if i == 4 { break } ... }`
  summed all five values (15, correct 4). Compiler now keeps a stack of loop labels: `skip` branches to the
  increment, `break` to the loop exit, both for the innermost loop, matching the interpreter. The stack is saved
  and cleared around lambda and method bodies. Loops whose body holds `break` or `skip` (nested ones included)
  never use a reduction. The old OK/RUNTIME suite missed this because those demos print no expected values.
  New demo `test/loopcontrol` (7 checks, same in both modes, optimizer on and off). BreakSkip and ControlFlow now agree.
- Range rule (owner's decision): a range is evaluated once before the loop, and the loop variable's name inside it
  means a variable declared earlier, else 0. AST: LoopHandler.evaluateRangeStep (was re-evaluated every iteration with
  the loop variable bound). Compiled: the iterator register is zeroed before the range is built unless the name is a
  field, parameter, earlier declaration or enclosing loop variable (Compiler.visibleVars, activeLoopIters; compiled
  mode used to pick up the last value an earlier loop left in that register). `Interactive` now agrees in both modes.
  New demo `test/steprange` (4 checks). Suites: 71 OK, 22 PARSE, 9 RUNTIME in both modes; value scan clean;
  differential: 280 compared, only UnsafePointerBasics differs.
- Loop variable scope (owner's rule): reading a loop variable after its loop is an error in compiled mode too, as in
  AST, unless the name was declared as a variable before the loop. New demos `test/loopvarscope` (2 checks) and
  `test/loopvarscopeinvalid` (fails on purpose). Suites: 72 OK, 22 PARSE, 10 RUNTIME in both modes; value scan clean;
  differential: 284 compared, only UnsafePointerBasics differs.

## break name
- `break name` leaves the enclosing loop whose variable is `name`; a bare `break` and `skip` still act on the innermost
  loop. New static error N010 (StaticChecker, both modes): `break name` with no enclosing loop of that name.
- AST: `BreakLoopException.endsLoop(iterator)`; every loop catch site rethrows a break aimed at another loop, and the
  `catch (Exception e)` wrappers around loops (LoopHandler, ArrayHandler) now rethrow `BreakLoopException` first;
  before, a break travelling outward was turned into an InternalError. Compiled: the label stack carries the iterator
  names (`Compiler.loopControlNames`) and `break name` branches to that loop's exit.
- The comment on `Break.java` claimed a bare `break` exits all loops; it never did, now corrected.
- New demos `test/breaktarget` (6 checks: two and three levels, else branch, list loops, bare break, naming the
  innermost) and `test/breaktargetinvalid` (N010). Suites: 73 OK, 23 PARSE, 10 RUNTIME in both modes, agreeing;
  value scan clean; differential: 288 compared, only UnsafePointerBasics differs.

## Loop reduction: wrong array values fixed, more sums reduced
- Fixed (both modes): array formulas ran for loops they could not reproduce. `by 2` overwrote skipped elements,
  `a[i] = a[i+1] * 10` and descending `a[i] = a[i-1]` read new values, `a[i] = a[i] + 1` overflowed the stack.
  New `cod.pattern.ArrayLoopGuard` rejects these; runtime also requires a unit step (FSEQ/FCOND now set an
  applied flag and fall back to the ordinary loop). `LazyArray.isIdentity()` gates `for i of arr`.
- Compiled mode reduces several arrays filled in one loop.
- Several independent scalar sums in one body reduce in both modes, all or nothing.
- Descending sums reduce.
- New demo `test/formulaguard` (17 checks). Demo classes unchanged otherwise in both modes; value scan clean;
  differential: only the known UnsafePointerBasics difference.

## Lazy array formulas keep the values from when their loop ran
- A formula snapshots variables, lists and plain ranges. Arrays it reads are watched (`LazyArray.watch`):
  before a source element changes (element write, range write, or a later formula), the dependent elements are
  computed and stored. Recurrences, including coupled ones, compute everything after the written element.
- More than 1,000,000 elements to compute at once is now a runtime error instead of a silent wrong value.
- Open: object fields, including arrays read only inside a called method, are still read live.
- `test/formulaguard`: 28 checks. Suites unchanged otherwise, value scan clean, differential: only UnsafePointerBasics.

## Bugs found by the loop fuzzer (tools/fuzz_loops.py)
- Compiled mode evaluated a comparison chain as its first operand only. The parser also builds a chain for many
  single comparisons, so `if 1 > 100 { if ... }` ran its body, with the optimizer on or off.
- A sum or other outer-variable update beside an array write was dropped by array formulas.
- Array formulas are now attached only to untouched arrays; otherwise the loop runs. Before, earlier writes and
  formulas could win over later ones. Cost: a second loop over the same array is no longer reduced, so over a very
  large range it is slow.
- Compiled conditional formulas stored 0 where no branch matched; AST ones could store a temporary's value.
- Two writes to one element in one iteration kept only the first.
- AST: `5 to 5 by -1` now visits 5 once, as compiled mode did.
- New demo `test/fuzzfound` (9 checks).

## Loop formulas over already written arrays
- A new loop formula now layers over earlier writes and formulas (`LazyArray.canTakeFormula`, `startLayer`, at most
  16 layers). Elements it leaves alone come from the older layer. It still runs as a plain loop when an existing
  formula reads the array itself (directly or through other arrays), over a whole-array recurrence, or past the limit.
- AST conditional formulas no longer write the element while evaluating it (the write could land in a newer layer
  and recurse until the stack overflowed).
- Fixed: a range write after an element write was ignored; `commitUpdates` lost write order.
- New demo `test/layeredloops` (15 checks). Suites: 76 OK, 23 PARSE, 10 RUNTIME in both modes. Value scan clean.
  Differential: only UnsafePointerBasics. Java 7 scan of the added lines: clean.
- `fuzz_layers.py <absolute class dir> 140`: 12 mismatches, all compiled mode, all also in the previous build
  (which had 52). Open: seeds 15, 36, 50, 88, 91, 106, 119, 120.

## Range write after a read
- Fixed (older bug): `setRange` left the recent-read cache in place, so an element read before a range write could
  keep its old value. `test/layeredloops` now has 17 checks.
- Suites 76 OK, 23 PARSE, 10 RUNTIME in both modes; value scan clean; differential: only UnsafePointerBasics;
  `fuzz_layers.py`: 0 mismatches of 140. The earlier open seeds are closed.

## Conditional sums: `!=`, else branches, negative ranges
- `if i % m == r` / `!= r`, each with or without a single-assignment else into the same variable, now reduces in both
  modes: sum of A over the range plus sum of (B - A) over the residue class (B = added when i % m == r).
  Compiled: up to two FSUMs on a copy of the accumulator, written back only if both applied.
- Fixed (both modes): with r > 0 the reduction counted negative values, but `%` keeps the sign (-4 % 7 is -4), so
  they never pass. CondSum's expected values 5865 and 1969 were wrong; plain loops give 5404 and 1927.
- test/explain/CondSum: 17 checks, pass with the optimizer on and off. 900 random loop comparisons: no mismatch.
  Demo suite classes unchanged in both modes (76 OK, 23 PARSE, 10 RUNTIME).
- Still loops: `else if` chains, two different accumulators, ranges with a step, descending ranges, and an empty residue class.

## Triangular nests
- Inner bounds may now be linear in enclosing iterators (`for j of 1 to i`, `for j of i to n`), to depth 5, without
  range steps. PolynomialSumPattern.guards checks at run time that no inner range counts down (tested at the corners
  of the outer ranges); if one would, the ordinary loop runs.
- New demo test/explain/Triangular (5 checks, both modes). 540 random loop comparisons: no mismatch. Demo suite:
  77 OK, 23 PARSE, 10 RUNTIME in both modes (the extra OK is the new demo).
- Open: compiled `--explain` does not list an outer loop whose guard failed.

## Triangular nests with `by 1`
- Dependent nests may use `by 1`; an inner `a to a-1 by 1` is empty and sums to 0 (guard is `end - start >= -1`).
- Triangular demo: 8 checks, both modes. 540 more random loop comparisons with `by 1`: no mismatch.
  Demo suite: 77 OK, 23 PARSE, 10 RUNTIME in both modes.
- Still loops: bounds reversed by more than one, and some 3-level nests whose middle range is empty for an outer
  value (the corner test is conservative, e.g. demo case e2).


## Guarded sums (split sums) and loop variable values
- `cod.pattern.ConditionalSumPattern` is replaced by `SplitSumPattern` + `cod.vm.formula.SplitSum`/`SplitPlan`, used
  by both modes (compiled: new opcode `FSPLIT`; the plan travels in the term lambda's name).
- Newly reduced: ranges with any literal step, descending ranges, `else if` chains, nested `if`s, several
  accumulators, several statements beside an `if`, and `i < c`, `<=`, `>`, `>=`, `==`, `!=` against a fixed value.
- Method: cut the range where a comparison or the sign of `i` can change; inside a piece the remainder tests
  repeat with a fixed period (limit 360), so each interleaved progression is one polynomial sum.
- Fixed (both modes, sum reductions and array formulas): a loop variable declared before a reduced loop was left
  at a sample point (AST) or unchanged (compiled). It now holds the last value. A nest whose inner loop reuses an
  earlier variable runs as a plain loop.
- Checks: new demo `test/explain/SplitSum` (7 checks, both modes, optimizer on and off). Suites 78 OK, 23 PARSE,
  10 RUNTIME in both modes. Differential: only UnsafePointerBasics. `fuzz_loops.py` 100 programs and
  `fuzz_layers.py` 140: no failures. New `tools/fuzz_split.py`, 60 programs: no mismatches, 545 of 720 loops reduced.
- Still loops: `any[..]`/`all[..]` conditions, conditions on array values or accumulators, `let` or nested `for`
  beside an `if`, geometric updates (`s = s * 2`), terms using `/` or `%`.

## Lazy formulas no longer hide errors; match-where scoping
- New `cod.pattern.FormulaSafety`: a loop becomes array formulas only when it provably cannot go out of
  bounds, store the wrong element type, or divide by zero. Both modes use it. Such loops now run as
  plain loops, including ones with `/` into an int array, so a very large one is slow instead of lazy.
- Still unchecked: errors raised inside a method called from the loop stay deferred.
- match-where: nested matches and `{n}` in text see the bound value; assigning or redeclaring `n`
  is a parse error.
- A temporary used only by a later temporary no longer blocks the sequence formula.
- Removed a duplicated block in `PatternDetector.hasSideEffect`.
- Demos: test/errorguard, test/matchwhere/MatchNested.

## Runtime match-where; divisions proven whole
- match-where: variable bounds and ranges over 1000 values now work (search loop, then the body outside it).
  Small literal ranges expand as before.
- FormulaSafety: `/` into an int array is allowed when every division is exact over the range (checked on one
  period of residues, period limit 100000). Non-literal divisors of `/` and `%` are allowed when shown non-zero.
- Still plain loops: divisions that are whole only under an `if`, or only on the visited values of a stepped
  range; numerators reading arrays. Errors inside called methods are still unchecked.
- Demos: test/matchwhere/MatchRuntime, test/errorguard/Divisible. Suites 86 OK, 23 PARSE, 13 RUNTIME in both
  modes. fuzz_loops.py 100 programs and fuzz_layers.py 140: no failures.

## Method calls in lazy formulas are proven safe
- FormulaSafety inlines a called method into the safety description, so the type, zero and divisibility checks
  cover its body. Allowed: locals, if/else, early return, nested calls, literal class constants, and
  Core abs/min/max/square/cube/sign/floor/ceil/round/trunc.
- Any other call (loops, recursion, array access, side effects, sqrt/log, unresolved, object receiver) now runs
  as a plain loop, so its errors are raised in order. A very large range with such a call is slow.
- Open: a cached .codc is not rechecked when only an imported method changes.
- Demo: test/errorguard/MethodProof.

## Cache fingerprint covers the safety checker
- SourceHash now fingerprints FormulaSafety and Purity (with nested classes), so editing them rebuilds .codc.
- Correction to the "Open" note above: files with imports are recompiled on every run, so an edited imported
  method is not served stale by Main. Only Main's path was checked.
