import { spawn } from "node:child_process"
import { existsSync, readFileSync, realpathSync } from "node:fs"
import { dirname, isAbsolute, relative, resolve } from "node:path"

const MAX_CAPTURED_OUTPUT = 12_000
const DEFAULT_TIMEOUT_SECONDS = 120
const DEFAULT_LONG_TIMEOUT_SECONDS = 720
// The Python scenario timeout excludes setup, Gradle log export, and cleanup.
// Keep the process alive long enough for those phases to write result.json.
const PROCESS_TIMEOUT_GRACE_SECONDS = 180

export const LOCAL_ADB_ACTIONS = [
  "ensure",
  "status",
  "stop",
  "device-info",
  "package-info",
  "install",
  "list-instrumentation",
  "instrument",
  "screenshot",
  "tap",
  "swipe",
  "keyevent",
  "start-activity",
  "force-stop",
]

export const COMMON_PROPERTIES = {
  deviceSerial: {
    type: "string",
    description:
      "Exact user-approved ADB serial required for install and raw adb/shell commands; must match .env.local in managed mode. Configuration alone is not installation authorization.",
  },
  connectorPort: {
    type: "integer",
    minimum: 1,
    maximum: 65535,
    description: "Optional legacy connector port. Omit with .env.local; managed mode allocates it automatically.",
  },
  timeoutSeconds: {
    type: "integer",
    minimum: 1,
    maximum: 43200,
    description: "Harness operation timeout.",
  },
  pollIntervalSeconds: {
    type: "integer",
    minimum: 1,
    maximum: 60,
  },
  outDir: {
    type: "string",
    description: "Repository-relative artifact base directory.",
  },
}

const TOOL_COMMANDS = {
  get_game_status: ["status"],
  control_game_lifecycle: ["install", "start", "stop", "exit"],
  collect_game_diagnostics: ["doctor", "logs", "screenshot"],
  run_gameplay_scenario: ["smoke", "single-room", "play"],
  manage_game_probe_agent: ["agent-attach", "agent-detach", "agent-list", "agent-status"],
  execute_game_console_command: ["console"],
  inspect_or_reload_game_class: ["hotreload"],
  decompile_installed_game_classes: ["decompil"],
  manage_enabled_mods: ["mods", "set-mods"],
  run_game_performance_tests: ["perf", "startup-cache-profile", "perf-bench"],
  test_steam_cloud_sync: ["steam-cloud-sync"],
}

export function findHarnessRepoRoot(directory) {
  let current = resolve(directory)
  while (true) {
    if (existsSync(resolve(current, "scripts/tools/main.py"))) return current
    const parent = dirname(current)
    if (current === parent) throw new Error(`No harness checkout found above ${directory}`)
    current = parent
  }
}

export function resolvePythonExecutable(explicitExecutable) {
  if (typeof explicitExecutable === "string" && explicitExecutable.trim()) {
    return explicitExecutable
  }
  return process.env.STS_HARNESS_PYTHON || (process.platform === "win32" ? "python" : "python3")
}

function repoPath(value, label, repoRoot) {
  const candidate = resolve(repoRoot, value)
  let existing = candidate
  while (!existsSync(existing)) {
    const parent = dirname(existing)
    if (parent === existing) throw new Error(`${label} cannot be resolved: ${value}`)
    existing = parent
  }
  const target = resolve(realpathSync(existing), relative(existing, candidate))
  const rel = relative(realpathSync(repoRoot), target)
  const outside = rel === ".." || rel.startsWith("../") || rel.startsWith("..\\") || isAbsolute(rel)
  if (outside) throw new Error(`${label} must stay inside the repository: ${value}`)
  return relative(repoRoot, candidate) || "."
}

export function localAdbArgs(value, repoRoot) {
  const action = String(value.action)
  if (!LOCAL_ADB_ACTIONS.includes(action)) throw new Error("Invalid local_adb action")
  const { action: _, ...request } = value
  if (["ensure", "status", "stop"].includes(action)) {
    if (Object.keys(request).length) throw new Error("Lifecycle actions accept only action")
    return ["-m", "scripts.tools.local_adb", action]
  }
  if (action === "install") {
    const serial = request.deviceSerial
    if (
      typeof serial !== "string" ||
      !serial ||
      /^(auto|default|all|\*)$/i.test(serial) ||
      serial.startsWith("-") ||
      /\s/.test(serial)
    ) {
      throw new Error("Installation requires explicit user-approved deviceSerial")
    }
    if (typeof request.apkPath !== "string" || !request.apkPath.trim()) throw new Error("apkPath is required")
    request.apkPath = repoPath(request.apkPath, "apkPath", repoRoot)
  }
  return ["-m", "scripts.tools.local_adb", action, "--request", JSON.stringify(request)]
}

function objectSchema(properties, required = []) {
  return {
    type: "object",
    properties: { ...COMMON_PROPERTIES, ...properties },
    required,
    additionalProperties: false,
  }
}

function addString(args, flag, value) {
  if (typeof value === "string" && value.trim()) args.push(flag, value)
}

function addNumber(args, flag, value) {
  if (typeof value === "number" && Number.isFinite(value)) args.push(flag, String(value))
}

function addBoolean(args, flag, value) {
  if (value === true) args.push(flag)
}

function addRepeated(args, flag, value) {
  if (!Array.isArray(value)) return
  for (const item of value) addString(args, flag, item)
}

function timeoutFor(input, command) {
  const long = ["install", "perf-bench", "startup-cache-profile", "steam-cloud-sync"].includes(command)
  const scenario = command === "single-room" || command === "logs" || (command === "smoke" && input.autoplay === true)
  return typeof input.timeoutSeconds === "number" && input.timeoutSeconds > 0
    ? input.timeoutSeconds
    : long
      ? DEFAULT_LONG_TIMEOUT_SECONDS
      : scenario
        ? 300
        : DEFAULT_TIMEOUT_SECONDS
}

function appendCommon(args, input, repoRoot, command) {
  addString(args, "--device-serial", input.deviceSerial)
  addNumber(args, "--connector-port", input.connectorPort)
  addNumber(args, "--timeout-seconds", timeoutFor(input, command))
  addNumber(args, "--poll-interval-seconds", input.pollIntervalSeconds)
  if (typeof input.outDir === "string" && input.outDir.trim()) {
    args.push("--out-dir", repoPath(input.outDir, "outDir", repoRoot))
  } else {
    args.push("--out-dir", "agent-tmp/harness-tools")
  }
}

function localPath(value, label, repoRoot) {
  return typeof value === "string" && value.trim() ? repoPath(value, label, repoRoot) : ""
}

function deviceRelativePath(value) {
  if (typeof value !== "string" || !value.trim()) return ""
  const normalized = value.replaceAll("\\", "/")
  if (normalized.startsWith("/") || normalized.split("/").includes("..")) {
    throw new Error("cloudSyncRelativePath must stay below sts/ on the device")
  }
  return value
}

function appendLaunchOptions(args, input, repoRoot) {
  addString(args, "--launch-mode", input.launchMode)
  addBoolean(args, "--force-jvm-crash", input.forceJvmCrash)
  addBoolean(args, "--force-runtime-crash", input.forceRuntimeCrash)
  addBoolean(args, "--debug-mode", input.debugMode)
  addBoolean(args, "--autoplay", input.autoplay)
  addString(args, "--autoplay-save-mode", input.autoplaySaveMode)
  addString(args, "--autoplay-mode", input.autoplayMode)
  addBoolean(args, "--no-stop-after-smoke", input.noStopAfterSmoke)
  addBoolean(args, "--disable-card-obtain-effect-ownership-compat", input.disableCardObtainEffectOwnershipCompat)
  addString(args, "--single-room-spec", localPath(input.singleRoomSpec, "singleRoomSpec", repoRoot))
  addString(args, "--single-room-device-spec", input.singleRoomDeviceSpec)
  addString(args, "--single-room-character", input.singleRoomCharacter)
  addString(args, "--single-room-monster", input.singleRoomMonster)
  addString(args, "--single-room-cards", input.singleRoomCards)
  addString(args, "--single-room-entry", input.singleRoomEntry)
  addString(args, "--single-room-dungeon", input.singleRoomDungeon)
  addString(args, "--single-room-seed", input.singleRoomSeed)
}

function resolveHarnessCommand(toolName, input) {
  const allowed = TOOL_COMMANDS[toolName]
  if (!allowed) throw new Error(`Unknown harness tool: ${toolName}`)
  const action = allowed.length === 1 ? allowed[0] : input.action
  if (typeof action !== "string" || !allowed.includes(action)) {
    throw new Error(`Invalid ${toolName} action: ${String(action)}`)
  }
  return action
}

export function commandArgs(toolName, input, repoRoot) {
  const command = resolveHarnessCommand(toolName, input)
  if (command === "install") {
    const serial = typeof input.deviceSerial === "string" ? input.deviceSerial.trim() : ""
    if (!serial || /^(auto|default|all|\*)$/i.test(serial) || serial.startsWith("-") || /\s/.test(serial)) {
      throw new Error("Installation requires an explicit user-approved deviceSerial; automatic selection is forbidden")
    }
  }
  const args = ["-m", "scripts.tools.main", "sts-harness", "--command", command]
  appendCommon(args, input, repoRoot, command)
  return args
}

function terminateProcess(child) {
  if (!child.pid) return
  try {
    if (process.platform === "win32") child.kill("SIGTERM")
    else process.kill(-child.pid, "SIGTERM")
  } catch {
    try {
      child.kill("SIGTERM")
    } catch {
      /* already exited */
    }
  }
  setTimeout(() => {
    try {
      if (process.platform === "win32") child.kill("SIGKILL")
      else process.kill(-child.pid, "SIGKILL")
    } catch {
      /* already exited */
    }
  }, 2_000).unref()
}

async function executeHarness(args, repoRoot, context, pythonExecutable, timeoutSeconds) {
  if (context.signal.aborted) {
    return { exitCode: null, cancelled: true, timedOut: false, stdout: "", stderr: "" }
  }

  await context.progress({ status: "starting", command: args[1] === "scripts.tools.local_adb" ? args[2] : args[4] })
  if (context.signal.aborted) {
    return { exitCode: null, cancelled: true, timedOut: false, stdout: "", stderr: "" }
  }
  const child = spawn(pythonExecutable, args, {
    cwd: repoRoot,
    env: { ...process.env, PYTHONUNBUFFERED: "1" },
    stdio: ["ignore", "pipe", "pipe"],
    detached: process.platform !== "win32",
    windowsHide: true,
  })

  let stdout = ""
  let stderr = ""
  const capture = (current, chunk) => {
    const next = current + chunk.toString("utf8")
    return next.length > MAX_CAPTURED_OUTPUT ? next.slice(-MAX_CAPTURED_OUTPUT) : next
  }
  child.stdout?.on("data", (chunk) => {
    stdout = capture(stdout, chunk)
  })
  child.stderr?.on("data", (chunk) => {
    stderr = capture(stderr, chunk)
  })

  const exit = new Promise((resolveExit, rejectExit) => {
    child.once("error", rejectExit)
    child.once("exit", (code) => resolveExit(code))
  })
  let cancelled = false
  let timedOut = false
  let timer
  const abort = () => {
    cancelled = true
    terminateProcess(child)
  }
  context.signal.addEventListener("abort", abort, { once: true })
  if (context.signal.aborted) abort()
  timer = setTimeout(() => {
    timedOut = true
    terminateProcess(child)
  }, Math.max(DEFAULT_TIMEOUT_SECONDS, timeoutSeconds + PROCESS_TIMEOUT_GRACE_SECONDS) * 1000)

  try {
    const exitCode = await exit
    return { exitCode, cancelled, timedOut, stdout, stderr }
  } catch (error) {
    return { exitCode: null, cancelled, timedOut, stdout, stderr: `${stderr}\n${String(error)}`.trim() }
  } finally {
    if (timer) clearTimeout(timer)
    context.signal.removeEventListener("abort", abort)
  }
}

function resultPathFromOutput(output) {
  // Interactive harness commands can leave their prompt on the same line.
  const matches = [...output.matchAll(/Harness result: ([^\r\n]+)$/gm)]
  return matches.at(-1)?.[1]?.trim() ?? ""
}

function loadResult(resultPath) {
  if (!resultPath || !existsSync(resultPath)) return null
  try {
    const value = JSON.parse(readFileSync(resultPath, "utf8"))
    return value && typeof value === "object" ? value : null
  } catch {
    return null
  }
}

function compactResult(result) {
  if (!result) return null
  const copy = { ...result }
  delete copy.operations
  const cloud = copy.steamCloudSync
  if (cloud && typeof cloud === "object") {
    const pollCount = Array.isArray(cloud.polls) ? cloud.polls.length : 0
    copy.steamCloudSync = { ...cloud, polls: `[${pollCount} poll records; see artifact result.json]` }
  }
  return copy
}

function formatExecution(execution, resultPath) {
  const result = loadResult(resultPath)
  const success = !execution.cancelled && !execution.timedOut && execution.exitCode === 0 && result?.success === true
  const summary = {
    exitCode: execution.exitCode,
    cancelled: execution.cancelled,
    timedOut: execution.timedOut,
    resultJson: resultPath || null,
    success,
    status: execution.cancelled ? "CANCELLED" : execution.timedOut ? "TIMED_OUT" : result?.status ?? "NO_RESULT",
    message: result?.message ?? "",
    artifacts: result?.artifacts ?? {},
    statusSnapshot: result?.statusSnapshot ?? null,
    result: compactResult(result),
  }
  if (execution.stderr.trim()) summary.stderrTail = execution.stderr.slice(-4000)
  if (execution.stdout.trim() && !resultPath) summary.stdoutTail = execution.stdout.slice(-4000)
  return JSON.stringify(summary, null, 2)
}

function normalizeContext(context) {
  return {
    signal: context?.signal ?? new AbortController().signal,
    progress: typeof context?.progress === "function" ? context.progress : async () => {},
  }
}

export function createHarnessToolkit({ repoRoot, pythonExecutable }) {
  const resolvedRoot = findHarnessRepoRoot(repoRoot)
  const python = resolvePythonExecutable(pythonExecutable)
  // Connector device selection and Gradle's ADB operations can affect other sessions.
  // Serialize all harness calls, including calls where the serial is selected automatically.
  let deviceLock = Promise.resolve()
  const running = new Set()

  async function withDeviceLock(signal, work) {
    const previous = deviceLock
    let release
    const current = new Promise((resolveRelease) => {
      release = resolveRelease
    })
    deviceLock = current
    let acquired = false
    try {
      await new Promise((resolveWait, rejectWait) => {
        const abort = () => rejectWait(new Error("Harness call cancelled while waiting for the device"))
        if (signal.aborted) return abort()
        signal.addEventListener("abort", abort, { once: true })
        void previous.then(resolveWait, rejectWait).finally(() => signal.removeEventListener("abort", abort))
      })
      acquired = true
      if (signal.aborted) throw new Error("Harness call cancelled while waiting for the device")
      return await work()
    } finally {
      if (acquired) release()
      else void previous.then(release, release)
    }
  }

  async function runLocked(rawContext, work) {
    const context = normalizeContext(rawContext)
    const controller = new AbortController()
    running.add(controller)
    const combinedSignal = AbortSignal.any([context.signal, controller.signal])
    try {
      return await withDeviceLock(combinedSignal, () =>
        work({ signal: combinedSignal, progress: context.progress }),
      )
    } finally {
      running.delete(controller)
    }
  }

  function buildTool(name, description, inputSchema, configure) {
    return {
      name,
      permission: `sts_${name}`,
      description,
      inputSchema,
      execute: async (rawInput, rawContext) => {
        const value = rawInput && typeof rawInput === "object" ? rawInput : {}
        const args = commandArgs(name, value, resolvedRoot)
        configure(args, value, resolvedRoot)
        const actualCommand = resolveHarnessCommand(name, value)
        const execution = await runLocked(rawContext, (context) =>
          executeHarness(args, resolvedRoot, context, python, timeoutFor(value, actualCommand)),
        )
        const resultPath = resultPathFromOutput(`${execution.stdout}\n${execution.stderr}`)
        return formatExecution(execution, resultPath)
      },
    }
  }

  const tools = [
    {
      name: "local_adb",
      permission: "sts_local_adb",
      description:
        "Manage workspace ADB or perform structured Android operations: device/package info, install an existing repository APK (explicit user-approved deviceSerial; no build), list/run instrumentation (never installs), screenshot, tap/swipe/keyevent, start-activity and force-stop. No arbitrary shell or global ADB. Artifacts go to agent-tmp/local-adb/operations. Device settings come from local configuration.",
      inputSchema: {
        type: "object",
        properties: {
          action: { type: "string", enum: LOCAL_ADB_ACTIONS },
          deviceSerial: COMMON_PROPERTIES.deviceSerial,
          timeoutSeconds: { type: "integer", minimum: 1, maximum: 3600 },
          apkPath: { type: "string", description: "Existing APK inside repository; install only." },
          fastDeploy: {
            type: "boolean",
            description: "Install with --fastdeploy by default; may fall back to a full install.",
          },
          packageName: { type: "string" },
          component: { type: "string", description: "package/activity for start-activity." },
          runner: { type: "string", description: "package/runner for instrument." },
          testClasses: { type: "array", items: { type: "string" }, maxItems: 100 },
          extras: {
            type: "object",
            additionalProperties: { type: "string" },
            description: "Instrumentation -e options; use testClasses instead of class.",
          },
          x: { type: "integer", minimum: 0, maximum: 100000 },
          y: { type: "integer", minimum: 0, maximum: 100000 },
          endX: { type: "integer", minimum: 0, maximum: 100000 },
          endY: { type: "integer", minimum: 0, maximum: 100000 },
          durationMs: { type: "integer", minimum: 0, maximum: 60000 },
          keyCode: { type: "integer", minimum: 0, maximum: 1000 },
        },
        required: ["action"],
        additionalProperties: false,
      },
      execute: async (rawInput, rawContext) => {
        const value = rawInput && typeof rawInput === "object" ? rawInput : {}
        const args = localAdbArgs(value, resolvedRoot)
        const timeout =
          typeof value.timeoutSeconds === "number"
            ? value.timeoutSeconds
            : value.action === "install"
              ? 180
              : DEFAULT_TIMEOUT_SECONDS
        const execution = await runLocked(rawContext, (context) =>
          executeHarness(args, resolvedRoot, context, python, timeout + 30),
        )
        return JSON.stringify(execution)
      },
    },
    buildTool(
      "get_game_status",
      "Inspect the running SlayTheAmethyst process, runtime signal, installed package, and Android device. Use for a status snapshot, not logs or screenshots.",
      objectSchema({}),
      () => {},
    ),
    buildTool(
      "control_game_lifecycle",
      "Explicitly install the debug APK (action: install; requires separate user authorization and an exact deviceSerial), launch the already installed game (start), force-stop it (stop), or request a graceful exit (exit). No arbitrary shell commands.",
      objectSchema(
        {
          action: { type: "string", enum: ["install", "start", "stop", "exit"] },
          launchMode: { type: "string", enum: ["mts_basemod", "mts", "vanilla"] },
          autoplay: { type: "boolean" },
          autoplaySaveMode: { type: "string", enum: ["fresh", "continue"] },
          autoplayMode: { type: "string", enum: ["normal", "single_room"] },
          debugMode: { type: "boolean" },
          forceJvmCrash: { type: "boolean" },
          forceRuntimeCrash: { type: "boolean" },
          skipInstall: { type: "boolean", description: "Deprecated compatibility field; tests never install APKs." },
          singleRoomSpec: { type: "string" },
          singleRoomDeviceSpec: { type: "string" },
          singleRoomCharacter: { type: "string" },
          singleRoomMonster: { type: "string" },
          singleRoomCards: { type: "string" },
          singleRoomEntry: { type: "string", enum: ["first", "boss"] },
          singleRoomDungeon: { type: "string" },
          singleRoomSeed: {
            type: "string",
            pattern: "^-?[0-9]+$",
            description: "Signed 64-bit seed passed as a string to avoid JavaScript number precision loss.",
          },
          disableCardObtainEffectOwnershipCompat: { type: "boolean" },
        },
        ["action"],
      ),
      (args, value, root) => appendLaunchOptions(args, value, root),
    ),
    buildTool(
      "collect_game_diagnostics",
      "Diagnose the Android game environment (action: doctor), collect device/game logs (logs), or capture a device screenshot (screenshot). Returns artifact paths; for a quick process snapshot use get_game_status.",
      objectSchema({ action: { type: "string", enum: ["doctor", "logs", "screenshot"] } }, ["action"]),
      () => {},
    ),
    buildTool(
      "run_gameplay_scenario",
      "Run an Android game smoke check (action: smoke), enter a specified combat room (single-room), or run a game-probe play session (play). Uses the already installed game; never installs or uninstalls APKs. Returns structured artifacts.",
      objectSchema(
        {
          action: { type: "string", enum: ["smoke", "single-room", "play"] },
          launchMode: { type: "string", enum: ["mts_basemod", "mts"] },
          skipInstall: { type: "boolean", description: "Deprecated compatibility field; tests never install APKs." },
          noStopAfterSmoke: { type: "boolean" },
          debugMode: { type: "boolean" },
          autoplay: { type: "boolean" },
          autoplayMode: { type: "string", enum: ["normal", "single_room"] },
          autoplaySaveMode: { type: "string", enum: ["fresh", "continue"] },
          singleRoomSpec: { type: "string" },
          singleRoomCharacter: { type: "string" },
          singleRoomMonster: { type: "string" },
          singleRoomCards: { type: "string" },
          singleRoomEntry: { type: "string", enum: ["first", "boss"] },
          singleRoomDungeon: { type: "string" },
          singleRoomSeed: {
            type: "string",
            pattern: "^-?[0-9]+$",
            description: "Signed 64-bit seed passed as a string to avoid JavaScript number precision loss.",
          },
          agentCommand: { type: "string", enum: ["attach", "detach", "list", "status"] },
          agentSpec: { type: "string" },
          agentPort: { type: "integer", minimum: 1, maximum: 65535 },
          agentDuration: { type: "number", minimum: 0, maximum: 3600 },
        },
        ["action"],
      ),
      (args, value, root) => {
        appendLaunchOptions(args, value, root)
        addString(args, "--agent-command", value.agentCommand)
        addString(args, "--agent-spec", value.agentSpec)
        addNumber(args, "--agent-port", value.agentPort)
        addNumber(args, "--agent-duration", value.agentDuration)
      },
    ),
    buildTool(
      "manage_game_probe_agent",
      "Attach (action: agent-attach), detach (agent-detach), list (agent-list), or inspect (agent-status) a game-probe agent. Attach captures data for agentDuration.",
      objectSchema(
        {
          action: { type: "string", enum: ["agent-attach", "agent-detach", "agent-list", "agent-status"] },
          agentSpec: { type: "string" },
          agentPort: { type: "integer", minimum: 1, maximum: 65535 },
          agentDuration: { type: "number", minimum: 0, maximum: 3600 },
        },
        ["action"],
      ),
      (args, value) => {
        addString(args, "--agent-spec", value.agentSpec)
        addNumber(args, "--agent-port", value.agentPort)
        addNumber(args, "--agent-duration", value.agentDuration)
      },
    ),
    buildTool(
      "execute_game_console_command",
      "Execute one BaseMod DevConsole command in the running game through game-probe. This can change game state; no interactive REPL is available.",
      objectSchema(
        {
          consoleCommand: { type: "string", minLength: 1 },
          agentPort: { type: "integer", minimum: 1, maximum: 65535 },
        },
        ["consoleCommand"],
      ),
      (args, value) => {
        addString(args, "--console-command", value.consoleCommand)
        addNumber(args, "--agent-port", value.agentPort)
      },
    ),
    buildTool(
      "inspect_or_reload_game_class",
      "Redefine a running game class from a repository-local .class file (redefineClassFile), or dump and decompile one live class (target). Use decompile_installed_game_classes for classes from the installed game.",
      objectSchema({
        redefineClassFile: { type: "string" },
        target: { type: "array", items: { type: "string" }, minItems: 1, maxItems: 1 },
        agentPort: { type: "integer", minimum: 1, maximum: 65535 },
      }),
      (args, value, root) => {
        addString(args, "--redefine-class", localPath(value.redefineClassFile, "redefineClassFile", root))
        addRepeated(args, "--target", value.target)
        addNumber(args, "--agent-port", value.agentPort)
      },
    ),
    buildTool(
      "decompile_installed_game_classes",
      "Decompile one or more class targets from the installed Android game into repository-local artifacts. Does not redefine a running class.",
      objectSchema(
        {
          target: { type: "array", items: { type: "string" }, minItems: 1 },
        },
        ["target"],
      ),
      (args, value) => addRepeated(args, "--target", value.target),
    ),
    buildTool(
      "manage_enabled_mods",
      "List the current mod selection (action: mods) or change which mods are enabled (set-mods) using explicit mod tokens, a mod list file, or enable/disable-all flags.",
      objectSchema(
        {
          action: { type: "string", enum: ["mods", "set-mods"] },
          mods: { type: "array", items: { type: "string" } },
          modListFile: { type: "string" },
          enableAllMods: { type: "boolean" },
          disableAllMods: { type: "boolean" },
        },
        ["action"],
      ),
      (args, value, root) => {
        addRepeated(args, "--mods", value.mods)
        addString(args, "--mod-list-file", localPath(value.modListFile, "modListFile", root))
        addBoolean(args, "--enable-all-mods", value.enableAllMods)
        addBoolean(args, "--disable-all-mods", value.disableAllMods)
      },
    ),
    buildTool(
      "run_game_performance_tests",
      "Collect game performance metrics (action: perf), profile startup caching (startup-cache-profile), or run the full performance benchmark (perf-bench). Uses the already installed game; never installs/uninstalls APKs. Returns metrics and artifacts; updating a benchmark baseline requires perfBenchUpdateBaseline.",
      objectSchema(
        {
          action: { type: "string", enum: ["perf", "startup-cache-profile", "perf-bench"] },
          skipInstall: { type: "boolean", description: "Deprecated compatibility field; tests never install APKs." },
          cacheHitRuns: { type: "integer", minimum: 1, maximum: 20 },
          noClearStartupCache: { type: "boolean" },
          perfBenchBaseline: { type: "string" },
          perfBenchUpdateBaseline: { type: "boolean" },
          perfBenchEnableProfiler: { type: "boolean" },
          perfBenchProfilerSeconds: { type: "integer", minimum: 1, maximum: 600 },
          perfBenchCharacter: { type: "string" },
          agentPort: { type: "integer", minimum: 1, maximum: 65535 },
          agentSpec: { type: "string" },
          agentDuration: { type: "number", minimum: 0, maximum: 3600 },
        },
        ["action"],
      ),
      (args, value, root) => {
        appendLaunchOptions(args, value, root)
        addNumber(args, "--cache-hit-runs", value.cacheHitRuns)
        addBoolean(args, "--no-clear-startup-cache", value.noClearStartupCache)
        addString(args, "--perf-bench-baseline", localPath(value.perfBenchBaseline, "perfBenchBaseline", root))
        addBoolean(args, "--update-baseline", value.perfBenchUpdateBaseline)
        addBoolean(args, "--perf-bench-enable-profiler", value.perfBenchEnableProfiler)
        addNumber(args, "--perf-bench-profiler-seconds", value.perfBenchProfilerSeconds)
        addString(args, "--perf-bench-character", value.perfBenchCharacter)
        addNumber(args, "--agent-port", value.agentPort)
        addString(args, "--agent-spec", value.agentSpec)
        addNumber(args, "--agent-duration", value.agentDuration)
      },
    ),
    buildTool(
      "test_steam_cloud_sync",
      "Test Steam Cloud synchronization for the already installed Android game using a test payload, collecting before/poll/final snapshots. May write the test file on the device; never installs/uninstalls APKs.",
      objectSchema({
        skipInstall: { type: "boolean", description: "Deprecated compatibility field; tests never install APKs." },
        cloudSyncRelativePath: { type: "string" },
        cloudSyncPayload: { type: "string" },
        cloudSyncSourceFile: { type: "string" },
        cloudSyncPullIntervalSeconds: { type: "integer", minimum: 1, maximum: 300 },
      }),
      (args, value, root) => {
        addString(args, "--cloud-sync-relative-path", deviceRelativePath(value.cloudSyncRelativePath))
        addString(args, "--cloud-sync-payload", value.cloudSyncPayload)
        addString(args, "--cloud-sync-source-file", localPath(value.cloudSyncSourceFile, "cloudSyncSourceFile", root))
        addNumber(args, "--cloud-sync-pull-interval-seconds", value.cloudSyncPullIntervalSeconds)
      },
    ),
  ]

  return {
    repoRoot: resolvedRoot,
    pythonExecutable: python,
    tools,
    dispose() {
      for (const controller of running) controller.abort()
    },
  }
}
