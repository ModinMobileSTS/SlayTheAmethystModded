import type { JsonObject, SharedToolDefinition, ToolContext } from "./sts-harness-core.mjs"

export type WorkshopToolkit = {
  repoRoot: string
  executable: string
  tools: SharedToolDefinition[]
  dispose: () => void
}

export declare function findWorkshopRepoRoot(directory: string): string
export declare function resolveWorkshopExecutable(repoRoot: string, explicitExecutable?: unknown): string
export declare function runWorkshopCli(
  executable: string,
  root: string,
  request: JsonObject,
  timeoutSeconds: number,
  context?: Partial<ToolContext>,
): Promise<JsonObject>
export declare function createWorkshopToolkit(options: {
  repoRoot: string
  executable?: unknown
}): WorkshopToolkit
