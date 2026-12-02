import assert from "node:assert/strict"
import { spawn } from "node:child_process"
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs"
import { relative, resolve } from "node:path"
import { after, test } from "node:test"

const repoRoot = resolve(import.meta.dirname, "../../../..")
const pluginLauncher = resolve(repoRoot, ".agents/plugins/sts/server.mjs")

mkdirSync(resolve(repoRoot, "agent-tmp"), { recursive: true })
const tempRoot = mkdtempSync(resolve(repoRoot, "agent-tmp/sts-mcp-test-"))
const artifactBase = relative(repoRoot, tempRoot)
const fakePython = resolve(tempRoot, "fake-python")
const fakeWorkshop = resolve(tempRoot, "fake-workshop")
const slowPidFile = resolve(tempRoot, "slow.pid")

writeFileSync(
  fakePython,
  `#!/usr/bin/env node
const fs = require("node:fs")
const path = require("node:path")
const args = process.argv.slice(2)
if (args[1] === "scripts.tools.local_adb") {
  console.log(JSON.stringify({ argv: args, exitCode: 0 }))
  process.exit(0)
}
const param = (flag) => args[args.indexOf(flag) + 1]
const action = param("--command")
const output = path.resolve(process.cwd(), param("--out-dir") === "agent-tmp/harness-tools" ? ${JSON.stringify(artifactBase)} : param("--out-dir"), action)
fs.mkdirSync(output, { recursive: true })
if (action === "perf-bench") {
  fs.writeFileSync(${JSON.stringify(slowPidFile)}, String(process.pid))
}
setTimeout(() => {
  const resultPath = path.join(output, "result.json")
  fs.writeFileSync(resultPath, JSON.stringify({
    success: true,
    status: "DONE",
    message: action,
    artifacts: { resultJson: resultPath },
    argv: args,
    operations: [{ verbose: true }],
  }))
  console.log("Harness result: " + resultPath)
}, action === "perf-bench" ? 30_000 : 10)
`,
)
chmodSync(fakePython, 0o755)

writeFileSync(
  fakeWorkshop,
  `#!/usr/bin/env node
const fs = require("node:fs")
let text = ""
process.stdin.on("data", chunk => text += chunk)
process.stdin.on("end", () => {
  const input = JSON.parse(text)
  const result = { ...input, files: [{ path: input.outputDir + "/mod.jar", sizeBytes: 5, sha256: "def" }] }
  const emit = value => console.log(JSON.stringify(value))
  if (input.query === "slow") {
    fs.writeFileSync(${JSON.stringify(slowPidFile)}, String(process.pid))
    setTimeout(() => emit({ type: "result", success: true, result }), 30_000)
    return
  }
  emit({ type: "progress", progress: { state: "Resolving" } })
  emit({ type: "result", success: true, result })
})
`,
)
chmodSync(fakeWorkshop, 0o755)

after(() => {
  rmSync(tempRoot, { recursive: true, force: true })
})

function spawnMcpClient(args) {
  const child = spawn(process.execPath, [pluginLauncher, ...args], {
    cwd: repoRoot,
    stdio: ["pipe", "pipe", "pipe"],
  })
  let buffer = ""
  let stderr = ""
  const pending = new Map()
  const notifications = []
  const unmatched = []
  let nextId = 1

  child.stdout.setEncoding("utf8")
  child.stderr.setEncoding("utf8")
  child.stderr.on("data", (chunk) => {
    stderr += chunk
  })
  child.stdout.on("data", (chunk) => {
    buffer += chunk
    let newline
    while ((newline = buffer.indexOf("\n")) >= 0) {
      const line = buffer.slice(0, newline).trim()
      buffer = buffer.slice(newline + 1)
      if (!line) continue
      const message = JSON.parse(line)
      if (Object.hasOwn(message, "id") && message.id !== null && pending.has(message.id)) {
        const resolver = pending.get(message.id)
        pending.delete(message.id)
        resolver(message)
      } else if (!Object.hasOwn(message, "id")) {
        notifications.push(message)
      } else {
        unmatched.push(message)
      }
    }
  })

  function sendRaw(line) {
    child.stdin.write(`${line}\n`)
  }

  function notify(method, params) {
    sendRaw(JSON.stringify(params === undefined ? { jsonrpc: "2.0", method } : { jsonrpc: "2.0", method, params }))
  }

  function request(method, params, explicitId) {
    const id = explicitId ?? nextId++
    return new Promise((resolveResponse, rejectResponse) => {
      const timer = setTimeout(() => {
        pending.delete(id)
        rejectResponse(new Error(`Timed out waiting for response to ${method} (id=${id}). stderr=${stderr}`))
      }, 10_000)
      timer.unref()
      pending.set(id, (msg) => {
        clearTimeout(timer)
        resolveResponse(msg)
      })
      sendRaw(JSON.stringify({ jsonrpc: "2.0", id, method, params }))
    })
  }

  async function close() {
    pending.clear()
    if (child.exitCode === null) {
      child.stdin.end()
      await new Promise((resolveExit) => child.once("close", resolveExit))
    }
  }

  return { child, request, notify, sendRaw, notifications, unmatched, close, getStderr: () => stderr }
}

function isProcessAlive(pid) {
  try {
    process.kill(pid, 0)
    return true
  } catch {
    return false
  }
}

async function waitFor(predicate, timeoutMs = 3_000) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    if (predicate()) return true
    await new Promise((r) => setTimeout(r, 30))
  }
  return false
}

test("harness MCP server handshakes, lists all 12 tools, executes, and enforces guards", async () => {
  const client = spawnMcpClient(["--suite", "harness", "--python", fakePython])
  try {
    const init = await client.request("initialize", {
      protocolVersion: "2025-03-26",
      capabilities: {},
      clientInfo: { name: "test-client", version: "0.0.1" },
    })
    assert.equal(init.result.protocolVersion, "2025-03-26")
    assert.equal(init.result.serverInfo.name, "sts-harness")
    assert.ok(init.result.capabilities.tools)

    client.notify("notifications/initialized")
    const ping = await client.request("ping")
    assert.deepEqual(ping.result, {})

    const listed = await client.request("tools/list")
    const expectedNames = [
      "local_adb",
      "get_game_status",
      "control_game_lifecycle",
      "collect_game_diagnostics",
      "run_gameplay_scenario",
      "manage_game_probe_agent",
      "execute_game_console_command",
      "inspect_or_reload_game_class",
      "decompile_installed_game_classes",
      "manage_enabled_mods",
      "run_game_performance_tests",
      "test_steam_cloud_sync",
    ]
    assert.deepEqual(
      listed.result.tools.map((t) => t.name),
      expectedNames,
    )
    for (const tool of listed.result.tools) {
      assert.equal(tool.inputSchema.type, "object")
      assert.equal(tool.inputSchema.additionalProperties, false)
      assert.ok(Array.isArray(tool.inputSchema.required))
    }

    // local_adb structured action
    const adbRes = await client.request("tools/call", {
      name: "local_adb",
      arguments: { action: "status" },
    })
    assert.equal(adbRes.result.isError, false)
    const adbEnvelope = JSON.parse(adbRes.result.content[0].text)
    assert.equal(adbEnvelope.exitCode, 0)
    assert.deepEqual(JSON.parse(adbEnvelope.stdout).argv, ["-m", "scripts.tools.local_adb", "status"])

    // screenshot with progress token
    const shotRes = await client.request("tools/call", {
      name: "collect_game_diagnostics",
      arguments: { action: "screenshot", outDir: artifactBase },
      _meta: { progressToken: "tok-1" },
    })
    assert.equal(shotRes.result.isError, false)
    const shotPayload = JSON.parse(shotRes.result.content[0].text)
    assert.equal(shotPayload.success, true)
    assert.equal(shotPayload.message, "screenshot")
    assert.equal(shotPayload.result.operations, undefined)
    assert.ok(client.notifications.some((n) => n.method === "notifications/progress" && n.params.progressToken === "tok-1"))

    // install rejects missing/auto deviceSerial with isError: true
    const badInstall = await client.request("tools/call", {
      name: "control_game_lifecycle",
      arguments: { action: "install", deviceSerial: "auto", outDir: artifactBase },
    })
    assert.equal(badInstall.result.isError, true)
    assert.match(badInstall.result.content[0].text, /explicit user-approved deviceSerial/)

    // path traversal rejected with isError: true
    const badPath = await client.request("tools/call", {
      name: "decompile_installed_game_classes",
      arguments: { target: ["com.example.Foo"], outDir: "../escape" },
    })
    assert.equal(badPath.result.isError, true)
    assert.match(badPath.result.content[0].text, /stay inside the repository/)

    // unknown tool returns JSON-RPC invalid params error
    const unknownTool = await client.request("tools/call", { name: "does_not_exist", arguments: {} })
    assert.equal(unknownTool.error.code, -32602)

    // unknown method returns JSON-RPC method not found error
    const unknownMethod = await client.request("nonexistent/method")
    assert.equal(unknownMethod.error.code, -32601)

    // malformed JSON line produces parse error without terminating the server
    client.sendRaw("{not-valid-json")
    assert.ok(await waitFor(() => client.unmatched.some((m) => m.error?.code === -32700)))
    const pingAfter = await client.request("ping")
    assert.deepEqual(pingAfter.result, {})
  } finally {
    await client.close()
  }
})

test("harness MCP server cancels in-flight tool via notifications/cancelled and kills child process", async () => {
  rmSync(slowPidFile, { force: true })
  const client = spawnMcpClient(["--suite", "harness", "--python", fakePython])
  try {
    await client.request("initialize", { protocolVersion: "2025-03-26", capabilities: {}, clientInfo: { name: "t", version: "1" } })
    let resolved = false
    const slowId = 999
    void client
      .request(
        "tools/call",
        { name: "run_game_performance_tests", arguments: { action: "perf-bench", outDir: artifactBase } },
        slowId,
      )
      .then(() => {
        resolved = true
      })
      .catch(() => {})

    assert.ok(await waitFor(() => existsSync(slowPidFile)), "expected fake python slow child to start")
    const childPid = Number(readFileSync(slowPidFile, "utf8").trim())
    client.notify("notifications/cancelled", { requestId: slowId, reason: "user abort" })

    assert.ok(await waitFor(() => !isProcessAlive(childPid)), "expected slow child process to terminate after cancellation")
    const ping = await client.request("ping")
    assert.deepEqual(ping.result, {})
    assert.equal(resolved, false)
  } finally {
    await client.close()
  }
})

test("workshop MCP server lists 3 tools, handles downloads/validation, and cleans up on stdin EOF", async () => {
  rmSync(slowPidFile, { force: true })
  const client = spawnMcpClient(["--suite", "workshop", "--workshop-executable", fakeWorkshop])
  try {
    const init = await client.request("initialize", {
      protocolVersion: "2024-11-05",
      capabilities: {},
      clientInfo: { name: "test-client", version: "0.0.1" },
    })
    assert.equal(init.result.protocolVersion, "2024-11-05")
    assert.equal(init.result.serverInfo.name, "sts-workshop")

    const listed = await client.request("tools/list")
    assert.deepEqual(
      listed.result.tools.map((t) => t.name),
      ["search_mods", "get_mod_details", "download_mod"],
    )

    const search = await client.request("tools/call", {
      name: "search_mods",
      arguments: { query: "中文 Mod", pageSize: 10 },
      _meta: { progressToken: "ws-1" },
    })
    assert.equal(search.result.isError, false)
    assert.equal(JSON.parse(search.result.content[0].text).query, "中文 Mod")
    assert.ok(client.notifications.some((n) => n.method === "notifications/progress" && n.params.progressToken === "ws-1"))

    const badId = await client.request("tools/call", {
      name: "get_mod_details",
      arguments: { publishedFileId: "not-a-uint64" },
    })
    assert.equal(badId.result.isError, true)
    assert.match(badId.result.content[0].text, /uint64/)

    const dl = await client.request("tools/call", {
      name: "download_mod",
      arguments: { publishedFileId: "1605833019", outDir: artifactBase },
    })
    assert.equal(dl.result.isError, false)
    const dlData = JSON.parse(dl.result.content[0].text)
    assert.equal(dlData.fileCount, 1)
    assert.ok(existsSync(dlData.resultJson))

    // Start slow call, then close stdin to ensure server terminates child cleanly on EOF
    client.sendRaw(
      JSON.stringify({
        jsonrpc: "2.0",
        id: 777,
        method: "tools/call",
        params: { name: "search_mods", arguments: { query: "slow" } },
      }),
    )
    assert.ok(await waitFor(() => existsSync(slowPidFile)), "expected slow workshop child to start")
    const slowPid = Number(readFileSync(slowPidFile, "utf8").trim())
    await client.close()
    assert.ok(await waitFor(() => !isProcessAlive(slowPid)), "expected slow workshop child to terminate on stdin EOF")
  } finally {
    await client.close()
  }
})
