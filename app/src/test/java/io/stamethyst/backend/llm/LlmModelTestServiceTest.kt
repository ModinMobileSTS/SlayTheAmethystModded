package io.stamethyst.backend.llm

import java.io.File
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class LlmModelTestServiceTest {
    @Test fun responsesProbeParsesNestedOutputMetadataAndUsage() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val body = """
                {
                  "id": "resp_probe_1",
                  "object": "response",
                  "status": "completed",
                  "model": "probe-model",
                  "output": [
                    {
                      "id": "msg_probe_1",
                      "type": "message",
                      "status": "completed",
                      "role": "assistant",
                      "metadata": {"provider": "relay", "nested": {"trace": "ok"}},
                      "content": [
                        {
                          "type": "output_text",
                          "text": "Hello from responses!",
                          "annotations": []
                        }
                      ]
                    }
                  ],
                  "usage": {
                    "input_tokens": 12,
                    "input_tokens_details": {"cached_tokens": 0},
                    "output_tokens": 5,
                    "output_tokens_details": {"reasoning_tokens": 0},
                    "total_tokens": 17
                  }
                }
            """.trimIndent()
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json; charset=utf-8")
                    .body(body)
                    .build(),
            )

            val reply = LlmModelTestService().test(
                OpenAiCompatibleModelConfig(
                    baseUrl = server.url("/v1").toString(),
                    apiKey = "probe-key",
                    modelName = "probe-model",
                    endpoint = LlmEndpoint.RESPONSES,
                ),
            )

            assertEquals("Hello from responses!", reply)
            val request = server.takeRequest()
            assertEquals("/v1/responses", request.url.encodedPath)
        }
    }

    @Test fun proguardRulesRetainJacksonStdImplForReleaseResponsesParsing() {
        val activeRules = readRepositoryFile("app/proguard-rules.pro")
            .lineSequence()
            .map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()

        assertTrue(
            "R8 full mode must keep the @JacksonStdImpl annotation class itself",
            activeRules.any {
                it.matches(Regex("""-keep\b.*\bclass\s+com\.fasterxml\.jackson\.databind\.annotation\.JacksonStdImpl\b.*"""))
            },
        )
        assertTrue(
            "R8 full mode strips @JacksonStdImpl from non-kept Jackson deserializers unless matched by a keep rule",
            activeRules.any {
                it.matches(Regex("""-keep\b.*@com\.fasterxml\.jackson\.databind\.annotation\.JacksonStdImpl\s+class\s+\*.*"""))
            },
        )
    }

    @Test fun bothProtocolsPreserveActualHttpStatusAndProviderReasonThroughSdkWrapping() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            LlmEndpoint.entries.forEach { endpoint ->
                listOf(400, 401, 402, 403, 404, 422, 429, 500).forEach { status ->
                    val body = """{"error":{"message":"Provider rejected probe: $status; echoed probe-key","code":"diagnostic_code"}}"""
                    server.enqueue(MockResponse.Builder().code(status).body(body).build())
                    val error = runCatching {
                        LlmModelTestService().test(OpenAiCompatibleModelConfig(
                            baseUrl = server.url("/v1").toString(), apiKey = "probe-key",
                            modelName = "probe-model", endpoint = endpoint,
                        ))
                    }.exceptionOrNull()

                    assertNotNull("$endpoint / $status must fail", error)
                    val detail = llmSettingsErrorDetail(error!!, "probe-key")
                    assertTrue("$endpoint: $detail", detail.contains("HTTP $status"))
                    assertTrue("$endpoint: $detail", detail.contains("Provider rejected probe: $status"))
                    assertTrue(detail.contains("diagnostic_code"))
                    assertTrue(detail.contains("Request: POST"))
                    assertTrue(detail.contains("proxy=DIRECT"))
                    assertFalse(detail.contains("probe-key"))
                    val request = server.takeRequest()
                    val path = if (endpoint == LlmEndpoint.RESPONSES) "/v1/responses" else "/v1/chat/completions"
                    assertEquals(path, request.url.encodedPath)
                    assertTrue(detail.contains("Request: POST ${server.url(path)}"))
                }
            }
        }
    }

    private fun readRepositoryFile(relativePath: String): String {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, relativePath)
            if (candidate.isFile) {
                return candidate.readText()
            }
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $relativePath from ${System.getProperty("user.dir")}")
    }
}
