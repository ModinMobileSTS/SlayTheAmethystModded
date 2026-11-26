# amethyst-frame-probe

Bundled mod that provides per-frame timing, an optional in-game bar-chart HUD, and structured JSONL incident output.

## Activation

Enable **Deep performance diagnostics** in developer settings. Collection does not depend on **Performance overlay**; that separate switch only controls HUD visibility. `StsLaunchSpec` adds:

```
-Damethyst.gdx.frame_ring=true
-Damethyst.gdx.frame_ring.budget_ms=<1000/targetFps>
-Damethyst.gdx.frame_hud=<true when Performance overlay is enabled>
```

Nothing runs when `amethyst.gdx.frame_ring` is absent.

## Default-enabled fix (2026-08-22)

**Symptom addressed**: The mod was added to the MTS launch list unconditionally, so on every normal launch it was *enabled* — its `SpireInitializer` ran, the three `@SpirePatch2` hooks in `FrameProbePatches` were installed, and it subscribed to `PostUpdateSubscriber`/`PostRenderSubscriber` — even when deep performance diagnostics was off. The internal `FrameRingBuffer.ENABLED` check only made the probe a no-op; the mod was still loaded, instrumented, and wired into the render/update loop.

**Fix**: The launcher (`ModManager.isFrameProbeEnabled`) now gates the mod behind the same effective condition that `StsLaunchSpec.buildArgs` uses to set `-Damethyst.gdx.frame_ring=true`: deep performance diagnostics enabled **and** the arthas resource pack installed. The mod is no longer added to the launch list (`buildLaunchModSnapshot`, `listMtsLaunchModFiles`) nor reported as enabled in the installed-mod list unless both hold. The internal `FrameRingBuffer.ENABLED` guard in `AmethystFrameProbe` is retained as defense-in-depth.

**Patch class**: `io.stamethyst.backend.mods.ModManager.isFrameProbeEnabled` (launcher-side launch gating).

## Included fixes / components

### 1. `FrameRingBuffer` (gdx-patch layer)
**What it does**: Zero-allocation ring buffer (1800 slots ≈ 20 s at 90 fps) that records every rendered frame unconditionally: `totalNs`, `renderNs`, `guardianNs`, `reclaimNs`, `swapNs`, heap bytes, SpriteBatch flush count, texture-switch count.
**Symptom addressed**: The old `FrameProfiler` was gated behind a 33 ms threshold; frames taking 12–32 ms (perfectly visible to players on a 90 fps target) were silently dropped.
**Patch class**: `com.badlogic.gdx.backends.lwjgl.FrameRingBuffer` (new class in gdx-patch, registered in `ModRuntimeJarConstants` and `StsDesktopJarPatcher`).

### 2. `AmethystFrameProbe` (mod entry point)
**What it does**: Subscribes to BaseMod `PostUpdateSubscriber` / `PostRenderSubscriber`. On each update tick it drains `FrameRingBuffer` and feeds data to `FrameHud` and `IncidentWriter`.
**Symptom addressed**: No integrated drain point existed; data had to be pulled manually via harness scripts.
**Patch class**: `io.stamethyst.frameprobe.AmethystFrameProbe` (SpireInitializer).

### 3. `FrameHud` (in-game bar chart)
**What it does**: When `amethyst.gdx.frame_hud=true`, renders a 180-bar scrolling chart (bottom-left corner) coloured green/yellow/red relative to the configured budget. Collection and incident output continue when the HUD is hidden.
**Symptom addressed**: The old 1 Hz overlay could not show individual frame spikes, while requiring a visible overlay prevented headless diagnostics collection.
**Patch class**: `io.stamethyst.frameprobe.FrameHud` (no SpirePatch, rendered via PostRenderSubscriber).

Headless allocation update: reuses the frame consumer and percentile scratch buffer, skips HUD-only percentile and snapshot work when the HUD is hidden, throttles visible-HUD calculations, and closes snapshot readers while ignoring unchanged files. This addresses avoidable per-frame arrays, consumers, sorting, file handles, and parsing that increased startup GC pressure during headless benchmark collection. Type: diagnostic performance fix implemented by `FrameHud` and wired by `AmethystFrameProbe`.

### 4. `IncidentWriter` (JSONL output)
**What it does**: Off-render-thread writer. Every frame that exceeds the budget threshold is serialised as one JSONL line to `<outputDir>/frame-probe-incidents.jsonl` (resolved from `amethyst.frame_probe.output_dir`, falling back to `user.dir` so output stays under `sts/` even when `user.dir` is aligned to `sts/steamapps/common/SlayTheSpire`). Previous session file is rotated to `frame-probe-incidents.prev.jsonl`. Fields: `t` (wall clock ms), `frame`, `totalMs`, `renderMs`, `guardianMs`, `reclaimMs`, `swapMs`, `heapMb`, `flushes`, `switches`, plus game context fields from `GameContext` (`room`, `floor`, `act`, `tag`, `action`).
**Symptom addressed**: Old diagnostics required manually parsing `[gdx-frame]` log lines, and aligning the game working directory to `sts/steamapps/common/SlayTheSpire` would otherwise separate `IncidentWriter` output from launcher diagnostics (`RuntimePaths.frameProbeIncidents`).
**Patch class**: `io.stamethyst.frameprobe.IncidentWriter` (background daemon thread) and `io.stamethyst.frameprobe.AmethystFrameProbe` (output directory property resolution).

### 5. `FrameProbePatches` (game-event context hooks)
**What it does**: Three SpirePatch2 hooks write game state into `GameContext.INSTANCE`:
- `CardUsePatch` — records the card ID and frame when a card is played (`tag: card:<id>`).
- `RoomTransitionPatch` — records room class, floor, and act on each `nextRoomTransition`.
- `ActionUpdatePatch` — records the last `AbstractGameAction` subclass that started updating.

**Symptom addressed**: Without game context, a slow frame at ms 4200 tells you nothing; with it you see `"tag":"card:Whirlwind","action":"DamageAllEnemiesAction"` and the root cause is obvious.
**Patch class**: `io.stamethyst.frameprobe.FrameProbePatches` (three independent inner patch classes, each addressing one domain).

## Output format

### RamSaver creation/destruction linkage

With the launcher's default-OFF **RamSaver resource lifecycle debug** switch enabled (unchanged `ramsaver.debug.visual=true`), `FrameHud` adds two narrow action-marker lanes above the timing bars. This addresses both resource creation and deletion being invisible in the performance chart, and avoids confusing resource identity colors with the action type. `RamSaverReleaseEvents` supplies frame IDs and action colors shared with RamSaver's permanent, scrollable upper-left history: **blue creation** on the upper lane, **orange destruction** on the lower lane. Both can occur on one frame. Each completed frame is matched by its recorded ID, not the later update/drain time. Timing heights and green/yellow/red severity remain unchanged. Events distinguish texture upload/deletion, framebuffer build/release and zero-GPU-byte region registration/unlink. Collection remains independent of HUD visibility, and markers do not change frame or incident thresholds. The HUD's own pixel is excluded from visual events. Implemented by `FrameHud`, using the gdx-patch `RamSaverReleaseEvents` bridge; no additional game patch is installed by this component. `FrameHudReleaseTest` covers creation-only/destruction-only/both-action masks, alignment, timing preservation and ring wrap. Device drawing validation is still required.

```jsonl
{"t":1723621842000,"frame":9134,"totalMs":18.342,"renderMs":15.210,"guardianMs":0.012,"reclaimMs":0.188,"swapMs":2.844,"heapMb":398,"flushes":312,"switches":87,"room":"MonsterRoom","floor":3,"act":1,"tag":"card:Whirlwind","action":"DamageAllEnemiesAction"}
```

Parse with `jq` or the `tools/perf-harness` schema at `tools/perf-harness/testdata/baseline-run/metrics.json`.

## Design constraints

- **No threshold in the ring**: every frame is written unconditionally; thresholding happens in `FrameHud`/`IncidentWriter` at read time, not write time.
- **Independent collection and display**: `amethyst.gdx.frame_ring=true` controls collection and incident output; `amethyst.gdx.frame_hud=true` only controls HUD rendering. The old five-property profiler scheme is removed.
- **Render-thread only**: `FrameRingBuffer` has no locks; single writer and reader on the same thread.
- **No patch in a single file per this repo's AGENTS.md rules**: `CardUsePatch`, `RoomTransitionPatch`, and `ActionUpdatePatch` are separate inner classes in `FrameProbePatches.java`, each addressing one distinct domain.
