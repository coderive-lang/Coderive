# Cod Language Specification

Status: draft. Each rule states the intended behavior. A **Status** line says what is implemented
in the AST interpreter (`AST`) and the bytecode compiler (`VM`). `done` means implemented and covered
by a demo. `partial` and `open` mean the rule is not yet fully implemented. Where a rule has a demo, it
is listed under **Tests**, and the demo is the conformance check.

Conventions: `Name` is a non-terminal in examples. Code samples are Cod unless marked otherwise.

---

## 1. Lexical structure

### 1.1 Comments

`//` starts a line comment. `/* ... */` is a block comment.

### 1.2 Identifiers and keywords

Identifiers start with a letter or `_`. Reserved keywords include `share`, `local`, `policy`, `unit`,
`class`, `with`, `let`, `fin`, `this`, `none`, `is`, `to`, `by`, `of`, `for`, `if`, `else`, `skip`,
`break`, `out`, `outs`, `any`, `all`. Using a keyword as a declaration name is error R002.

Status: AST done, VM done.

### 1.3 Numeric literals

Integers are decimal digits. Literals with a decimal point are fractions. Arithmetic on non-integers
keeps 34 significant digits. Exact rationals are planned as `std.math.Rational` (opt-in).

Status: AST done, VM done (rational type open).

### 1.4 Text literals

A text literal is written between `"` marks.

| Escape | Meaning |
|---|---|
| `\n` `\t` `\r` | newline, tab, carriage return |
| `\b` `\f` | backspace, form feed |
| `\\` `\"` | backslash, quote |
| `\{` `\}` | literal brace (no interpolation) |
| `\uXXXX` | UTF-16 code unit (four hex digits); surrogate pairs are two escapes |

An unknown escape (any backslash sequence not in the table above) is error X010 in the lexer.

Text interpolation: `"value is {expr}"` evaluates `expr` and inserts its text.

Multiline text: `|" ... "|`. The opening `|"` must start a line's content. A `|` glued directly to a
preceding value (`"a"|"b"`, `x|"`) is the alternatives operator, not a multiline start.

Status: AST done, VM done. An unknown escape is error X010 (lexer, both modes).

### 1.5 Symbols

Operators: `+ - * / %`, `==`, `!=`, `<`, `<=`, `>`, `>=`, `|`, `~>`, `\` (lambda), `$name`
(lambda placeholder), `^~` (self-call), `:` `::`.

Status: done.

---

## 2. Types

### 2.1 Built-in types

`int`, `float`, `text`, `bool`, `type`, `range`, `none`, and sized numeric types (`i8`..`i64`,
`u8`..`u64`, `f32`, `f64`) for unsafe code.

### 2.2 Union types

`T1|T2` is a union of types, for example `int|none`. In a type position `|` joins types.

Status: done.

### 2.3 Type test: `is`

`x is T` is true when the value of `x` has type `T`. It is the counterpart of `instanceof`.

- The right side of `is` is a type name, a union of type names, or `none`.
- A value (a literal other than `none`, or an alternatives list of values) on the right of `is` is
  error R008. Compare values with `==`.
- `is none` is allowed, because `none` is the only value of type `none`.
- Narrowing: `if x is none` narrows plain local identifiers (parameters and `let`/`fin` locals) only,
  checked statically before execution in both modes (design and rules: docs/static-types.md).
  - then-branch: `x` has type `none`; assigning to `x` there is error N005.
  - else-branch: `x` has its type minus `none`. If that leaves nothing, error N004.
  - After `if x is none { ... }` whose branch always leaves (`~>`, `break`, `skip`), `x` is not none.
  - A name whose type may include `none` used in arithmetic, ordering, or concatenation is error N002.
  - Fields, `any[...]`/`all[...]` conditions, and lambda bodies are not narrowed (lambda bodies are not checked).
- Declared types are enforced: storing a value whose type cannot be held by the declared type is N001.

Status: AST done, VM done (types, R008, narrowing and the N-checks run once before either mode).

### 2.4 `none`

`none` is a keyword and a value of type `none`. It is not Java `null`, and it is never printed.
Printing `none` with `out` is a runtime error. `none == none` is true, and `none` never equals `0`,
`""`, or `false`.

Using `none` as an operand of arithmetic (`+ - * / %`, unary `-`) or of ordering (`< <= > >=`) is a
runtime error. Concatenating `none` with text is a runtime error. Each error names the operation.

Status: AST done, VM done.

---

## 3. Expressions

### 3.1 Comparison

`a == b` and `a != b` compare values. `<`, `<=`, `>`, `>=` compare numbers and texts.

### 3.2 Alternatives: `==` and `!=` with `|`

`x == a|b|c` is true when `x` equals any of `a`, `b`, `c`.
`x != a|b|c` is true when `x` equals none of them.

The subject `x` is evaluated once per alternative, so it should be a variable, index, or other
side-effect-free expression. Alternatives may be any expression that is not a union type.

```
if ch == "a"|"b"|"c" { ... }
if ch != "x"|"y"      { ... }
```

Status: AST done, VM done. Demo: `test/alternatives`.

### 3.3 Boolean combinators

`any[e1, e2, ...]` is true when any element is true. `all[e1, e2, ...]` is true when all are true.
`!` is logical negation.

Status: done.

### 3.4 Ranges

`a to b` is a range from `a` through `b` inclusive. `a to b by s` gives an explicit step.

- With no explicit step, the range counts by 1 toward its end: up when `a <= b`, down when `a > b`
  (`10 to 1` visits 10, 9, ..., 1). Both execution modes agree (owner's decision).
- An explicit positive step on a range with `a > b` makes it empty, so `0 to n - 1 by 1` is empty when `n` is 0.
  Library loops that may see an empty collection use `by 1` for this reason. A zero step is an error.

Status: AST done, VM done. Demos: `test/loop`, `test/json`.

### 3.5 Lambdas

`\(params) body` or `\(params) :: returns ~> (value)` creates a lambda.

- A lambda may use placeholders `$item`, `$acc`, `$index`, and similar names. When a lambda has no
  parameter list, its parameters are inferred from the placeholders it uses.
- Lambdas capture the enclosing locals.
- Calling a lambda: `f(args)` when `f` is a local holding a lambda.
- A lambda that returns a lambda is auto-curried: extra arguments go to the returned lambda.
- A call with too few arguments, or with extra arguments that no returned lambda takes, is an error.
  Built-ins such as `map` and `reduce` may offer a callback more values than it takes.

Status: AST done, VM done (capture and currying). Demos: `test/lambda`.

### 3.6 Self-call

`^~(...)` calls the current method or lambda. Without parentheses it is error C002.

`^~N(...)` calls the lambda N levels out; N may be a number or a named constant.

Status: AST done, VM done for lambda levels. Demos: `test/lambda`.

---

### 3.7 Array arithmetic

`+`, `-`, `*` and `/` work element by element on arrays (lists, ranges and lazy arrays). The result
is a new list. Both execution modes follow the same rules:

- `array op scalar` and `scalar op array` apply the scalar to every element.
- Two arrays of the same rank combine element by element. The sizes must match, or one side has
  size 1 and is stretched.
- Two arrays of different rank: the lower-rank array is applied to each element of the higher-rank
  one, so `matrix + vector` adds the vector to every row.
- Nested arrays recurse. Elements that are text join with `+`.
- Mismatched sizes are a runtime error (`Arrays not broadcast-compatible`). `%` and unary `-`
  are not defined on arrays. A result larger than 10,000,000 elements is an error.

Whether array results should stay lazy is not specified yet.

Arrays of ranges. Brackets always build a list, and every element is one entry. A range is a value
like any other, so a range inside brackets is one element and is never unwrapped:

- `[1 to 3]` is a list holding one range, a one-row array (`size` is 1, `a[0,2]` is 3). It is not the
  range and it is not flat.
- `[1 to 3, 4 to 6]` has two rows, `[1, 2, 3]` and `[4, 5, 6]`; `grid[1,2]` is 6.
- `[1 to 2, 1 to 3]` is the same shape of literal: two entries, `[1, 2]` and `[1, 2, 3]` (rows may
  differ in length); `nd[1,2]` is 3.
- `[[1 to 3]]` adds one more level, a list holding a list holding a range.
- `grid[r,c] = v` writes one element; the range stays lazy and stores only the overwritten index.

For the flat, lazy, writable array of a range, call `.collect()`: `(1 to 3).collect()` has size 3.
It is a lazy view, so `(0 to 1Qi).collect()` allocates nothing until elements are written.

Loops: `for i of a to b` iterates the values. `for x of r` where `r` is a range value also iterates
the values. `for x of [a to b]` iterates the list, so `x` is the range, once.

Notes on these forms:

- The same text means different things by position: `a[1 to 2, 1 to 3]` is a multi-range slice of `a`;
  inside a literal, `[1 to 2, 1 to 3]` is an array of two rows.
- Rows may differ in length (jagged). Array arithmetic (3.7) takes an array's rank from its first row,
  so mixing jagged arrays can broadcast in ways you may not expect. Open: whether arithmetic should
  require equal row lengths.
- Array elements keep full precision. A value past the long range (2^63 and up, or a fraction written into an
  `int` array) is stored exactly, never truncated and never read back as unset. A sum over an array adds up the
  elements, not their positions, whichever way the loop is optimized.
- Decided (owner): there is no auto-unwrapping of `[a to b]`; `.collect()` is the way to get the flat
  array. This replaces the earlier rule that a single bracketed range was the range-backed array itself,
  and it changes `[[1 to 3], [4 to 6]]` from two rows to a list of two one-row lists. Write
  `[1 to 3, 4 to 6]` for two rows.

## 4. Statements

### 4.1 Declarations

Locals are declared with `let` (mutable) or `fin` (immutable):

```
let count: int = 0
fin name: text = "x"
```

- A bare local (`x: int = 5`) is error R006.
- `:=` is error R005.
- A `fin` declaration needs an initial value (D001).
- A local declared inside an `if` or loop block does not exist after the block. Using it there is an undefined-variable error.
- An unknown name is reported before the program runs, in both modes.

Class fields use `let` or `fin` too. A bare field is error R007. A `fin` field needs an initializer (D012).

Field visibility goes after `let` or `fin`: `let share x: int = 1`, `let local y: int = 2`, or no keyword for the default.
- `share`: visible everywhere, including from other classes and units.
- none (default): file-private. Visible only inside the unit (file) that declares the class.
- `local`: class-private. Visible only inside the class that declares the field, not in subclasses.

Reads (`obj.field`) and writes (`obj.field = value`) both follow these rules, in the AST interpreter and in compiled
mode. A `let` field can be written from outside its class; a `fin` field cannot. A field that fails the visibility
check is a runtime error that names the field and the rule.
Limit: a unit is treated as its file, so two files that declare the same unit share file-private fields.

Status: done.

### 4.2 Assignment

`x = value` assigns to a `let` variable. Assigning to a `fin` is an error.

Status: done.

### 4.3 Loops

`for i of range { ... }` iterates over a range. `for x of array { ... }` iterates over an array.
`break` leaves the loop, `skip` continues with the next iteration. Both act on the innermost loop, in both modes.
`break name` leaves the enclosing loop whose variable is `name` (the innermost one if the name is used twice).
When no enclosing loop of the same method has that variable it is a static error, N010. `skip` has no target.
Demos: test/loopcontrol, test/breaktarget, test/breaktargetinvalid.

Status: done. (Compiled mode used to emit a no-op for both; fixed, see the changelog.)

A loop variable lives inside its loop (range included). Using it after the loop is an "Undefined variable" error in
both modes, unless the name was declared as a variable before the loop (`let`, a parameter, a field, or an enclosing
loop's variable): the loop then reuses that variable and it keeps its last value. Demos: test/loopvarscope,
test/loopvarscopeinvalid.

The range of a loop (start, end and step) is evaluated once, before the loop starts. The loop variable does not
exist yet, so a name equal to it inside the range means a variable declared earlier (including the variable of an
enclosing loop), and 0 when there is none: `for i of 0 to 50 by i + 10` visits 0, 10, 20, 30, 40, 50. The variable
of a loop that already finished does not count as declared. Demo: test/steprange.

### 4.3a match-where

    match n of A to B [by S] where COND
        body
    else other

The first `n` in range order that satisfies `COND` runs `body`; if none does, `other` runs.
`n` exists only in `COND` and `body` (it shadows an outer `n`). `else` is required. Current limits:
Matches can be nested, and `n` also reads as the matched value inside text interpolation.
`n` is read-only: assigning to it or declaring it again is a compile error.
`A`, `B`, `S` may be any expressions, evaluated once. With whole number literals and at most 1000 values it
expands to an if / else-if chain at parse time, which the loop optimizer understands. Otherwise it searches
with a loop at run time (an enclosing loop then runs as a plain loop); the body still sits outside that loop,
so `break` and `skip` act on the enclosing loop.

### 4.4 Return

`~> (value)` returns a value. The value must match the declared return type.
`~> ()` returns from a void method. `~> ()` in a non-void method is a compile error. (Planned.)

Status: AST done, VM done; the compile-time check is open.

---

## 5. Declarations at top level

### 5.1 Units and classes

A file starts with `unit name.path`. A file with no `unit` line is a script.
`share class Name { ... }` declares a class. Its methods are `share` (public) or `local`.
`share class Child is Base { ... }` declares a subclass, and `with Policy` adopts a policy.

A class's name must match its file name.

Status: done.

### 5.2 Constructors

`share this(params) { ... }` declares a constructor. A constructor has no return slots (D005), no
inline return (D006), and must have a body (D007). Two constructors in one class with the same
parameter types in the same order are rejected (D004).

Construction in compiled code uses the `NEW` opcode: arguments are evaluated by the compiled code, then
handed to the same value-based resolver the AST uses (overloads, named arguments, defaults, `_` skips,
`super` calls). Constructor bodies run through the AST interpreter in both modes.

Status: AST done, VM done.

### 5.3 Methods

`share name(params) :: returns ~> (value) { ... }`. Method names are checked for duplicates (D004).

Status: done.

### 5.4 Policies

`policy Name { method() :: type }` declares a set of methods a class must implement.

Status: done.

### 5.5 Imports

`use {unit.path}` imports a unit. Imports resolve by file name. A class import needs at least two
path segments (I012).

Status: done.

---

## 6. Standard library

Library classes are called through the class name: `Math.sqrt(x)`, `Json.parse(text)`.

`std/json/Json.cod` uses the alternatives syntax for equality chains.

Status: AST done, VM partial (static calls on library classes are not resolved in compiled mode).

---

## 7. Errors

Error codes are grouped by category. Each code is in `error/ErrorLogger.java`.

| Code | Meaning |
|---|---|
| S002 | invalid expression starting with a token |
| S005 | expected range operator `to` |
| D001 | immutable declaration needs an initial value |
| D004 | duplicate declaration |
| D005 | constructor has return slots |
| D006 | constructor uses inline return |
| D007 | constructor has no body |
| D012 | immutable field needs an initial value |
| I012 | invalid class import |
| R002 | reserved keyword used as a name |
| R005 | `:=` not supported |
| R006 | bare local declaration |
| R007 | bare field declaration |
| R008 | value on the right of `is` |
| N001 | value does not fit the declared type |
| N002 | name that may be `none` used in arithmetic, ordering or concatenation |
| N004 | else branch of `x is none` where `x` can only be none |
| N005 | assignment to `x` inside the then-branch of `x is none` |
| C002 | self-call without parentheses |
| P101 | parser called with a null token (internal) |

---

## 7a. Unsafe code

Unsafe code is code that can use the sized numeric types and, once specified, raw pointers. It is
marked explicitly so that the safe default stays checked. Each rule states its status.

### 7a.1 Unsafe declarations

`share unsafe class Name { ... }` declares an unsafe class. `share unsafe name(...) :: T { ... }`
declares an unsafe method. An unsafe method needs a visibility keyword before `unsafe` (D015).

A declaration inside an unsafe class or unsafe method is an unsafe context. A sized numeric type
(`i8`..`i64`, `u8`..`u64`, `f32`, `f64`) outside an unsafe context is error T003.

Status: AST done, VM done.

### 7a.2 Narrowing to a sized type

When a value is bound to a declared sized integer type (a local, a field, a parameter, or a
constructor parameter), the value is converted to that width. Integers keep the low bits in
two's complement, so `let a: i8 = 260` gives `4`. Floats convert to `f32` by rounding to single
precision.

Status: AST done. VM: `safe(...)` now runs in compiled mode (7a.3); narrowing of sized types in compiled code is still not verified.

### 7a.3 Calls across the safe boundary

Calling an unsafe method, or constructing an unsafe class, from a safe context is an error. Wrap
the call in `safe(...)` to allow it:

    let box: UnsafeBox = safe(UnsafeBox(260))
    let n: int = safe(box.unbox(260))

`safe(...)` takes exactly one argument, which must be a call to an unsafe method or a construction
of an unsafe class. Any other argument is an error. `safe(...)` is not allowed inside an unsafe
context, because such a context already has permission.

The receiver of a method call is resolved the same way for the `safe(...)` check and for the call
itself, so `safe(box.unbox(...))` and `box.unbox(...)` find the same method.

Compiled code lowers `safe(call)` to an `UNSAFE` opcode pair around the argument: the allowance opens before
the argument is evaluated and closes after it. A wrong argument shape and a wrong argument count are compile
errors, as in AST mode. Limit: whether the target is actually unsafe is not checked in compiled mode (AST
rejects `safe(safeCall())`).

Status: AST done, VM done (target-unsafe check missing).

### 7a.4 Pointers

Pointer types (`*T`), address-of (`&`), dereference (`*`), and pointer arithmetic are allowed only
inside an unsafe context (U001 and the `ensureUnsafeContext` rule). Their value model is not
specified yet: what a pointer refers to, what `&` yields for an array element, and what arithmetic
means for each element width.

Status: open. No conformance check. Demo `test/unsafe/UnsafePointerBasics` depends on this section.

### 7a.5 Borrow checking

Borrow rules for unsafe code are not specified yet. Demo `test/unsafe/BorrowCheckerUnsafe` depends
on this section.

Status: open.

## 8. Conformance

Each rule above with a demo is checked by running the demo in both modes:

```
./run_demos.sh --ast    # AST interpreter
./run_demos.sh          # bytecode compiler
```

A demo named `*Invalid*` is expected to fail with the error its rule names. The runner classifies
results as OK, PARSE, RUNTIME, or TIMEOUT. A demo that runs without error is not proof of correct
values; the demo must check values with `check(...)` or print them.

Rules with status `open` have no conformance check yet.

## Loop reduction

A loop may call methods the implementation can prove pure and still be reduced. A loop with any other call runs in program order.

Several independent sums in one body, and descending ranges, also reduce. Array formulas are used only for
unit steps where each iteration reads finished values; otherwise the loop runs.
A formula is only attached to an array that has no earlier writes or formulas, and only when the loop body writes
each element once and assigns no outer variable.

A loop that accumulates `s = s + P(i)` (or `s = s - ...`, any mix of terms), where P is a polynomial in the
loop variable, is not iterated. The runtime sums the progression in closed form, exactly (arbitrary
precision), so the result equals what the loop would compute. The term may use the loop variable, number
literals, loop-invariant names, `+`, `-`, `*`, unary minus and parentheses. Descending ranges reduce too.

The body may hold several independent sums, and `if` / `else if` / `else` blocks of such sums. Each condition
must be `i % m == r` or `i % m != r` with integer literals, or a comparison of the loop variable with a
loop-invariant value.

Loop nests reduce when inner bounds are loop-invariant or linear in an enclosing loop variable (triangular
nests). If an inner range would reverse direction for some outer value, the nest is not reduced as a whole,
though the inner loop still may be.

The reduction is an optimization, never a change of meaning. When it does not apply (for example non-integer
values, text, an empty range, or a range that was written to), the loop runs normally. Loops it does not
recognize (division in the term, a `let` in the body, a sum that reads another accumulator, a condition such
as `i * i > 50`) also run normally. `--explain` reports which loops were reduced and why others were not.
