# Example plugin: Hello AyuRust

A minimal `.ayup` source tree:

```
hello_ayurust/
├── manifest.json
├── python/main.py
└── assets/            optional
```

## Build a package

```powershell
powershell -ExecutionPolicy Bypass -File scripts/pack-plugin.ps1 `
  -Source plugins/examples/hello_ayurust `
  -Output out/hello_ayurust-1.0.0.ayup
```

```bash
cd plugins/examples/hello_ayurust && zip -r ../../../out/hello_ayurust-1.0.0.ayup .
```

The archive root **must** contain `manifest.json`; `entry_point` must exist and
match the runtime extension (`python/main.py` for `runtime: python`).

## What happens on import

1. `ayu_plugins::package::inspect_ayup` validates ZIP structure, sizes and paths.
2. `Manifest::validate` checks id/version/entry point/permissions.
3. The UI must show declared permissions with risk levels; nothing is granted
   automatically.
4. Registration only. Execution requires the Python runtime (not implemented
   yet) and an explicit enable action.

## Status

The plugin cannot execute in this build. It is a compatibility fixture and the
reference for the native manifest format. Its `ayurust` import documents the
planned Level 2 API, not an existing SDK.
