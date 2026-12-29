# Static checking and `is none` narrowing (design, draft)

Status: first version implemented (cod.compiler.semantic.StaticChecker, called from Main before any run or compile). Question 3 still open; the working default (A) is what is implemented. Covers spec rule 2.3 and the static pass it needs.

## Goal

Add a checker that runs after parsing and before execution, in both modes. It reports type errors
that can be proven from the program text, and it narrows `x` inside `if x is none` branches.

## Principle: gradual

The checker only rejects a program when it can prove the error. Any expression whose type it cannot
determine gets the type `unknown`, and `unknown` is accepted everywhere. This keeps valid programs
running while the checker covers more of the language over time.

## Types the checker knows

- Literals: `int`, `float`, `text`, `bool`, `none`.
- Identifiers: the declared type (`let x: int|none`), or the narrowed type inside a branch.
- Unions: `T1|T2`, including `int|none`.
- Operators: `+ - * / %` on numbers give a number. `+` with text gives text.
  `< <= > >=` give `bool`. `==`, `!=` give `bool`.
- Calls and fields: the declared return or field type when it is written. Otherwise `unknown`.
- Anything else: `unknown`.

## Narrowing (rule 2.3)

For a condition `x is none` where `x` is a plain identifier with declared type `T`:

- inside the `if` branch, `x` has type `none`;
- inside the `else` branch, `x` has type `T` minus `none`. If `T` is only `none`, the else branch is
  an error ("unreachable value").

Narrowing applies only to plain identifiers. Fields and other expressions are not narrowed. Users
copy them to a local first (rule from docs/none-and-returns.md).

## Errors the checker reports (proposed)

| Case | Proposed code |
|---|---|
| Assigning a value whose type includes `none` to a plain (non-union) declared type | N001 |
| Using `x` as a number, text, or in ordering when its type includes `none` and it is not narrowed | N002 (see question 1) |
| `~> ()` in a method whose return type is not `none` | N003 (from none-and-returns.md) |
| Narrowed else branch with no remaining type | N004 |

## Decisions recorded

- Declared-type mismatches are rejected outright and fully (not only for `none`). Example:
  `let x: int = "text"` is a compile error. This also covers the other N-codes.
- Error prefix: any unused prefix is acceptable. Proposal stays `N`.
- The language has no `or` keyword. Compound conditions use `any[...]` and `all[...]` (spec 3.3).

- Unnarrowed `x + 1` when `x: int|none` is a compile error (strict, option A).
- Inside an `if x is none` branch, assigning to `x` is a compile error, because `x` is `none`
  there (option B). Consequence: the default pattern `if x is none { x = 0 }` is rejected. Users
  must read `x` into a new name or restructure instead. This is a deliberate choice; check it
  against real code before relying on it.

## Open questions

1. (Decided above: strict.)
2. (Decided above: assignment in a `none` branch is rejected.)
3. Should `any[...]` and `all[...]` conditions narrow? Still open.

   Options:
   - (A) No. Only a single `x is none` condition narrows. Pros: simple and always sound. Cons:
     users write more explicit checks.
   - (B) `all[x is none, ...]` narrows `x` in the then-branch. Pros: useful and sound. Cons: more
     rules to specify and test.
   - (C) `any[...]` narrows in the else-branch. Same trade-off as (B).

   Working default until decided: (A). Nothing else in the first version depends on this.

## Implemented (first version)

Codes: N001 (declared-type mismatch), N002 (maybe-none used as a value), N004 (unreachable else),
N005 (assignment inside a `none` branch). N003 (`~>()` in a non-void method) is not implemented.

What the checker tracks, per method (constructor, script, class body):

- Names: parameters, `let`/`fin` locals, loop variables, tuple targets. Explicit declared types are
  enforced (N001); inferred locals take the type of their initializer for N002 only, and are never
  type-constrained.
- Flow typing: each name has a current type. Assigning a value of known type sets it; a declaration
  with an initializer starts at the initializer's type (`let c: int|none = 3` then `c * 2` is fine).
- `if x is none` (also as an expression): narrows as in the Narrowing section. After an `if` whose
  then-branch always leaves (`~>`, `break`, `skip`) with no else, `x` is not none afterwards. Branch
  results are joined (union) after an if.
- Loops: any name assigned inside the body is reset to its declared type on loop entry (the body can
  run again) and after the loop (it may run zero times).
- Call results: an unqualified call to a method of the same class that is not overloaded and has one
  typed return slot has that slot's type (`let a = maybe(true)` with `:: value: int|none`).
- Unknown: everything else. Unknown is accepted everywhere.

Deliberate limits of this version:

- Literal `none` as an operand (`none + 1`, `"x" + none`) is not an N002. The runtime error of spec
  2.4 stays the check for it (demos nonearithmeticinvalid and noneconcatinvalid cover it).
- Lambda bodies are not checked (they run later, when narrowing may not hold).
- Fields are checked at their declared type and never narrowed.
- Only entry-file types are checked, not imported library classes (the whole std library and every
  demo were run through the checker once: no false positives).
- Declared types that are not primitive (classes, arrays, `type`, ...) accept any value.
- Return values are not yet checked against return slot types.
- Compound assignment (`+=`) does not parse in this language, so it is not modelled beyond the
  interpreter's vestigial cases.
- The error is reported through ParseError, so the console says "Syntax Error" for N-codes. The
  message and code are right; the heading is the existing parse-error wrapper.

## Verification plan

- Each N-code gets an `*Invalid*` demo that must fail with that code. (Done: demo/src/main/test/staticcheck,
  N001 x2, N002 x5, N004, N005; positive demos Narrowing (with checks) and FlowTyping.)
- Narrowing gets positive demos with checks (both branches, both modes).
- Declared-type mismatch checks may reject currently accepted demos. Each one is reviewed
  individually and listed here before its change.
- The full AST and compiled suites must keep their current status, except the demos listed above.

## Implemented since: N006-N009
- N006: assignment to a `fin` local. N007: `let name: type = ...` (aliases must be `fin`).
- N008: `let n: byteValue = 3` where `byteValue` is a local value, not a type alias.
- N010: `break name` where no enclosing loop has the variable `name` (demo test/breaktargetinvalid).
- N009: `^~0(...)` / `^~level(...)` outside a lambda body (plain `^~(...)` in a method is still allowed).
