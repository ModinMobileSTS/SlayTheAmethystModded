export type JsonObject = Record<string, unknown>

export type ToolContext = {
  signal: AbortSignal
  progress: (update: JsonObject) => Promise<void>
}

export type SharedToolDefinition = {
  name: string
  permission: string
  description: string
  inputSchema: JsonObject
  execute: (input: JsonObject, context?: Partial<ToolContext>) => Promise<string>
}

export type HarnessToolkit = {
  repoRoot: string
  pythonExecutable: string
  tools: SharedToolDefinition[]
  dispose: () => void
}

export declare const LOCAL_ADB_ACTIONS: readonly string[]
export declare const COMMON_PROPERTIES: JsonObject
export declare function findHarnessRepoRoot(directory: string): string
export declare function resolvePythonExecutable(explicitExecutable?: unknown): string
export declare function localAdbArgs(value: JsonObject, repoRoot: string): string[]
export declare function commandArgs(toolName: string, input: JsonObject, repoRoot: string): string[]
export declare function createHarnessToolkit(options: {
  repoRoot: string
  pythonExecutable?: unknown
}): HarnessToolkit
