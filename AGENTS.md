# AyuRust agent instructions

## Release publication is part of the build

Every successful release must end with a GitHub Release in the existing private
repository `artz155/rastagram`. The release must contain the three signed APKs
and, when present, the debug-channel update.

### Build the triple

```powershell
.\scripts\build-release.ps1 -Bump patch -Abi universal
.\scripts\build-release.ps1 -Bump none -Abi arm64-v8a
.\scripts\build-release.ps1 -Bump none -Abi x86_64
.\scripts\organize-releases.ps1
.\scripts\publish-github-release.ps1
```

`build-release.ps1` publishes automatically after the third ABI is present;
`publish-github-release.ps1` creates/pushes the `v<version>` tag, creates or
updates the GitHub Release, generates a changelog since the previous version
tag, uploads the APKs, deletes stale assets, downloads every uploaded asset and
compares its SHA-256, then prints the release URL. `-NoPublish` is only for
local diagnostics and must not be used for a release the owner is meant to test.

### Invariants

- Keep `applicationId = com.ayurust.app` and the existing signing key. Changing
  either turns the update into a different install and loses the Telegram
  session. Debug builds use `com.ayurust.app.debug` and live in a separate data
  directory; the separate debug update is `Desktop\AyuRust-debug-update`.
- Never publish keystores, `keystore.properties`, tokens, PATs, Telegram
  sessions, auth keys, phone numbers or message contents. The GitHub token comes
  from the existing `gh` login / Git Credential Manager and is never logged.
- Do not change repository privacy.
- APK assets use ASCII names: `<version>-uni.apk`, `<version>-arm.apk`,
  `<version>-x86.apk`, `<version>-debug-update.apk`. Local release folder names
  stay `<version> uni.apk` etc.
- A release is not complete until the publisher has verified all assets and
  printed the direct release URL. Report that URL to the owner.

### Current release

`v0.1.10` — `https://github.com/artz155/rastagram/releases/tag/v0.1.10`
