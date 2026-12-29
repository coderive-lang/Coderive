<div align="center">
  <img src="https://raw.githubusercontent.com/coderive-lang/Coderive/main/docs/assets/coderive-logo.png" alt="Coderive Logo" width="80%" />
  <h3>Safe. Fast. Clear.</h3>
  <p><em>A general-purpose programming language that runs on the JVM.</em></p>

[![Version](https://img.shields.io/badge/version-0.18.0-536af5?style=flat-square&logo=github)](https://github.com/coderive-lang/Coderive/releases)
[![License](https://img.shields.io/badge/license-MIT-f5de53?style=flat-square)](LICENSE)

</div>

> Pre-v1.0: syntax and behavior can still change.

## Getting started

You need JDK 8 or later.

```bash
git clone https://github.com/coderive-lang/Coderive.git
cd Coderive
mkdir -p out
javac -d out $(find app/src/main/java -name '*.java')
java -cp out cod.Main demo/src/main/test/field/Field.cod --quiet
```

To run your own file: `java -cp /path/to/Coderive/out cod.Main file.cod --quiet`.

| Option | Effect |
|---|---|
| `--ast` | Use the AST interpreter instead of the bytecode VM |
| `--explain` | Report which loops were reduced to a formula |
| `--quiet` | Only show errors |
| `--help` | List all options |

## A first program

A file without a `unit` line is a script:

```
let name = in(text, "What's your name? ")
out("Hello, {name}!")
```

## Language tour

### Variables, conditions, text

`let` is mutable and `fin` is immutable.

```
let age: int = 20
fin role: text = "admin"

if all[age >= 18, role == "admin"|"owner"] {
    out("Access granted for {role}")
} else if age >= 16 {
    out("Almost there")
}
```

`all[...]` is AND, `any[...]` is OR, and `x == a|b` matches any alternative.

### `none` and union types

```
let v: int|none = none
if v is none { out("nothing") }
```

### Loops, ranges and arrays

```
for i of 1 to 8 by 2 { outs("{i} ") }
out("")

let grid = [1 to 3, 4 to 6]
out(grid[1,2])

let nums = (1 to 10).collect()
out(nums[-5 to -1])
```

### Large lazy arrays

A quintillion-element array takes no memory until written, and loops such as this one are reduced to a formula:

```
let huge: text[] = (0 to 1Qi).collect()

for i of 0 to 1Qi {
    if i % 2 == 0 { huge[i] = "even" }
    else          { huge[i] = "odd"  }
}

out(huge[24000])
```

Not every loop can be reduced. Use `--explain` to check.

### Lambdas

```
let square = \(n) n * n
out(square(7))
```

### Classes, return slots and default parameters

The class name must match the file name (`Calc.cod`).

```
unit calc

share class Calc {
    local divide(a: int, b: int)
    :: quotient: float, remainder: int {
        ~> (a / b, a % b)
    }

    local greet(name: text, greeting: text = "Hello") :: msg: text {
        ~> (msg: "{greeting}, {name}!")
    }

    share main() {
        let q, r = divide(17, 5)
        out("{q} r {r}")
        out(greet("Ada", _))
    }
}
```

### Policies

A policy lists methods that a class must implement (`Person.cod`):

```
unit people

policy Named {
    name() :: text
}

share class Person with Named {
    policy name() :: text {
        ~> ("Ada")
    }

    share main() {
        let p = Person()
        out(p.name())
    }
}
```

### Top-level variables

`let` and `fin` at the top of a `unit` file are visible to its classes. `local` hides one from classes.
Such files currently run on the AST interpreter.

### Also available

- `unsafe` classes with fixed buffers and pointers ([demos](demo/src/main/test/unsafe/))
- `match ... where` searches and `^~` self-calls
- Standard library: [`std/math`](std/math/), [`std/scimath`](std/scimath/), [`std/json`](std/json/)

The [language specification](docs/language-spec.md) records what is done in each mode.
Static calls into library classes are still partial in the bytecode VM.

## Testing

```bash
export CP=$PWD/out
sh run_demos.sh            # every demo; add --ast for the interpreter
sh run_differential.sh     # compares the two modes, optimized and not
python3 tools/fuzz_loops.py
```

Demos named `*Invalid*.cod` and `unsafe/BorrowCheckerUnsafe.cod` are meant to fail.

## More

- [Roadmap](docs/roadmap.md)
- [Contributing](.github/CONTRIBUTING.md) and [Code of Conduct](.github/CODE_OF_CONDUCT.md)
- [Discussions](https://github.com/coderive-lang/Coderive/discussions), [Issues](https://github.com/coderive-lang/Coderive/issues), [Discord](https://discord.gg/5Ne3wrXCX)
- coderive.lang@gmail.com
- [MIT License](LICENSE)
