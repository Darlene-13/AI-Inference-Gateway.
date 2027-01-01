# AI Inference Gateway

A high-throughput, multi-tenant, model-agnostic gateway and router for LLM inference, designed in Java.

Applications keep using the OpenAI, Anthropic or Google Gemini API format, point it at the gateway, and ask for a **model alias** such as `fast` or `smart`. The gateway decides which hosted or self-hosted model serves the request, enforces rate limits and budgets, caches what is safe to cache, survives provider failures, and records what every request cost.

> **Status: early development.** This README and [`docs/design`](docs/design/) describe the target system. See [current progress](#current-progress) for what exists today.

## Why a gateway

| Without a gateway | With the gateway |
|---|---|
| Every app integrates each provider's API | Keep one SDK and reach every model |
| Changing model means changing code | Change an alias in configuration |
| A provider outage is your outage | Health-aware routing and fallback |
| One noisy team uses up the shared quota | Limits per tenant, organisation, team and key |
| The bill arrives at the end of the month | Cost per request, live budgets, spend by team and model |
| Identical prompts are paid for repeatedly | Exact caching, with optional semantic caching |

## What makes it different

Good gateways already exist, and supporting many models is no longer unusual. This project focuses on the parts that are hard to add later:

- **Open multi-tenancy:** tenants, organisations, teams and keys are part of the open-source core
- **Auditable cost:** every attempt is recorded, estimates are labelled, and totals are reconciled with invoices
- **Budgets that hold:** cost is reserved before the call, so parallel requests cannot slip past a limit
- **No silent translation loss:** unsupported fields produce a clear error or another target
- **Java-native:** built for teams that already run JVM services

These are goals to be proven by tests. The [comparison](docs/design/09-comparison.md) covers LiteLLM, Bifrost, Kong and others, including where this project will be weaker.

## Compatibility

Any incoming format can reach any model that supports the requested features.

```mermaid
flowchart LR
    A["OpenAI SDK"] --> G["Gateway"]
    B["Anthropic SDK"] --> G
    C["Google Gemini SDK"] --> G
    G --> D["OpenAI"]
    G --> E["Anthropic"]
    G --> F["Google Gemini"]
    G --> H["Self-hosted<br/>vLLM, Ollama, Ray Serve"]
```

## Tenancy

```mermaid
flowchart LR
    T["Tenant<br/>a customer"] --> O["Organisation<br/>a division"] --> M["Team<br/>an app or group"] --> K["API key<br/>one service"]
```

The tenant is the hard boundary for data, credentials and billing. Limits and budgets apply at every level, and identity comes only from the API key. Tenants use their own provider keys, so each one pays for the models it uses.

## Architecture

The **data plane** serves traffic and holds no durable state, so it scales by adding replicas. The **control plane** manages configuration and is never called while serving a request. The **usage pipeline** is asynchronous, so analytics cannot slow inference down.

```mermaid
flowchart LR
    Clients["Apps, agents, SDKs"] --> LB["Load balancer"]

    subgraph DP["Data plane: stateless replicas"]
        GW["Gateway<br/>auth, limits, cache,<br/>routing, streaming"]
    end

    LB --> GW

    subgraph Targets["Inference targets"]
        Hosted["Hosted APIs<br/>OpenAI, Anthropic, Gemini"]
        Self["Self-hosted<br/>vLLM, Ray Serve, Ollama"]
    end

    GW --> Hosted
    GW --> Self
    GW <--> Redis[("Redis<br/>limits, budgets,<br/>shared cache")]

    subgraph CP["Control plane"]
        Admin["Admin API"] --> PG[("PostgreSQL<br/>tenants, keys,<br/>routes, prices")]
    end

    PG -. "config snapshots" .-> GW

    subgraph UP["Usage pipeline"]
        Kafka[["Kafka"]] --> Worker["Usage worker"] --> CH[("ClickHouse<br/>usage ledger")]
    end

    GW -. "usage events" .-> Kafka
    GW -. "metrics and traces" .-> OTel["OpenTelemetry"]
```

This is the full-scale shape. Development and small deployments need only the gateway, Redis and PostgreSQL. See [when to add each component](docs/design/05-scaling-and-operations.md#grow-in-stages).

## Request flow

The stages are ordered so that cheap rejections happen first and nothing is spent before it is authorised.

```mermaid
flowchart TD
    A["Request"] --> B{"Valid API key?"}
    B -- no --> B1["401"]
    B -- yes --> T["Load tenant, organisation<br/>and team policy"] --> C{"Valid body and<br/>alias allowed?"}
    C -- no --> C1["400, 403 or 404"]
    C -- yes --> D{"Request rate and<br/>concurrency OK?"}
    D -- no --> D1["429 with Retry-After"]
    D -- yes --> E{"Cache hit?"}
    E -- yes --> E1["Return cached answer"] --> U
    E -- no --> F["Estimate tokens and cost"]
    F --> G{"Reserve token quota<br/>and budget"}
    G -- denied --> G1["429 or budget error"]
    G -- reserved --> H["Filter, score and<br/>pick a target"]
    H --> I{"Target has capacity and<br/>circuit is closed?"}
    I -- no --> J{"Another target and<br/>time left?"}
    I -- yes --> K["Call provider"]
    K --> L{"Failed before<br/>first token?"}
    L -- yes --> J
    J -- yes --> H
    J -- no --> J1["Release reservation,<br/>return 503"]
    L -- no --> M["Stream to client"]
    M --> N["Settle actual usage,<br/>store if cacheable"]
    N --> U["Emit usage event"]
```

Two rules matter most:

1. **Reserve, then settle.** Output length is unknown at the start, so the gateway reserves an estimate and corrects it when real usage arrives. Without this, concurrent requests can all pass the same budget check.
2. **No fallback after the first token.** Once a client has received output, switching models would join two different answers together. The stream ends with an explicit error instead.

## Planned features

**Compatible APIs**
- OpenAI, Anthropic and Gemini formats, both from applications and to providers
- Self-hosted models through vLLM, Ollama, Ray Serve and other OpenAI-compatible servers
- Streaming, tools, images and structured output where the model supports them
- Capability checks for tools, vision, structured output and context length before routing

**Multi-tenancy**
- Tenant, organisation, team and key hierarchy with scoped roles
- Isolated data, cache, credentials and usage
- Tenants bring their own provider keys and pay providers directly
- Fair sharing, so one tenant cannot slow the others

**Routing and resilience**
- Priority, weighted, least-cost, lowest-latency and cache-affinity strategies
- Circuit breakers, per-target concurrency limits, deadlines and retry budgets
- Canary and shadow routes for trying new models safely

**Limits and budgets**
- Requests per minute, tokens per minute and concurrent requests
- Hierarchical enforcement: tenant, organisation, team, then API key
- Soft budgets that warn or downgrade, and hard budgets that block

**Caching**
- Exact cache with an in-process layer and a shared Redis layer
- Coalescing, so identical concurrent requests make one provider call
- Opt-in semantic cache with strict tenant isolation

**Usage and cost**
- Input, cached input, cache write, output and reasoning tokens tracked separately
- Versioned prices, so old requests keep the price that applied at the time
- Provider cost, paid by the tenant, kept separate from any service fee
- Data ready for invoicing, which is planned for later
- Cost recorded for every attempt, including failed and cancelled ones
- Reconciliation against provider invoices

**Operations**
- Metrics, traces and structured logs, with prompt content excluded by default
- Hot configuration reload, graceful draining and Kubernetes autoscaling

## Usage and cost tracking

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant G as Gateway
    participant R as Redis
    participant P as Provider
    participant K as Usage pipeline

    C->>G: Chat request, alias "smart"
    G->>G: Estimate input and maximum output cost
    G->>R: Reserve tokens and budget atomically
    R-->>G: Reserved
    G->>P: Translated request
    P-->>G: Token stream
    G-->>C: Token stream
    P-->>G: Final usage counts
    G->>R: Settle: refund or charge the difference
    G-)K: Usage event with tokens, price version and cost
    K->>K: Deduplicate, store, aggregate
```

The design answers questions such as:

- What did each tenant, organisation and team spend today, and on which models?
- How much money did caching save?
- What share of spend went to retries and cancelled requests?
- Which key will exceed its budget at the current rate?

Details: [Usage and cost accounting](docs/design/04-usage-and-cost.md).

## Configuration sketch

Illustrative only. Names may change during implementation.

```yaml
providers:
  ray:
    dialect: openai
    base_url: ${RAY_URL:-http://localhost:8000}
  hosted:
    dialect: anthropic
    base_url: https://api.anthropic.com
    credential: tenant            # each tenant's own encrypted key
  google:
    dialect: gemini
    base_url: https://generativelanguage.googleapis.com
    credential: tenant

models:
  fast:
    strategy: priority
    targets:
      - { provider: ray, model: llama, max_concurrency: 32 }
      - { provider: hosted, model: your-model-id, max_concurrency: 200 }
      - { provider: google, model: your-model-id, max_concurrency: 200 }

tenants:                          # stored in PostgreSQL, shown as YAML for clarity
  acme:
    monthly_budget_usd: 5000
    organisations:
      retail:
        monthly_budget_usd: 2000
        teams:
          search:
            allowed_models: [fast]
            requests_per_minute: 600
            tokens_per_minute: 400000
            monthly_budget_usd: 500
            on_budget_exceeded: block     # or: warn, downgrade
```

Unknown keys are rejected, all problems are reported together, platform secrets come only from the environment or a secret manager, and tenant provider keys are stored encrypted.

## Technology choices

| Concern | Choice | Main reason |
|---|---|---|
| Language | Java 25 LTS | Virtual threads suit many long, mostly idle streams |
| Framework | Spring Boot 4, Spring MVC | Mature ecosystem and simple blocking code |
| Build | Gradle (Kotlin DSL), multi-module | Module boundaries enforced by the build |
| Shared state | Redis | Fast atomic limits and budgets |
| Configuration data | PostgreSQL | Transactions and constraints |
| Usage events | Kafka, added at scale | Buffering and replay |
| Usage analytics | ClickHouse, added at scale | Fast aggregation over many rows |
| Resilience | Resilience4j | Circuit breakers and bulkheads |
| Local cache | Caffeine | High hit rate within bounded memory |
| Telemetry | Micrometer, OpenTelemetry | Vendor-neutral |

Alternatives and trade-offs are in the [decision log](docs/design/06-decisions.md).

## Initial targets

To be confirmed or revised by load tests.

| Measure | Target |
|---|---|
| Added latency before the provider call, p99 | Under 10 ms |
| Added delay per streamed chunk, p99 | Under 2 ms |
| Concurrent streams per replica | 5,000 |
| Data plane availability | 99.95% |
| Usage events lost in a single replica crash | 0 unaccounted for |
| Difference from provider invoices | Under 1% |

## Roadmap

| Phase | Scope | Done when |
|---|---|---|
| 1. Walking skeleton | Gradle modules, config, OpenAI format in and out, streaming, health checks | A self-hosted model streams end to end and client disconnects cancel the call |
| 2. Three formats | Anthropic and Gemini, in and out, with capability checks | Official SDKs pass the shared test cases |
| 3. Tenancy | Tenants, organisations, teams, keys, roles, credentials | All isolation tests pass |
| 4. Usage and cost | Token normalisation, versioned prices, ledger in PostgreSQL | Every attempt has a usage record |
| 5. Limits and budgets | Redis limits, reserve and settle, fair sharing | Concurrent tests cannot overspend a hard budget |
| 6. Resilience and routing | Breakers, retries, fallback, scoring | Killing a provider mid-test stays within the error target |
| 7. Caching | Exact cache, coalescing, then semantic cache | Measured savings with no cross-tenant hits |
| 8. Scale | Kafka, ClickHouse, Kubernetes, load and failure tests | Targets above are measured and published |

Tenancy comes early because it touches every table and key. Cost tracking comes before limits because budgets are only as good as the numbers behind them.

## Development

Requires JDK 25. The Gradle wrapper downloads the right Gradle version.

```bash
./gradlew build
```

### Try it

Needs [Ollama](https://ollama.com) running locally with a small model:

```bash
ollama pull qwen2.5:0.5b
./gradlew :gateway-app:bootRun
```

Then, in another terminal:

```bash
curl -N http://localhost:8080/openai/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model": "fast", "stream": true, "messages": [{"role": "user", "content": "Say hello"}]}'
```

There is no authentication yet, so do not expose the port to a network you do not trust.

### Current progress

Phase 1 is under way. The gateway runs and streams answers over HTTP in the OpenAI format, tried end to end with Ollama. It has one alias, `fast`, which is set in code for now.

| Module | What exists today |
|---|---|
| `gateway-core` | Chat request, stream event and error types, the `Provider` interface, and a router that tries an alias's targets in order |
| `gateway-providers` | An adapter for OpenAI-compatible servers, covering streamed text, tool calls, token usage and error translation, and an echo provider for testing |
| `gateway-http` | The streaming `/openai/v1/chat/completions` endpoint, covering text, tool calls, optional token usage and OpenAI-style errors. Images and non-streaming requests are rejected with a clear error |
| `gateway-app` | The runnable Spring Boot application, which connects the other modules and uses virtual threads |

If a client disconnects, the gateway stops the provider call the next time it tries to send something.

Next in phase 1:

1. Non-streaming replies
2. Providers and aliases from configuration instead of code
3. Health checks
4. Timeouts for stalled streams, and noticing a disconnect while the provider is silent

Phase 2 then starts with the Anthropic format.

## Documentation

| Document | Covers |
|---|---|
| [1. Architecture](docs/design/01-architecture.md) | Modules, provider abstraction, streaming, concurrency |
| [2. Routing and resilience](docs/design/02-routing-and-resilience.md) | Target selection, retries, breakers, fallback |
| [3. Rate limiting and caching](docs/design/03-rate-limiting-and-caching.md) | Algorithms, Redis layout, cache safety |
| [4. Usage and cost](docs/design/04-usage-and-cost.md) | Token accounting, prices, budgets, ledger |
| [5. Scaling and operations](docs/design/05-scaling-and-operations.md) | Capacity, failures, deployment, security, testing |
| [6. Decision log](docs/design/06-decisions.md) | What was chosen, what was rejected, when to revisit |
| [7. API compatibility](docs/design/07-api-compatibility.md) | OpenAI, Anthropic, Gemini and self-hosted formats |
| [8. Multi-tenancy](docs/design/08-multi-tenancy.md) | Hierarchy, isolation, credentials, roles |
| [9. Comparison](docs/design/09-comparison.md) | How this differs from existing gateways |
| [10. Resources](docs/design/10-resources.md) | What to read, in what order, and why |

New here? Read 1, 7 and 8, then use the resources list for the phase you are building.

## License

[Apache License 2.0](LICENSE)
