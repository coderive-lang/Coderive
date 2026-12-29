# Cod roadmap: decisions and tasks

## Owner decisions (2026-12-27)
1. An unknown variable is reported before the program runs, in both modes.
2. A lambda call with too few arguments is an error. Extra arguments are an error, unless the lambda
   returns a lambda, which receives them (auto-currying stays).
3. Cod should handle system work safely, like Rust. Plan, in layers:
   - Safe code: checked references and array views.
   - `unsafe` pointers: a pointer is an array plus an index. Bounds are checked on dereference.
     `==`/`!=` work across arrays; ordering only within one array.
   - Later, raw addresses (hardware, native memory), only in `unsafe`. Needs a native backend: the JVM
     cannot host kernels or drivers.
4. Top-level `let`/`fin` are visible in the whole file, classes included. `share` also exports to other
   files. `local` is visible to top-level code only. `fin` only prevents reassignment.
5. Both modes must give the same results. Speed may differ.

## Tasks
- [x] T1 Unknown names before run
- [x] T2 Lambda argument count
- [ ] T3 Top-level variables (in-file visibility; `share`/`local`)
- [ ] T4 Pointers: array plus index
- [ ] T5 Borrow rules: design with samples, owner approves before code (spec 7a.5)
- [ ] T6 Raw addresses: waits for a native backend
