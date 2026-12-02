import { Plugin } from "@opencode/plugin"
import type { Info as PluginTool } from "@opencode/plugin/promise/tool"

import type { JsonObject, ToolContext } from "../../scripts/tools/mcp/sts-harness-core.mjs"
import { createWorkshopToolkit, runWorkshopCli } from "../../scripts/tools/mcp/sts-workshop-core.mjs"

export { runWorkshopCli }

export default Plugin.define({
  id: "sts-workshop",
  async setup(ctx) {
    const toolkit = createWorkshopToolkit({
      repoRoot: ctx.location.directory,
      executable: ctx.options.executable,
    })

    await ctx.tool.transform((editor) => {
      editor.namespace({
        name: "sts_workshop",
        description:
          "Search Steam Workshop mods, inspect their metadata, and download to this checkout using the launcher's anonymous SteamPipe engine.",
      })
      for (const tool of toolkit.tools) {
        editor.add({
          name: tool.name,
          description: tool.description,
          input: tool.inputSchema,
          options: { namespace: "sts_workshop", codemode: true, permission: tool.permission },
          execute: async (raw: JsonObject, context: ToolContext) => ({
            content: await tool.execute(raw, context),
          }),
        } as unknown as PluginTool)
      }
    })

    return () => toolkit.dispose()
  },
})
