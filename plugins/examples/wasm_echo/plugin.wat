(module
  ;; AyuRust WASM plugin ABI v1 example.
  ;; Convert to plugin.wasm with: wasm-tools parse plugin.wat -o plugin.wasm
  (memory (export "memory") 1)
  (global $next (mut i32) (i32.const 1024))

  (func $ayu_alloc (export "ayu_alloc") (param $len i32) (result i32)
    (local $ptr i32)
    (local.set $ptr (global.get $next))
    (global.set $next (i32.add (global.get $next) (local.get $len)))
    (local.get $ptr))

  ;; Ignores the event and returns {"ok":true}.
  ;; Packed result: (ptr << 32) | len.
  (func (export "ayu_handle") (param $ptr i32) (param $len i32) (result i64)
    (local $out i32)
    (local.set $out (call $ayu_alloc (i32.const 11)))
    (i32.store8 (local.get $out) (i32.const 123))                                  ;; {
    (i32.store8 (i32.add (local.get $out) (i32.const 1)) (i32.const 34))           ;; "
    (i32.store8 (i32.add (local.get $out) (i32.const 2)) (i32.const 111))          ;; o
    (i32.store8 (i32.add (local.get $out) (i32.const 3)) (i32.const 107))          ;; k
    (i32.store8 (i32.add (local.get $out) (i32.const 4)) (i32.const 34))           ;; "
    (i32.store8 (i32.add (local.get $out) (i32.const 5)) (i32.const 58))           ;; :
    (i32.store8 (i32.add (local.get $out) (i32.const 6)) (i32.const 116))          ;; t
    (i32.store8 (i32.add (local.get $out) (i32.const 7)) (i32.const 114))          ;; r
    (i32.store8 (i32.add (local.get $out) (i32.const 8)) (i32.const 117))          ;; u
    (i32.store8 (i32.add (local.get $out) (i32.const 9)) (i32.const 101))          ;; e
    (i32.store8 (i32.add (local.get $out) (i32.const 10)) (i32.const 125))         ;; }
    (i64.or
      (i64.shl (i64.extend_i32_u (local.get $out)) (i64.const 32))
      (i64.extend_i32_u (i32.const 11))))
)
