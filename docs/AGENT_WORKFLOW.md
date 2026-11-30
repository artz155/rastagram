# Agent worktrees and parallel sessions

The autonomous controller is allowed up to three independent DeepSeek worker
sessions. A worker must own a separate Git worktree and a disjoint file set.

## Create a worktree

```powershell
.\scripts\agent-worktree.ps1 -Name avatar-history
```

The script creates `..\AyuRust-worktrees\avatar-history` on branch
`agent/avatar-history` from `HEAD`. `HEAD` must contain the current checkpoint;
commit the WIP diff first (local commit only, never push).

## Rules

1. One worktree per worker; never run two workers in `C:\AyuRust`.
2. Before starting, declare the files/directories the worker owns. A worker must
   not edit files outside that list.
3. Shared files (`Models.kt`, `AyuBridge.kt`, `NativeAyuBridge.kt`,
   `TelegramRepository.kt`, `ChatViewModel.kt`, `ChatScreen.kt`,
   `MessageBubble.kt`, Rust `lib.rs`/`store.rs`) are serialized: only one
   worktree may touch them at a time. Prefer new files for parallel work.
4. Workers run targeted Gradle/Cargo tasks only. Full regression and APK builds
   happen after integration in the main worktree.
5. No worker pushes. The orchestrator cherry-picks the branch after reviewing
   the diff and running its tests.
6. One emulator at a time (`emulator-5560`). Workers must not start another AVD.
7. Stop a worker if its context/token use grows without a verified diff.

## Shared caches

- Gradle: `GRADLE_USER_HOME=C:\AyuRust\.gradle-home` (build cache is enabled).
- Rust: each worktree gets its own `target` unless `CARGO_TARGET_DIR` is set;
  sharing one target between concurrent Rust builds causes lock contention.
- sccache is not installed. It is only worth adding when several worktrees
  compile the same Rust crates repeatedly; measure before adding it.

## Integration

```powershell
git -C C:\AyuRust cherry-pick <worker-commit>
git -C C:\AyuRust worktree remove C:\AyuRust-worktrees\<name>
```

Resolve shared-file conflicts in the main worktree, rerun the affected tests,
then the full regression suite and one signed APK build.
