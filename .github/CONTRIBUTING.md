# Contributing to Coderive

## Reporting bugs

Search the existing issues first. Include the version (`VERSION` file), `java -version`, your operating
system, a minimal `.cod` example, and the expected and actual output. Say whether `--ast` behaves differently.

## Pull requests

1. Fork the repository and create a branch.
2. Make your change and add a demo under `demo/src/main/test`.
3. Build and test (see "Getting started" and "Testing" in the [README](../README.md)).
4. Both execution modes must give the same results.
5. Update the README and `docs/language-spec.md` for user-facing changes.
6. Open a pull request against `main`.

## Layout

- `app/src/main/java/cod/`: compiler, bytecode VM and AST interpreter
- `std/`: standard library
- `demo/`: demo programs, also used as tests
- `tools/`: fuzzers
- `docs/`: specification, roadmap and website

Contributions are licensed under the MIT License.
