# 7. API compatibility

Previous: [Decision log](06-decisions.md) | Next: [Multi-tenancy](08-multi-tenancy.md)

Compatibility has two independent sides:

- **Incoming:** which API format your *applications* speak to the gateway.
- **Outgoing:** which API format the gateway speaks to the *model*.

Supporting both means an app written with the Anthropic SDK can be served by Gemini or by your own vLLM server, without changing its code.

```mermaid
flowchart LR
    subgraph In["Incoming formats"]
        I1["OpenAI"]
        I2["Anthropic"]
        I3["Gemini"]
    end
    I1 --> C["Canonical request<br/>and event stream"]
    I2 --> C
    I3 --> C
    subgraph Out["Outgoing adapters"]
        O1["OpenAI dialect"]
        O2["Anthropic dialect"]
        O3["Gemini dialect"]
    end
    C --> O1
    C --> O2
    C --> O3
    O1 --> P1["OpenAI"]
    O1 --> P2["Self-hosted: vLLM,<br/>Ollama, Ray Serve, others"]
    O2 --> P3["Anthropic"]
    O3 --> P4["Google Gemini"]
```

**Why a canonical middle:** translating directly between every pair needs a converter for each combination. With a shared model, each format is written once for each side.

## Endpoints

| Format | Base path | Main operations | Key sent in |
|---|---|---|---|
| OpenAI | `/openai/v1` | `chat/completions`, `embeddings`, `models`; `responses` later | `Authorization: Bearer` |
| Anthropic | `/anthropic` | `v1/messages`, `v1/messages/count_tokens` | `x-api-key` |
| Gemini | `/gemini` | `v1beta/models/{alias}:generateContent` and `:streamGenerateContent` | `x-goog-api-key` |

- **Separate base paths** avoid collisions. OpenAI and Anthropic, for example, both define `GET /v1/models`.
- Applications send a **gateway** key in these headers, never the provider's key.
- Gemini also permits the key as a URL parameter. Reject this, because URLs end up in logs.
- The model name is always a gateway alias, so `gemini/...:generateContent` may be answered by a different vendor's model.

## Where the formats differ

| Topic | OpenAI Chat Completions | Anthropic Messages | Gemini |
|---|---|---|---|
| System prompt | A message | Top-level `system` | `systemInstruction` |
| Assistant role | `assistant` | `assistant` | `model` |
| Output limit | Optional | Required `max_tokens` | Optional, in `generationConfig` |
| Tool arguments | JSON inside a string | JSON object | JSON object |
| Tool result | `tool` role message | Block in a user message | `functionResponse` part |
| Stream ending | `[DONE]` marker | `message_stop` event | Stream closes |
| Cached input in input count | Included | Excluded | Included |

The last row changes money, not just format. See [normalising tokens](04-usage-and-cost.md#normalising-tokens).

## Rules

1. **Same format on both sides:** use the fast path, changing only the alias and credentials. This gives the best fidelity.
2. **Different formats:** translate through the canonical model.
3. **Cannot be translated:** skip that target. If none remain, return a 400 naming the unsupported field. Never drop it silently.
4. **Errors** use the format the application called with, so its SDK can parse them.
5. **Reasoning signatures** belong to the provider that created them. A conversation containing them must stay with that provider, or have them removed under an explicit policy.

### Use native APIs, not vendor compatibility layers

Several vendors offer an OpenAI-compatible endpoint, which makes a single adapter tempting. Anthropic says its layer is [not considered a long-term or production-ready solution](https://platform.claude.com/docs/en/api/openai-sdk) for most uses: prompt caching is unsupported and most unsupported fields are ignored without an error. Gemini also has [one](https://ai.google.dev/gemini-api/docs/openai). The gateway uses each vendor's native API and treats these layers as a quick test path only.

## Self-hosted models

Most inference servers speak the OpenAI format, and some offer others too. [Ollama](https://docs.ollama.com/api/anthropic-compatibility), for example, also accepts the Anthropic format. "Compatible" still varies between servers and versions, so each target has a **profile**, stored as data:

| Profile field | Example question |
|---|---|
| Features | Does it support tools, images, JSON schema? |
| Limits | What is the real context window as deployed? |
| Usage | Does it report usage while streaming? |
| Health | Which endpoint shows readiness and queue depth? |
| Cost | What is the internal rate per token? |

A new server that follows the format needs configuration only. A new **format** needs a new adapter.

## Proving it

- One shared set of recorded cases runs against every incoming and outgoing pair: text, streaming, tools, images, errors, usage and cut-off streams.
- The official OpenAI, Anthropic and Google SDKs run against the gateway in CI, since real clients reveal differences that hand-written requests miss.
- The project publishes a compatibility matrix generated from those tests, including what is **not** supported.
