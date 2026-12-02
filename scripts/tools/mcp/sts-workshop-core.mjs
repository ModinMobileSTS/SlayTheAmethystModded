import { spawn } from "node:child_process"
import { existsSync, realpathSync } from "node:fs"
import { mkdir, mkdtemp, writeFile } from "node:fs/promises"
import { dirname, isAbsolute, relative, resolve } from "node:path"

const BUILD_COMMAND =
  "flock agent-tmp/ai-agent-gradle.lock ./gradlew --offline :tools:workshop-agent:installDist --console=plain --max-workers=2"

export function findWorkshopRepoRoot(directory) {
  let current = resolve(directory)
  while (!existsSync(resolve(current, "tools/workshop-agent/build.gradle.kts"))) {
    const parent = dirname(current)
    if (parent === current) throw new Error("Cannot locate tools/workshop-agent in this checkout")
    current = parent
  }
  return current
}

function inside(root, path) {
  const rel = relative(root, path)
  return rel !== ".." && !rel.startsWith(`..${process.platform === "win32" ? "\\" : "/"}`) && !isAbsolute(rel)
}

function outputBase(root, value) {
  if (value !== undefined && (typeof value !== "string" || !value.trim())) {
    throw new Error("outDir must be a nonempty repository-relative path")
  }
  const path = resolve(root, value || "agent-tmp/workshop-mods")
  if (!inside(root, path)) throw new Error("outDir must stay inside the repository")
  let existing = path
  while (!existsSync(existing)) existing = dirname(existing)
  if (!inside(realpathSync(root), resolve(realpathSync(existing), relative(existing, path)))) {
    throw new Error("outDir symlink must stay inside the repository")
  }
  return path
}

/** The CLI owns Steam; this adapter only handles schemas, local paths and process lifetime. */
export async function runWorkshopCli(executable, root, request, timeoutSeconds, context) {
  const signal = context?.signal ?? new AbortController().signal
  const progress = typeof context?.progress === "function" ? context.progress : async () => {}
  signal.throwIfAborted()
  return new Promise((resolveResult, reject) => {
    const child = spawn(executable, [], {
      cwd: root,
      detached: process.platform !== "win32",
      stdio: ["pipe", "pipe", "pipe"],
    })
    let buffer = ""
    let stderr = ""
    let protocolError = ""
    let result
    let cancelled = false
    let timedOut = false
    let hardKill
    const kill = (sig) => {
      if (!child.pid) return
      try {
        if (process.platform === "win32") child.kill(sig)
        else process.kill(-child.pid, sig)
      } catch (error) {
        if (error?.code !== "ESRCH") child.kill(sig)
      }
    }
    const stop = () => {
      kill("SIGTERM")
      hardKill ??= setTimeout(() => kill("SIGKILL"), 1500)
      hardKill.unref()
    }
    const abort = () => {
      cancelled = true
      stop()
    }
    const timeout = setTimeout(() => {
      timedOut = true
      stop()
    }, timeoutSeconds * 1000)
    const cleanup = () => {
      clearTimeout(timeout)
      if (hardKill) clearTimeout(hardKill)
      signal.removeEventListener("abort", abort)
    }
    signal.addEventListener("abort", abort, { once: true })
    if (signal.aborted) abort()
    child.stdout.setEncoding("utf8")
    child.stderr.setEncoding("utf8")
    child.stdout.on("data", (data) => {
      buffer += data
      if (buffer.length > 2_000_000) {
        protocolError = "Workshop CLI output exceeded the response limit"
        buffer = ""
        stop()
        return
      }
      let newline
      while ((newline = buffer.indexOf("\n")) >= 0) {
        const line = buffer.slice(0, newline).trim()
        buffer = buffer.slice(newline + 1)
        if (!line) continue
        try {
          const message = JSON.parse(line)
          if (message.type === "result") {
            if (result) throw new Error("Duplicate result")
            result = message
          } else if (message.type === "progress") {
            void progress(message.progress).catch(() => {})
          } else {
            throw new Error("Unknown message type")
          }
        } catch {
          protocolError = "Invalid Workshop CLI response"
          stop()
        }
      }
    })
    child.stderr.on("data", (data) => {
      stderr = (stderr + data).slice(-6000)
    })
    // A CLI that exits before reading stdin reports through close, not an unhandled EPIPE.
    child.stdin.on("error", () => {})
    child.once("error", (error) => {
      cleanup()
      reject(error)
    })
    child.once("close", (code) => {
      cleanup()
      if (cancelled || signal.aborted) return reject(new Error("Workshop operation cancelled"))
      if (timedOut) return reject(new Error(`Workshop operation timed out after ${timeoutSeconds}s`))
      if (protocolError || buffer.trim()) return reject(new Error(protocolError || "Incomplete Workshop CLI response"))
      if (code !== 0 || result?.success !== true) {
        return reject(new Error(String(result?.error || stderr || `Workshop CLI exited ${code} without a successful result`)))
      }
      if (!result.result || typeof result.result !== "object" || Array.isArray(result.result)) {
        return reject(new Error("Missing Workshop CLI result"))
      }
      resolveResult(result.result)
    })
    child.stdin.end(JSON.stringify(request))
  })
}

const common = {
  appId: {
    type: "integer",
    minimum: 1,
    maximum: 4294967295,
    description: "Steam app ID; defaults to Slay the Spire (646570).",
  },
  language: {
    type: "string",
    pattern: "^[a-z_]{2,32}$",
    description: "Steam language, defaults to schinese; e.g. english, tchinese.",
  },
  timeoutSeconds: {
    type: "integer",
    minimum: 1,
    maximum: 7200,
    description: "Operation deadline; defaults to 90 for reads, 900 for downloads.",
  },
}

const itemId = {
  type: "string",
  pattern: "^[1-9][0-9]{0,19}$",
  description: "Exact publishedFileId from search results or a Steam Workshop URL, as a string (not the URL).",
}

export function resolveWorkshopExecutable(repoRoot, explicitExecutable) {
  if (typeof explicitExecutable === "string" && explicitExecutable.trim()) {
    return explicitExecutable
  }
  if (typeof process.env.STS_WORKSHOP_EXECUTABLE === "string" && process.env.STS_WORKSHOP_EXECUTABLE.trim()) {
    return process.env.STS_WORKSHOP_EXECUTABLE
  }
  return resolve(repoRoot, "tools/workshop-agent/build/install/workshop-agent/bin/workshop-agent")
}

export function createWorkshopToolkit({ repoRoot, executable }) {
  const root = findWorkshopRepoRoot(repoRoot)
  const resolvedExecutable = resolveWorkshopExecutable(root, executable)
  const running = new Set()

  const build = (name, action, description, properties, required) => ({
    name,
    permission: `sts_workshop_${name}`,
    description,
    inputSchema: {
      type: "object",
      properties: { ...common, ...properties },
      required,
      additionalProperties: false,
    },
    execute: async (raw, rawContext) => {
      const input = raw && typeof raw === "object" ? raw : {}
      const signal = rawContext?.signal ?? new AbortController().signal
      const progress = typeof rawContext?.progress === "function" ? rawContext.progress : async () => {}
      const timeout = input.timeoutSeconds ?? (action === "download" ? 900 : 90)
      if (typeof timeout !== "number" || !Number.isInteger(timeout) || timeout < 1 || timeout > 7200) {
        throw new Error("Invalid timeoutSeconds")
      }
      if (
        action !== "search" &&
        (typeof input.publishedFileId !== "string" ||
          !/^[1-9][0-9]{0,19}$/.test(input.publishedFileId) ||
          BigInt(input.publishedFileId) > 18446744073709551615n)
      ) {
        throw new Error("publishedFileId must be a positive uint64 decimal string")
      }
      signal.throwIfAborted()
      if (!existsSync(resolvedExecutable)) {
        throw new Error(`Workshop CLI is not built. Run at repository root: ${BUILD_COMMAND}`)
      }
      const { timeoutSeconds: _timeout, outDir, ...args } = input
      const request = { ...args, action }
      let outputDir
      if (action === "download") {
        const base = outputBase(root, outDir)
        await mkdir(base, { recursive: true })
        outputBase(root, base)
        outputDir = await mkdtemp(resolve(base, `${input.publishedFileId}-`))
        request.outputDir = outputDir
      }
      const controller = new AbortController()
      running.add(controller)
      try {
        const result = await runWorkshopCli(resolvedExecutable, root, request, timeout, {
          signal: AbortSignal.any([signal, controller.signal]),
          progress,
        })
        if (outputDir) {
          const resultJson = resolve(outputDir, "result.json")
          await writeFile(resultJson, JSON.stringify(result, null, 2) + "\n")
          // Preserve the complete list on disk for mods with thousands of loose assets.
          const files = Array.isArray(result.files) ? result.files : []
          return JSON.stringify({
            ...result,
            files: files.slice(0, 100),
            fileCount: files.length,
            filesTruncated: files.length > 100,
            resultJson,
          })
        }
        return JSON.stringify(result)
      } catch (error) {
        const message = error instanceof Error ? error.message : String(error)
        throw new Error(outputDir ? `${message}. Partial artifacts: ${outputDir}` : message)
      } finally {
        running.delete(controller)
      }
    },
  })

  const tools = [
    build(
      "search_mods",
      "search",
      "Search public Steam Workshop mods by name/keywords, or browse with an empty query. Returns publishedFileId, title, author, summary, URL and pagination. Uses the launcher's legacy/SSR browse formats without a Steam account; read get_mod_details before downloading an ambiguous match.",
      {
        query: { type: "string", maxLength: 200, description: "Mod name or keywords; empty browses the market." },
        page: { type: "integer", minimum: 1 },
        pageSize: { type: "integer", minimum: 1, maximum: 30, description: "Default 20." },
        sort: {
          type: "string",
          enum: ["totaluniquesubscribers", "trend", "mostrecent", "lastupdated"],
          description: "Default totaluniquesubscribers, matching the launcher's market default.",
        },
        category: {
          type: "string",
          maxLength: 80,
          description: "Steam required tag, e.g. Character, Api, Tools, Qol, Cards; omit for all.",
        },
        days: {
          type: "integer",
          enum: [-1, 1, 7, 30, 90, 180, 365],
          description: "Time window for trend only; -1 means all time, default 7.",
        },
      },
      [],
    ),
    build(
      "get_mod_details",
      "details",
      "Read public Workshop metadata for a publishedFileId: title, description, creator, size, tags, API-reported children, update time and direct/UGC source. Children may be incomplete; collections cannot be downloaded as a mod.",
      { publishedFileId: itemId },
      ["publishedFileId"],
    ),
    build(
      "download_mod",
      "download",
      "Download one Workshop mod to a new local folder using the launcher's workshop-core engine (direct URL or anonymous SteamPipe/UGC). Returns file paths, sizes, SHA-256 and log/metadata paths. Defaults to agent-tmp/workshop-mods/<id>-<unique> and never overwrites previous downloads. Does not install on Android or download dependencies automatically. Requires the JVM CLI build described in .opencode/README.md.",
      {
        publishedFileId: itemId,
        outDir: {
          type: "string",
          description: "Base directory inside this repository; a fresh per-download child directory is created.",
        },
        threads: { type: "integer", minimum: 1, maximum: 32, description: "Concurrent UGC chunks; default 8." },
      },
      ["publishedFileId"],
    ),
  ]

  return {
    repoRoot: root,
    executable: resolvedExecutable,
    tools,
    dispose() {
      for (const controller of running) controller.abort()
    },
  }
}
