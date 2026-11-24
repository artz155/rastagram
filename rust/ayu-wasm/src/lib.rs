//! Sandboxed WebAssembly plugin host.
//!
//! Stage 3 runtime for pure transform plugins. A `.wasm` module (wasm32) is
//! instantiated with **no imports**: it cannot read files, open sockets, call the
//! clock or reach the host. The host passes one JSON event and receives one JSON
//! result; anything else is rejected.
//!
//! ## ABI v1
//!
//! The module must export:
//!
//! | Export | Type | Meaning |
//! |---|---|---|
//! | `memory` | linear memory | data exchange |
//! | `ayu_alloc` | `(i32 len) -> i32 ptr` | reserve `len` bytes |
//! | `ayu_handle` | `(i32 ptr, i32 len) -> i64` | handle JSON event |
//!
//! `ayu_handle` returns a packed pointer/result:
//! `(ptr as u64) << 32 | (len as u64)`. The result must be valid UTF-8 JSON.
//!
//! ## Limits
//!
//! * no imports, no WASI, no filesystem/network/clock;
//! * linear memory bytes capped by [`WasmLimits::max_memory_bytes`];
//! * instructions capped by fuel (`max_fuel` per call);
//! * input/output JSON capped (`max_io_bytes`);
//! * one module = one isolated `Store`; a trap does not poison the host;
//! * the instance is dropped on error (callers should disable the plugin after
//!   repeated traps, using the plugin registry crash budget).
//!
//! Wasmi is a pure-Rust interpreter: smaller and easier to cross-compile than
//! wasmtime. It is slower, which is acceptable for event hooks that run off the
//! network hot path; replacing the engine later only affects this crate.

use std::fmt;

use serde_json::Value;
use thiserror::Error;
use wasmi::{
    Config, Engine, Instance, Memory, Module, Store, StoreLimits, StoreLimitsBuilder, TypedFunc,
};

pub const ABI_VERSION: u32 = 1;
const EXPORT_MEMORY: &str = "memory";
const EXPORT_ALLOC: &str = "ayu_alloc";
const EXPORT_HANDLE: &str = "ayu_handle";

#[derive(Debug, Clone, Copy)]
pub struct WasmLimits {
    pub max_fuel: u64,
    pub max_memory_bytes: usize,
    pub max_io_bytes: usize,
}

impl Default for WasmLimits {
    fn default() -> Self {
        Self {
            // Roughly a few million simple instructions; enough for a transform
            // hook, far below anything that could freeze a thread.
            max_fuel: 5_000_000,
            max_memory_bytes: 16 * 1024 * 1024,
            max_io_bytes: 256 * 1024,
        }
    }
}

#[derive(Debug, Error)]
pub enum WasmError {
    #[error("invalid module: {0}")]
    Module(String),
    #[error("missing export {0}")]
    MissingExport(&'static str),
    #[error("input/output exceeds {0} bytes")]
    TooLarge(usize),
    #[error("guest returned an out-of-bounds pointer/length")]
    BadPointer,
    #[error("guest exceeded its fuel budget")]
    OutOfFuel,
    #[error("guest trapped: {0}")]
    Trap(String),
    #[error("result is not valid JSON: {0}")]
    BadJson(String),
}

struct HostState {
    limits: StoreLimits,
}

pub struct WasmRuntime {
    engine: Engine,
    limits: WasmLimits,
}

impl fmt::Debug for WasmRuntime {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("WasmRuntime")
            .field("limits", &self.limits)
            .finish()
    }
}

impl WasmRuntime {
    pub fn new(limits: WasmLimits) -> Self {
        let mut config = Config::default();
        config.consume_fuel(true);
        Self {
            engine: Engine::new(&config),
            limits,
        }
    }

    /// Compiles and instantiates a module. No imports are provided, so a module
    /// that declares any import is rejected at instantiation.
    pub fn load(&self, wasm: &[u8]) -> Result<WasmPlugin, WasmError> {
        let module = Module::new(&self.engine, wasm)
            .map_err(|error| WasmError::Module(error.to_string()))?;
        let store_limits = StoreLimitsBuilder::new()
            .memory_size(self.limits.max_memory_bytes)
            .memories(1)
            .instances(1)
            .tables(1)
            .build();
        let mut store = Store::new(
            &self.engine,
            HostState {
                limits: store_limits,
            },
        );
        store.limiter(|state| &mut state.limits);
        store
            .set_fuel(self.limits.max_fuel)
            .map_err(|error| WasmError::Trap(error.to_string()))?;
        let instance = Instance::new(&mut store, &module, &[])
            .map_err(|error| WasmError::Module(error.to_string()))?;
        let memory = instance
            .get_memory(&store, EXPORT_MEMORY)
            .ok_or(WasmError::MissingExport(EXPORT_MEMORY))?;
        let alloc = instance
            .get_typed_func::<i32, i32>(&store, EXPORT_ALLOC)
            .map_err(|_| WasmError::MissingExport(EXPORT_ALLOC))?;
        let handle = instance
            .get_typed_func::<(i32, i32), i64>(&store, EXPORT_HANDLE)
            .map_err(|_| WasmError::MissingExport(EXPORT_HANDLE))?;
        Ok(WasmPlugin {
            store,
            instance,
            memory,
            alloc,
            handle,
            limits: self.limits,
        })
    }
}

pub struct WasmPlugin {
    store: Store<HostState>,
    /// Kept alive for the lifetime of the store (exports reference it).
    #[allow(dead_code)]
    instance: Instance,
    memory: Memory,
    alloc: TypedFunc<i32, i32>,
    handle: TypedFunc<(i32, i32), i64>,
    limits: WasmLimits,
}

impl WasmPlugin {
    /// Handles one JSON event. The plugin receives the serialized value and must
    /// return a JSON value.
    pub fn handle_json(&mut self, event: &Value) -> Result<Value, WasmError> {
        let input =
            serde_json::to_vec(event).map_err(|error| WasmError::BadJson(error.to_string()))?;
        let output = self.handle_bytes(&input)?;
        serde_json::from_slice(&output).map_err(|error| WasmError::BadJson(error.to_string()))
    }

    pub fn handle_bytes(&mut self, input: &[u8]) -> Result<Vec<u8>, WasmError> {
        if input.len() > self.limits.max_io_bytes {
            return Err(WasmError::TooLarge(self.limits.max_io_bytes));
        }
        self.store
            .set_fuel(self.limits.max_fuel)
            .map_err(|error| WasmError::Trap(error.to_string()))?;

        let input_ptr = self
            .alloc
            .call(&mut self.store, input.len() as i32)
            .map_err(map_call_error)?;
        if input_ptr < 0 {
            return Err(WasmError::BadPointer);
        }
        self.write_guest(input_ptr as usize, input)?;

        let packed = self
            .handle
            .call(&mut self.store, (input_ptr, input.len() as i32))
            .map_err(map_call_error)?;
        let packed = packed as u64;
        let ptr = (packed >> 32) as usize;
        let len = (packed & 0xFFFF_FFFF) as usize;
        if len > self.limits.max_io_bytes {
            return Err(WasmError::TooLarge(self.limits.max_io_bytes));
        }
        let size = self.memory.size(&self.store) as usize * 65_536;
        if ptr.checked_add(len).is_none_or(|end| end > size) {
            return Err(WasmError::BadPointer);
        }
        let mut output = vec![0u8; len];
        self.memory
            .read(&self.store, ptr, &mut output)
            .map_err(|_| WasmError::BadPointer)?;
        Ok(output)
    }

    fn write_guest(&mut self, ptr: usize, bytes: &[u8]) -> Result<(), WasmError> {
        let size = self.memory.size(&self.store) as usize * 65_536;
        if ptr.checked_add(bytes.len()).is_none_or(|end| end > size) {
            return Err(WasmError::BadPointer);
        }
        self.memory
            .write(&mut self.store, ptr, bytes)
            .map_err(|_| WasmError::BadPointer)
    }
}

fn map_call_error(error: wasmi::Error) -> WasmError {
    let message = error.to_string();
    // wasmi reports fuel exhaustion as a trap with this marker text.
    if message.to_ascii_lowercase().contains("fuel") {
        WasmError::OutOfFuel
    } else {
        WasmError::Trap(message)
    }
}

impl fmt::Debug for WasmPlugin {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("WasmPlugin")
            .field("limits", &self.limits)
            .finish_non_exhaustive()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    /// Echo-style plugin: ignores the event and returns `{}`.
    const MINIMAL: &str = r#"
    (module
      (memory (export "memory") 1)
      (global $next (mut i32) (i32.const 1024))
      (func $ayu_alloc (export "ayu_alloc") (param $len i32) (result i32)
        (local $ptr i32)
        (local.set $ptr (global.get $next))
        (global.set $next
          (i32.add (global.get $next) (local.get $len)))
        (local.get $ptr))
      (func (export "ayu_handle") (param $ptr i32) (param $len i32) (result i64)
        (local $out i32)
        (local.set $out (call $ayu_alloc (i32.const 2)))
        (i32.store8 (local.get $out) (i32.const 123))
        (i32.store8 (i32.add (local.get $out) (i32.const 1)) (i32.const 125))
        (i64.or
          (i64.shl (i64.extend_i32_u (local.get $out)) (i64.const 32))
          (i64.extend_i32_u (i32.const 2))))
    )
    "#;

    fn runtime() -> WasmRuntime {
        WasmRuntime::new(WasmLimits::default())
    }

    #[test]
    fn loads_and_handles_json() {
        let mut plugin = runtime().load(MINIMAL.as_bytes()).unwrap();
        let result = plugin.handle_json(&json!({"type": "message"})).unwrap();
        assert_eq!(result, json!({}));
    }

    #[test]
    fn instances_are_isolated() {
        let runtime = runtime();
        let mut first = runtime.load(MINIMAL.as_bytes()).unwrap();
        let mut second = runtime.load(MINIMAL.as_bytes()).unwrap();
        assert_eq!(first.handle_json(&json!({})).unwrap(), json!({}));
        assert_eq!(second.handle_json(&json!({})).unwrap(), json!({}));
    }

    #[test]
    fn missing_exports_are_rejected() {
        let module = r#"(module (memory (export "memory") 1))"#;
        let error = runtime().load(module.as_bytes()).unwrap_err();
        assert!(matches!(error, WasmError::MissingExport(_)), "{error:?}");
    }

    #[test]
    fn imports_are_rejected() {
        let module = r#"
        (module
          (import "env" "read_file" (func $read (param i32) (result i32)))
          (memory (export "memory") 1)
          (func (export "ayu_alloc") (param i32) (result i32) (i32.const 0))
          (func (export "ayu_handle") (param i32 i32) (result i64) (i64.const 0)))
        "#;
        assert!(runtime().load(module.as_bytes()).is_err());
    }

    #[test]
    fn infinite_loops_run_out_of_fuel() {
        let module = r#"
        (module
          (memory (export "memory") 1)
          (func (export "ayu_alloc") (param i32) (result i32) (i32.const 0))
          (func (export "ayu_handle") (param i32 i32) (result i64)
            (loop $forever (br $forever))
            (i64.const 0)))
        "#;
        let mut plugin = runtime().load(module.as_bytes()).unwrap();
        let error = plugin.handle_bytes(b"{}").unwrap_err();
        assert!(matches!(error, WasmError::OutOfFuel), "{error:?}");
    }

    #[test]
    fn oversized_input_is_rejected_before_execution() {
        let mut plugin = runtime().load(MINIMAL.as_bytes()).unwrap();
        let input = vec![0u8; WasmLimits::default().max_io_bytes + 1];
        let error = plugin.handle_bytes(&input).unwrap_err();
        assert!(matches!(error, WasmError::TooLarge(_)), "{error:?}");
    }

    #[test]
    fn invalid_wasm_is_rejected() {
        assert!(runtime().load(b"not wasm").is_err());
    }

    #[test]
    fn shipped_example_is_loadable() {
        let wat = include_str!("../../../plugins/examples/wasm_echo/plugin.wat");
        let mut plugin = runtime().load(wat.as_bytes()).unwrap();
        assert_eq!(
            plugin.handle_json(&json!({"x": 1})).unwrap(),
            json!({"ok": true})
        );
    }
}
