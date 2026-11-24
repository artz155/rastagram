//! Sandboxed WebAssembly plugin host.
//!
//! A `.wasm` module (wasm32) is instantiated with only the explicitly declared
//! `ayu.*` host imports. It cannot read files, open sockets, call the clock or
//! reach anything else. The host passes one JSON event and receives one JSON
//! result.
//!
//! ## ABI v2
//!
//! The module must export:
//!
//! | Export | Type | Meaning |
//! |---|---|---|
//! | `memory` | linear memory | data exchange |
//! | `ayu_alloc` | `(i32 len) -> i32 ptr` | reserve `len` bytes |
//! | `ayu_handle` | `(i32 ptr, i32 len) -> i64` | handle JSON event |
//!
//! Optional imports, each authorized by the host for every call:
//!
//! | Import | Signature | Permission |
//! |---|---|---|
//! | `ayu.kv_get` | `(key_ptr, key_len, out_ptr, out_cap) -> len` | `storage` |
//! | `ayu.kv_set` | `(key_ptr, key_len, value_ptr, value_len) -> 0` | `storage` |
//! | `ayu.log` | `(level, ptr, len)` | none |
//!
//! `kv_get` returns `0` when absent, a negative value on denial/error and the
//! byte length otherwise. Values are capped at 64 KiB; the host persists them
//! in `plugin_kv` under the plugin id.
//!
//! `ayu_handle` returns a packed pointer/result:
//! `(ptr as u64) << 32 | (len as u64)`. The result must be valid UTF-8 JSON.
//!
//! ## Limits
//!
//! * no WASI, filesystem, network or clock;
//! * linear memory bytes capped by [`WasmLimits::max_memory_bytes`];
//! * instructions capped by fuel (`max_fuel` per call);
//! * input/output JSON capped (`max_io_bytes`);
//! * one module = one isolated `Store`; a trap does not poison the host;
//! * unknown imports fail instantiation; denied capabilities return errors
//!   instead of trapping.
//!
//! Wasmi is a pure-Rust interpreter: smaller and easier to cross-compile than
//! wasmtime. It is slower, which is acceptable for event hooks that run off the
//! network hot path; replacing the engine later only affects this crate.

use std::fmt;
use std::sync::Arc;

use serde_json::Value;
use thiserror::Error;
use wasmi::{
    Caller, Config, Engine, Instance, Linker, Memory, Module, Store, StoreLimits,
    StoreLimitsBuilder, TypedFunc,
};

pub const ABI_VERSION: u32 = 2;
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
    host: Arc<dyn HostApi>,
}

/// Capabilities exposed to an ABI v2 module. Every call is authorized by the
/// host; the WASM crate never decides permissions itself.
pub trait HostApi: Send + Sync {
    fn authorize(&self, permission: &str) -> bool;
    fn kv_get(&self, key: &str) -> Option<String>;
    fn kv_set(&self, key: &str, value: &str);
    fn log(&self, level: u32, message: &str);
}

struct DeniedHost;

impl HostApi for DeniedHost {
    fn authorize(&self, _permission: &str) -> bool {
        false
    }
    fn kv_get(&self, _key: &str) -> Option<String> {
        None
    }
    fn kv_set(&self, _key: &str, _value: &str) {}
    fn log(&self, _level: u32, _message: &str) {}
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

    /// Compiles and instantiates a v1 module. No usable imports are provided:
    /// storage calls are denied and unknown imports fail instantiation.
    pub fn load(&self, wasm: &[u8]) -> Result<WasmPlugin, WasmError> {
        self.load_with_host(wasm, Arc::new(DeniedHost))
    }

    /// Compiles and instantiates a module with `ayu.*` host functions. The
    /// module may omit them entirely; only declared imports are linked.
    pub fn load_with_host(
        &self,
        wasm: &[u8],
        host: Arc<dyn HostApi>,
    ) -> Result<WasmPlugin, WasmError> {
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
                host,
            },
        );
        store.limiter(|state| &mut state.limits);
        store
            .set_fuel(self.limits.max_fuel)
            .map_err(|error| WasmError::Trap(error.to_string()))?;
        let mut linker = Linker::new(&self.engine);
        linker
            .func_wrap(
                "ayu",
                "kv_get",
                |mut caller: Caller<'_, HostState>,
                 key_ptr: i32,
                 key_len: i32,
                 out_ptr: i32,
                 out_cap: i32|
                 -> i32 {
                    let host = caller.data().host.clone();
                    if !host.authorize("storage") {
                        return -1;
                    }
                    let Some(key) = read_guest(&caller, key_ptr, key_len) else {
                        return -1;
                    };
                    let Some(value) = host.kv_get(&key) else {
                        return 0;
                    };
                    let bytes = value.as_bytes();
                    if out_cap < 0 || bytes.len() > out_cap as usize {
                        return -2;
                    }
                    if !write_guest(&mut caller, out_ptr, bytes) {
                        return -1;
                    }
                    bytes.len() as i32
                },
            )
            .map_err(|error| WasmError::Module(error.to_string()))?;
        linker
            .func_wrap(
                "ayu",
                "kv_set",
                |caller: Caller<'_, HostState>,
                 key_ptr: i32,
                 key_len: i32,
                 value_ptr: i32,
                 value_len: i32|
                 -> i32 {
                    let host = caller.data().host.clone();
                    if !host.authorize("storage") {
                        return -1;
                    }
                    let Some(key) = read_guest(&caller, key_ptr, key_len) else {
                        return -1;
                    };
                    let Some(value) = read_guest(&caller, value_ptr, value_len) else {
                        return -1;
                    };
                    if key.len() > 256 || value.len() > 64 * 1024 {
                        return -2;
                    }
                    host.kv_set(&key, &value);
                    0
                },
            )
            .map_err(|error| WasmError::Module(error.to_string()))?;
        linker
            .func_wrap(
                "ayu",
                "log",
                |caller: Caller<'_, HostState>, level: i32, ptr: i32, len: i32| {
                    if let Some(message) = read_guest(&caller, ptr, len) {
                        caller.data().host.log(level.max(0) as u32, &message);
                    }
                },
            )
            .map_err(|error| WasmError::Module(error.to_string()))?;
        let instance = linker
            .instantiate_and_start(&mut store, &module)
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

fn read_guest(caller: &Caller<'_, HostState>, ptr: i32, len: i32) -> Option<String> {
    if ptr < 0 || !(0..=64 * 1024).contains(&len) {
        return None;
    }
    let memory = caller.get_export(EXPORT_MEMORY)?.into_memory()?;
    let mut buffer = vec![0u8; len as usize];
    memory.read(caller, ptr as usize, &mut buffer).ok()?;
    String::from_utf8(buffer).ok()
}

fn write_guest(caller: &mut Caller<'_, HostState>, ptr: i32, bytes: &[u8]) -> bool {
    if ptr < 0 {
        return false;
    }
    let Some(memory) = caller
        .get_export(EXPORT_MEMORY)
        .and_then(|value| value.into_memory())
    else {
        return false;
    };
    memory.write(caller, ptr as usize, bytes).is_ok()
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

    struct TestHost {
        allowed: bool,
        values: std::sync::Mutex<std::collections::BTreeMap<String, String>>,
    }

    impl TestHost {
        fn new(allowed: bool) -> Arc<Self> {
            Arc::new(Self {
                allowed,
                values: std::sync::Mutex::new(Default::default()),
            })
        }
    }

    impl HostApi for TestHost {
        fn authorize(&self, permission: &str) -> bool {
            self.allowed && permission == "storage"
        }
        fn kv_get(&self, key: &str) -> Option<String> {
            self.values.lock().unwrap().get(key).cloned()
        }
        fn kv_set(&self, key: &str, value: &str) {
            self.values
                .lock()
                .unwrap()
                .insert(key.to_string(), value.to_string());
        }
        fn log(&self, _level: u32, _message: &str) {}
    }

    const KV_SET: &str = r#"
        (module
          (import "ayu" "kv_set" (func $kv_set (param i32 i32 i32 i32) (result i32)))
          (memory (export "memory") 1)
          (data (i32.const 1024) "keyvalue")
          (data (i32.const 2000) "{}")
          (global $next (mut i32) (i32.const 2048))
          (func $ayu_alloc (export "ayu_alloc") (param $len i32) (result i32)
            (local $ptr i32)
            (local.set $ptr (global.get $next))
            (global.set $next (i32.add (global.get $next) (local.get $len)))
            (local.get $ptr))
          (func (export "ayu_handle") (param $ptr i32) (param $len i32) (result i64)
            (drop (call $kv_set (i32.const 1024) (i32.const 3) (i32.const 1027) (i32.const 5)))
            (i64.or
              (i64.shl (i64.const 2000) (i64.const 32))
              (i64.const 2))))
    "#;

    #[test]
    fn permissioned_host_receives_storage_writes() {
        let host = TestHost::new(true);
        let mut plugin = runtime()
            .load_with_host(KV_SET.as_bytes(), host.clone())
            .unwrap();
        assert_eq!(plugin.handle_json(&json!({})).unwrap(), json!({}));
        assert_eq!(
            host.values.lock().unwrap().get("key").map(String::as_str),
            Some("value")
        );
    }

    #[test]
    fn denied_host_blocks_storage_writes() {
        let host = TestHost::new(false);
        let mut plugin = runtime()
            .load_with_host(KV_SET.as_bytes(), host.clone())
            .unwrap();
        assert_eq!(plugin.handle_json(&json!({})).unwrap(), json!({}));
        assert!(host.values.lock().unwrap().is_empty());
    }
}
