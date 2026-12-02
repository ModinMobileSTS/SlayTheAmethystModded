#!/usr/bin/env node
import { pathToFileURL } from "node:url"

import { createMcpStdioServer } from "./mcp-stdio.mjs"
import { createHarnessToolkit, findHarnessRepoRoot } from "./sts-harness-core.mjs"
import { createWorkshopToolkit, findWorkshopRepoRoot } from "./sts-workshop-core.mjs"

function parseArgs(argv) {
  const options = {
    suite: "all",
    repoRoot: undefined,
    pythonExecutable: undefined,
    workshopExecutable: undefined,
  }
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index]
    const next = () => {
      if (index + 1 >= argv.length) throw new Error(`Missing value for ${arg}`)
      index += 1
      return argv[index]
    }
    if (arg === "--suite") options.suite = next()
    else if (arg.startsWith("--suite=")) options.suite = arg.slice("--suite=".length)
    else if (arg === "--repo-root") options.repoRoot = next()
    else if (arg.startsWith("--repo-root=")) options.repoRoot = arg.slice("--repo-root=".length)
    else if (arg === "--python") options.pythonExecutable = next()
    else if (arg.startsWith("--python=")) options.pythonExecutable = arg.slice("--python=".length)
    else if (arg === "--workshop-executable") options.workshopExecutable = next()
    else if (arg.startsWith("--workshop-executable=")) {
      options.workshopExecutable = arg.slice("--workshop-executable=".length)
    } else {
      throw new Error(`Unknown option: ${arg}`)
    }
  }
  if (!["all", "harness", "workshop"].includes(options.suite)) {
    throw new Error(`Unsupported --suite value: ${options.suite} (expected all, harness, or workshop)`)
  }
  return options
}

function detectRepoRoot(suite, explicitRoot) {
  const candidates = explicitRoot ? [explicitRoot] : [process.cwd(), import.meta.dirname]
  const finder = suite === "workshop" ? findWorkshopRepoRoot : findHarnessRepoRoot
  let lastError
  for (const directory of candidates) {
    try {
      return finder(directory)
    } catch (error) {
      lastError = error
    }
  }
  throw lastError
}

export function createStsMcpServer(argv = []) {
  const options = parseArgs(argv)
  const repoRoot = detectRepoRoot(options.suite, options.repoRoot)
  const disposers = []
  const tools = []

  if (options.suite === "all" || options.suite === "harness") {
    const harness = createHarnessToolkit({
      repoRoot,
      pythonExecutable: options.pythonExecutable,
    })
    tools.push(...harness.tools)
    disposers.push(harness.dispose)
  }

  if (options.suite === "all" || options.suite === "workshop") {
    const workshop = createWorkshopToolkit({
      repoRoot,
      executable: options.workshopExecutable,
    })
    tools.push(...workshop.tools)
    disposers.push(workshop.dispose)
  }

  const name =
    options.suite === "harness"
      ? "sts-harness"
      : options.suite === "workshop"
        ? "sts-workshop"
        : "sts-tools"

  return createMcpStdioServer({
    name,
    version: "1.0.0",
    tools,
    onShutdown() {
      for (const dispose of disposers) dispose()
    },
  })
}

export function runCli(argv = process.argv.slice(2)) {
  const server = createStsMcpServer(argv)
  const stop = () => {
    server.shutdown()
    process.exit(0)
  }
  process.once("SIGTERM", stop)
  process.once("SIGINT", stop)
  server.start()
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  runCli(process.argv.slice(2))
}
