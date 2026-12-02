import { Plugin } from "@opencode/plugin"
import type { Info as PluginTool } from "@opencode/plugin/promise/tool"

import {
  commandArgs,
  createHarnessToolkit,
  findHarnessRepoRoot,
  localAdbArgs,
  resolvePythonExecutable,
  type JsonObject,
  type ToolContext,
} from "../../scripts/tools/mcp/sts-harness-core.mjs"

export { localAdbArgs }

// Never discover the global background service here: OpenChamber can host a
// separate server using the same database, but with a different live event bus.
export async function submitNativeShell(sessionID: string, command: string, serverUrl?: string): Promise<void> {
  const flag = (name: string): string | undefined => {
    const inline = process.argv.find((arg) => arg.startsWith(`${name}=`))
    if (inline) return inline.slice(name.length + 1)
    const index = process.argv.indexOf(name)
    return index >= 0 ? process.argv[index + 1] : undefined
  }
  const port = flag("--port")
  const host = flag("--hostname") || "127.0.0.1"
  const url =
    serverUrl ||
    (port
      ? `http://${host === "0.0.0.0" ? "127.0.0.1" : host === "::" ? "[::1]" : host.includes(":") ? `[${host}]` : host}:${port}`
      : "")
  if (!url) {
    throw new Error("Cannot identify this OpenCode server. Configure plugin serverUrl; refusing global service discovery.")
  }
  const headers: Record<string, string> = { "content-type": "application/json" }
  if (process.env.OPENCODE_SERVER_PASSWORD) {
    headers.authorization = `Basic ${Buffer.from(`${process.env.OPENCODE_SERVER_USERNAME || "opencode"}:${process.env.OPENCODE_SERVER_PASSWORD}`).toString("base64")}`
  }
  const infoResponse = await fetch(new URL("/api/info", url), {
    headers,
    signal: AbortSignal.timeout(10_000),
    redirect: "error",
  })
  if (!infoResponse.ok) throw new Error(`Cannot verify current OpenCode server (HTTP ${infoResponse.status})`)
  const info = (await infoResponse.json()) as { pid?: number }
  if (info.pid !== process.pid) {
    throw new Error("Native shell target is not this plugin's OpenCode server; refusing cross-server execution")
  }
  const response = await fetch(new URL(`/api/session/${encodeURIComponent(sessionID)}/shell`, url), {
    method: "POST",
    headers,
    body: JSON.stringify({ command }),
    signal: AbortSignal.timeout(15_000),
    redirect: "error",
  })
  if (!response.ok) throw new Error(`Native shell request failed (HTTP ${response.status})`)
}

export default Plugin.define({
  id: "sts-harness",
  async setup(ctx) {
    const settings = ctx.options as Record<string, unknown>
    // Do not accidentally execute the canonical checkout's harness in a worktree.
    const repoRoot = findHarnessRepoRoot(ctx.location.directory)
    const pythonExecutable = resolvePythonExecutable(settings.pythonExecutable)
    const toolkit = createHarnessToolkit({ repoRoot, pythonExecutable })

    // Command executors do not submit prompts or inherit tool permission checks.
    // An invocation with one explicit device authorizes this fixed operation.
    await ctx.command.transform((editor) => {
      editor.add({
        name: "install-apk",
        description: "编译当前工作区 Debug APK 并覆盖安装到指定设备：/install-apk <deviceSerial>（不调用 AI）",
        execute: async ({ sessionID, prompt }) => {
          if (prompt.files?.length || prompt.agents?.length || prompt.skills?.length) {
            throw new Error("/install-apk does not accept attachments")
          }
          const deviceSerial = prompt.text.trim()
          if (!deviceSerial || /\s/.test(deviceSerial)) {
            throw new Error("Usage: /install-apk <deviceSerial>; exactly one explicit device is required")
          }
          const args = commandArgs("control_game_lifecycle", { action: "install", deviceSerial }, repoRoot)
          // SDK 2.0.18 omits session.shell from ctx.session. Target only this
          // hosting server's endpoint and verify its PID before any side effect.
          const quote = (value: string) => "'" + value.replaceAll("'", "'\\''") + "'"
          if (process.platform === "win32") {
            throw new Error("/install-apk native shell integration currently requires a POSIX shell")
          }
          const command = `cd ${quote(repoRoot)} && exec ` + [pythonExecutable, "-u", ...args].map(quote).join(" ")
          await submitNativeShell(sessionID, command, typeof settings.serverUrl === "string" ? settings.serverUrl : undefined)
        },
      })
    })

    await ctx.tool.transform((editor) => {
      editor.namespace({ name: "sts", description: "SlayTheAmethyst Android harness" })
      for (const tool of toolkit.tools) {
        editor.add({
          name: tool.name,
          description: tool.description,
          input: tool.inputSchema,
          options: { namespace: "sts", permission: tool.permission },
          execute: async (value: JsonObject, context: ToolContext) => ({
            content: await tool.execute(value, context),
          }),
        } as unknown as PluginTool)
      }
    })

    return () => toolkit.dispose()
  },
})
