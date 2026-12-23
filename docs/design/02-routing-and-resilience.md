# 2. Routing and resilience

Previous: [Architecture](01-architecture.md) | Next: [Rate limiting and caching](03-rate-limiting-and-caching.md)

## Routing: filter, score, pick

```mermaid
flowchart LR
    Alias["Alias"] --> All["Configured targets"]
    All --> F["Filter<br/>capability, context size,<br/>region, health, capacity"]
    F --> S["Score<br/>cost, latency, load,<br/>cache affinity"]
    S --> P["Pick<br/>two random candidates,<br/>take the better"]
    P --> T["Target"]
    F -- "none left" --> X["Clear error with<br/>the reasons"]
```

**Filters are hard rules, scores are preferences.** Data residency is a filter: no cost advantage should ever outvote it. Record why each target was removed, since "why did my request go there?" will be the most common support question.

### Strategies

| Strategy | Use when | Watch out for |
|---|---|---|
| Priority | One preferred target with backups | Backups can be unprepared for sudden full load |
| Weighted | Canary releases, splitting quota | Keep a conversation on the same variant |
| Least cost | Batch or non-critical work | Compare total expected cost, not just input price |
| Lowest latency | Interactive use | Everyone rushing to the fastest target makes it slow |
| Cache affinity | Long shared prompts | Popular prefixes create hot spots |

### Why pick from two random candidates

Always choosing the "best" target fails with many replicas: they see the same slightly stale data and all choose the same one. Sampling two and taking the better avoids this herd behaviour with almost no coordination ([Mitzenmacher](https://www.eecs.harvard.edu/~michaelm/postscripts/tpds2001.pdf)).

Load should be measured in outstanding **tokens**, not requests, because one long prompt can outweigh fifty short ones. For latency, use a moving average of time to first token, separated by prompt size bucket.

### Cache affinity

Hosted providers discount cached prompt prefixes, and servers such as vLLM can reuse KV cache. Spreading one conversation across targets loses both benefits. Hash the stable prefix (system prompt and tools), prefer the matching target, and move on when that target is overloaded. This is consistent hashing with bounded loads.

### Self-hosted targets

vLLM publishes `num_requests_waiting` and `kv_cache_usage_perc` ([metrics](https://docs.vllm.ai/en/latest/usage/metrics.html)). Queue depth and KV cache pressure predict slowdowns before latency shows them. Poll them in the background, never during a request, and ignore stale values.

### Later: choosing a model by difficulty

RouteLLM and FrugalGPT show that sending easy prompts to cheaper models can reduce cost. Do this only after you have an evaluation set. Without one, you can measure the savings but not the quality you lost.

## Resilience

The layers have distinct jobs:

```mermaid
flowchart TB
    R["Request with total deadline"] --> G["Global concurrency limit<br/>protects this replica"]
    G --> L["Fallback loop<br/>chooses the next target"]
    L --> RB{"Retry budget<br/>available?"}
    RB -- no --> Fail["Fail fast"]
    RB -- yes --> CB["Circuit breaker<br/>avoids a broken target"]
    CB --> BH["Bulkhead<br/>limits one target's share"]
    BH --> TO["Timeouts<br/>connect, first token, idle"]
    TO --> P["Provider"]
```

The first attempt does not spend retry budget. Only later attempts do.

### Retries

Retries turn a small failure into a large one if they are unlimited. If three layers each make three attempts, one user request can become 27 calls.

- Retry in **one layer only**. Disable automatic retries in provider SDKs and HTTP clients.
- Cap attempts per request, for example at 3 including the first.
- Cap retries across the fleet to a share of traffic, for example 10%. This retry budget is what stops a storm.
- Prefer a different target. If returning to the same one, use exponential backoff with full jitter.
- Never start an attempt that cannot finish before the deadline.
- Remember that generation is not idempotent: a retry may be billed twice. Record both attempts.

### Reading a 429 correctly

Not all 429s are temporary. Anthropic documents that a spend-limit 429 has no `retry-after` header and keeps failing until access resumes ([rate limits](https://platform.claude.com/docs/en/api/rate-limits)). Adapters must separate:

- **Throttled:** cool the target down for the `Retry-After` period, then use it again.
- **Exhausted:** disable the target and alert someone.

### Circuit breakers

- Scope one breaker to each combination of provider, model, region and credential. A provider-wide breaker lets one bad model disable healthy ones.
- Use failure **rate** over a window with a minimum number of calls.
- Count slow first tokens as failures, since a target that hangs is worse than one that errors.
- Do not count client errors or cancellations.
- Keep breakers local to each replica. Sharing state adds a dependency and allows one replica's network problem to disable a provider everywhere.

### Adaptive concurrency

Fixed limits go stale when a provider's capacity changes. Netflix's [concurrency-limits](https://github.com/Netflix/concurrency-limits) adjusts limits from observed latency. Start fixed, then consider adaptive limits based on time to first token. Total duration is a poor signal because it mostly reflects answer length.

### Hedged requests

Sending a duplicate request when the first is slow reduces tail latency ([The Tail at Scale](https://research.google/pubs/the-tail-at-scale/)), but with LLMs you may pay for both. Off by default. If enabled, trigger only after the p95 first-token time and cap it to a few percent of traffic.

### Load shedding

When a replica is full, reject immediately with 503 and `Retry-After`. A long queue only produces answers after clients have given up. Shed batch traffic before interactive traffic, using a priority attached to the API key rather than one the client can claim freely.

## Fallback policy

Fallback changes the model, which can change quality, price and data location. It must therefore be explicit:

- Fallback targets are listed per alias and never inferred.
- The response reports the model that actually served it.
- The reservation is rechecked if the fallback is more expensive.
- Test fallback targets regularly with a small share of real traffic. An unused backup is an untested backup.
