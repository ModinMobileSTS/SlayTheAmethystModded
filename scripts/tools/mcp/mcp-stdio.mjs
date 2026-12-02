const SUPPORTED_PROTOCOL_VERSIONS = new Set([
  "2025-11-25",
  "2025-06-18",
  "2025-03-26",
  "2024-11-05",
])
const DEFAULT_PROTOCOL_VERSION = "2025-03-26"

const JSONRPC_PARSE_ERROR = -32700
const JSONRPC_INVALID_REQUEST = -32600
const JSONRPC_METHOD_NOT_FOUND = -32601
const JSONRPC_INVALID_PARAMS = -32602
const JSONRPC_INTERNAL_ERROR = -32603

function isPlainObject(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value)
}

export function createMcpStdioServer({
  name,
  version = "1.0.0",
  tools,
  stdin = process.stdin,
  stdout = process.stdout,
  onShutdown,
}) {
  const toolMap = new Map(tools.map((tool) => [tool.name, tool]))
  const inFlight = new Map()
  const cancelledIds = new Set()
  let closed = false
  let buffer = ""

  function send(message) {
    if (closed) return
    stdout.write(`${JSON.stringify(message)}\n`)
  }

  function sendResult(id, result) {
    send({ jsonrpc: "2.0", id, result })
  }

  function sendError(id, code, message, data) {
    const error = data === undefined ? { code, message } : { code, message, data }
    send({ jsonrpc: "2.0", id, error })
  }

  function sendNotification(method, params) {
    send(params === undefined ? { jsonrpc: "2.0", method } : { jsonrpc: "2.0", method, params })
  }

  function handleNotification(message) {
    if (message.method === "notifications/cancelled") {
      const requestId = message.params?.requestId
      if (requestId !== undefined) {
        cancelledIds.add(requestId)
        const controller = inFlight.get(requestId)
        if (controller) controller.abort()
      }
      return
    }
    // notifications/initialized and other unknown notifications require no response.
  }

  function handleToolCall(id, params) {
    if (!isPlainObject(params) || typeof params.name !== "string" || !params.name) {
      sendError(id, JSONRPC_INVALID_PARAMS, "tools/call requires a non-empty tool name")
      return
    }
    const tool = toolMap.get(params.name)
    if (!tool) {
      sendError(id, JSONRPC_INVALID_PARAMS, `Unknown tool: ${params.name}`)
      return
    }
    if (params.arguments !== undefined && !isPlainObject(params.arguments)) {
      sendError(id, JSONRPC_INVALID_PARAMS, "Tool arguments must be a JSON object")
      return
    }

    const args = params.arguments ?? {}
    const progressToken = params._meta?.progressToken
    const controller = new AbortController()
    inFlight.set(id, controller)

    let progressCount = 0
    const progress = async (update) => {
      if (progressToken === undefined || closed || controller.signal.aborted) return
      progressCount += 1
      const detail = typeof update === "string" ? update : JSON.stringify(update)
      sendNotification("notifications/progress", {
        progressToken,
        progress: progressCount,
        message: detail,
      })
    }

    void Promise.resolve()
      .then(() => tool.execute(args, { signal: controller.signal, progress }))
      .then(
        (text) => {
          if (closed || cancelledIds.has(id)) return
          sendResult(id, {
            content: [{ type: "text", text: typeof text === "string" ? text : JSON.stringify(text) }],
            isError: false,
          })
        },
        (error) => {
          if (closed || cancelledIds.has(id)) return
          const message = error instanceof Error ? error.message : String(error)
          sendResult(id, {
            content: [{ type: "text", text: message }],
            isError: true,
          })
        },
      )
      .finally(() => {
        inFlight.delete(id)
        cancelledIds.delete(id)
      })
  }

  function handleRequest(message) {
    const { id, method, params } = message
    switch (method) {
      case "initialize": {
        const requested = isPlainObject(params) ? params.protocolVersion : undefined
        const protocolVersion =
          typeof requested === "string" && SUPPORTED_PROTOCOL_VERSIONS.has(requested)
            ? requested
            : DEFAULT_PROTOCOL_VERSION
        sendResult(id, {
          protocolVersion,
          capabilities: {
            tools: { listChanged: false },
          },
          serverInfo: { name, version },
        })
        return
      }
      case "ping": {
        sendResult(id, {})
        return
      }
      case "tools/list": {
        sendResult(id, {
          tools: tools.map((tool) => ({
            name: tool.name,
            description: tool.description,
            inputSchema: tool.inputSchema,
          })),
        })
        return
      }
      case "tools/call": {
        handleToolCall(id, params)
        return
      }
      case "resources/list": {
        sendResult(id, { resources: [] })
        return
      }
      case "prompts/list": {
        sendResult(id, { prompts: [] })
        return
      }
      default: {
        sendError(id, JSONRPC_METHOD_NOT_FOUND, `Method not found: ${method}`)
      }
    }
  }

  function handleLine(rawLine) {
    const line = rawLine.endsWith("\r") ? rawLine.slice(0, -1) : rawLine
    if (!line.trim()) return

    let message
    try {
      message = JSON.parse(line)
    } catch {
      sendError(null, JSONRPC_PARSE_ERROR, "Parse error")
      return
    }

    if (!isPlainObject(message) || message.jsonrpc !== "2.0" || typeof message.method !== "string") {
      const id = isPlainObject(message) && Object.hasOwn(message, "id") ? message.id : null
      if (id !== undefined) sendError(id, JSONRPC_INVALID_REQUEST, "Invalid Request")
      return
    }

    const hasId = Object.hasOwn(message, "id") && message.id !== undefined
    if (!hasId) {
      handleNotification(message)
      return
    }

    try {
      handleRequest(message)
    } catch (error) {
      const detail = error instanceof Error ? error.message : String(error)
      sendError(message.id, JSONRPC_INTERNAL_ERROR, detail)
    }
  }

  function shutdown() {
    if (closed) return
    closed = true
    for (const controller of inFlight.values()) controller.abort()
    inFlight.clear()
    cancelledIds.clear()
    try {
      onShutdown?.()
    } catch {
      /* best-effort cleanup */
    }
  }

  function start() {
    stdin.setEncoding("utf8")
    stdin.on("data", (chunk) => {
      buffer += chunk
      let newline
      while ((newline = buffer.indexOf("\n")) >= 0) {
        const line = buffer.slice(0, newline)
        buffer = buffer.slice(newline + 1)
        handleLine(line)
      }
    })
    stdin.on("end", () => {
      if (buffer.trim()) {
        const trailing = buffer
        buffer = ""
        handleLine(trailing)
      }
      shutdown()
    })
    stdin.on("close", () => shutdown())
    stdin.resume()
  }

  return { start, shutdown }
}
