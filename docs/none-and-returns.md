# `none`, `~> ()`, and `is none`

Status: partly implemented. See sections 2.4 and 4.4 of language-spec.md.

## Values and types

- `none` is a keyword and a value of type `none`. It has no other meaning and no hidden behavior.
- `int|none` is a union type. Assigning `none` to a plain `int` is a type error.
- Reading `none` in arithmetic, string concatenation, or output is a runtime error.
  Printing `none` with `out` or `outs` is an error.
- `none == none` is true. `none` never equals `0`, `""`, or `false`.
- Java `null` is internal only. It must never reach user code, and it is never printed.

## Functions

- A method whose return type is `none` is void. Its call evaluates to `none`.
- `~> ()` returns early from a void method, giving `none` to the caller.
- `~> (value)` returns a value, and the value must match the declared return type.
- `~> ()` inside a method whose return type is not `none` is a compile error.

## Checking for `none`

- `x is none` is a boolean expression. It has no default operator and no second part.
- `is none` narrows plain identifiers only:
  - inside the `if` branch, `x` has type `none`;
  - inside the `else` branch, `x` has the union minus `none`.
  - Fields and other expressions are not narrowed. Users copy them to a local first.

Example:

    share pick(x: int|none) :: int {
        if x is none {
            ~> (0)
        } else {
            ~> (x)
        }
    }

## Open items (not decided here)

- Whether declarations without an initializer are allowed for `int|none`
  (they would default to `none`, which is a value, so this is probably allowed).
- Error message wording for the runtime `none` errors.

## Implementation status

- Done: `none` is a parsed keyword and type name (`int|none` is accepted); `none` evaluates to
  `cod.value.NoneValue.INSTANCE`, not Java null; a declaration with an initializer is never
  reported as missing one; printing `none` with `out`/`outs` is a runtime error.
- Done: `:=` is rejected with error R005.
- Done: bare local declarations (`x: int = 5` in a body) are rejected with error R006;
  locals must be `let` (mutable) or `fin` (immutable). `fin` rejects reassignment.
- Done: class fields use `let` (mutable) or `fin` (immutable). A bare field is error R007.
  `fin` fields need an initializer (existing error D012).
- Open: the corpus cannot exercise these rules yet, because 42 of 70 demos fail earlier on
  removed syntax (`share Name { }`, and others). Migrating the corpus to the canonical syntax comes next.
- Done: `none` in arithmetic, concatenation, and ordering is a runtime error in both modes; `none == ""` is false (was an error in compiled mode).
- Not yet: `is none` check and identifier narrowing;
  `~> ()` in non-void methods as a compile error; Java null still prints as `null` in
  `Values.asString` and `IOHandler.formatValue` for non-none nulls.
