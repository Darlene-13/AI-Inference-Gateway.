# 1. Architecture

[Back to README](../../README.md) | Next: [Routing and resilience](02-routing-and-resilience.md)

## What makes this problem unusual

An LLM gateway looks like a reverse proxy, but four properties change the design:

| Property | Consequence |
|---|---|
| Requests last seconds or minutes | Concurrency is the scaling limit, not requests per second |
| Cost varies hugely between requests | Counting requests is not enough, so limits must count tokens and money |
| Cost is known only at the end | Limits need a reservation that is settled later |
| Output is streamed | Errors can happen after a 200 status has been sent |

## Goals and non-goals

**Goals:** OpenAI, Anthropic and Gemini compatible APIs, hosted and self-hosted models, isolation between tenants, low overhead, safe failure, accurate cost, horizontal scaling.

**Non-goals for the first version:** running models, training, agent orchestration, prompt management, and a web dashboard. The gateway should expose good data for a dashboard before owning one.

## Module boundaries

The core contains the rules and depends on nothing external. Everything that talks to the outside world plugs into an interface (a *port*) owned by the core. This is hexagonal architecture.

```mermaid
flowchart TB
    App["gateway-app<br/>wiring and startup"]
    Http["gateway-http<br/>OpenAI, Anthropic and Gemini<br/>formats, SSE"]
    Core["gateway-core<br/>pipeline, routing, limits, cost rules<br/>no framework dependencies"]
    Prov["gateway-providers<br/>dialect adapters"]
    Redis["gateway-redis<br/>limits, budgets, cache"]
    Store["gateway-store<br/>configuration, prices"]
    Usage["gateway-usage<br/>event publishing"]
    Worker["usage-worker<br/>separate process"]

    App --> Http
    App --> Prov
    App --> Redis
    App --> Store
    App --> Usage
    Http --> Core
    Prov --> Core
    Redis --> Core
    Store --> Core
    Usage --> Core
    Worker --> Core
```

**Why:** routing and cost rules can be tested in milliseconds without a network, and a new provider or datastore cannot leak into the rules. **The cost** is some mapping code at the edges.

Start with `core`, `http`, `providers` and `app`. Add the others in the phase that needs them, since empty modules only slow you down.

## Being genuinely model-agnostic

There are two separate ideas, and mixing them up is a common mistake:

- **Dialect:** how to talk to an API. Many servers, including vLLM and Ollama, speak the OpenAI dialect, so one adapter covers many providers.
- **Model capabilities:** what a model can do. This is data in a model catalogue, never an `if` statement on a model name.

```mermaid
flowchart LR
    In["OpenAI, Anthropic or<br/>Gemini request"] --> Canon["Canonical request<br/>messages, tools, parameters,<br/>extensions"]
    Canon --> Check{"Capabilities<br/>satisfied?"}
    Check -- no --> Rej["Skip target, or 400<br/>if none remain"]
    Check -- yes --> OA["OpenAI dialect"]
    Check -- yes --> AN["Anthropic dialect"]
    Check -- yes --> GE["Gemini dialect"]
    OA --> Ev["Canonical events<br/>start, delta, tool call,<br/>usage, end, error"]
    AN --> Ev
    GE --> Ev
    Ev --> Out["Response in the<br/>caller's format"]
```

### The provider port

Each adapter has five responsibilities: translate the request, open the call, decode the stream into canonical events, normalise usage, and classify errors. Adapters do **not** retry, choose targets or calculate cost. If they did, those rules would be duplicated and would drift apart.

Applications can also call the gateway in any of the three formats. See [API compatibility](07-api-compatibility.md).

### Rules for translation

1. **Never drop a parameter silently.** If a target cannot honour a parameter, skip that target or reject the request. Quietly ignoring a JSON schema breaks clients in ways that are hard to trace.
2. **Preserve unknown fields** in an `extensions` area so new provider features work before the gateway models them. Forward them only to a matching dialect.
3. **Use a fast path** when the incoming and outgoing dialects match: change the model name and credentials, observe the usage, and leave the rest alone.
4. **Model content as a list of parts**, such as text, image, tool call and tool result. A single string field cannot represent tools or images.

## Data plane and control plane

Each replica holds an immutable, versioned configuration snapshot in memory. A request uses the same snapshot from start to finish.

```mermaid
sequenceDiagram
    participant A as Admin
    participant C as Control plane
    participant D as PostgreSQL
    participant G as Gateway replica

    A->>C: Update a route
    C->>C: Validate the full configuration
    C->>D: Store as version 42
    C-)G: Notify: version 42 available
    G->>D: Load version 42
    G->>G: Validate, then swap atomically
    Note over G: Requests in flight finish on version 41
    loop Periodically
        G->>D: Poll, in case a notification was missed
    end
```

**Why:** a database outage must not stop inference. Replicas also keep the last good snapshot on disk, so they can restart during an outage. API key revocation uses the same path, so the maximum revocation delay is the polling interval. State that number clearly.

## Concurrency: virtual threads

Each request runs on its own virtual thread with ordinary blocking code. When the code waits for a provider, the JVM releases the underlying operating system thread.

This gives reactive-style scalability without reactive code, with readable stack traces and simple cancellation. JDK 24 removed nearly all cases where `synchronized` pinned a virtual thread ([JEP 491](https://openjdk.org/jeps/491)), which is why the design targets Java 25 LTS over 21.

Virtual threads introduce their own traps:

| Trap | Response |
|---|---|
| No thread pool means no natural limit on load | Explicit concurrency limits globally, per tenant and per target |
| CPU-heavy work occupies the few carrier threads | Bound tokenisation and very large JSON parsing with a small platform-thread pool |
| Large `ThreadLocal` caches multiply by thread count | Avoid them and use scoped values for request context |
| Pooling virtual threads defeats their purpose | Create one per task |

## Streaming

Streaming is where most gateway bugs live. Design it in phase 1, not later.

```mermaid
stateDiagram-v2
    [*] --> Connecting
    Connecting --> AwaitingFirstToken: connected
    Connecting --> Retryable: connection failed
    AwaitingFirstToken --> Retryable: error or timeout
    Retryable --> Connecting: another target, time left
    Retryable --> Failed: nothing left to try
    AwaitingFirstToken --> Streaming: first content sent
    Streaming --> Completed: normal end
    Streaming --> Interrupted: provider error
    Streaming --> Cancelled: client disconnected
    Completed --> Settled
    Interrupted --> Settled
    Cancelled --> Settled
    Failed --> Settled
    Settled --> [*]
```

- **Every path reaches Settled.** Reservations and concurrency slots must be released on success, failure and cancellation.
- **Delay the 200 status** until the first provider event arrives, so early failures can still return a proper error code or fall back.
- **Cancel upstream** when the client disconnects. Abandoned streams can keep costing money. Whether a provider stops billing on disconnect varies, so record such usage as estimated.
- **Respect backpressure.** Reading and writing in one blocking loop means a slow client slows the provider read, with no unbounded buffer. Add a write timeout so a stalled client cannot hold a slot forever.
- **Use separate timeouts:** connect, first token, gap between chunks, and total deadline. One overall timeout either kills healthy long answers or detects dead ones too late.
- **Disable proxy buffering** in front of the gateway, otherwise streaming appears to work but arrives all at once.

## Error model

The canonical error kinds are:

| Kind | Client status | Try another target? | Counts against circuit? |
|---|---|---|---|
| Invalid request | 400 | No | No |
| Model not found | 404 | No | No |
| Rate limited by gateway | 429 | No | No |
| Budget exceeded | 402 or 429, set by policy | No | No |
| Provider rejected credentials | 502 | Yes, and alert | Yes |
| Provider rate limited | 429 or 503 | Yes | No, cool the target down |
| Provider quota or spend exhausted | 503 | Yes | No, disable until reset |
| Provider error 5xx | 502 | Yes | Yes |
| Provider unavailable | 503 | Yes | Yes |
| Provider timeout | 504 | If time remains | Yes |
| Client cancelled | None | No | No |

Clients receive a stable code and a request ID. Raw provider errors go only to logs, because they may contain account details.
