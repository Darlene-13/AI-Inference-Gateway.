# 4. Usage and cost

Previous: [Rate limiting and caching](03-rate-limiting-and-caching.md) | Next: [Scaling and operations](05-scaling-and-operations.md)

The central idea: **enforcement and accounting are different problems.** Enforcement must be fast and can be slightly wrong. Accounting must be right and can be slightly late.

```mermaid
flowchart LR
    subgraph Fast["Enforcement: milliseconds"]
        R[("Redis counters")]
    end
    subgraph Right["Accounting: seconds to minutes"]
        E["Usage events"] --> D["Deduplicate"] --> L[("Usage ledger")]
        L --> A["Rollups and alerts"]
    end
    G["Gateway"] --> R
    G --> E
    L -. "periodic correction" .-> R
    I["Provider invoices"] --> C["Reconciliation"]
    L --> C
    C --> Adj["Adjustment entries"] --> L
```

## Normalising tokens

Providers use similar names for different things. This is the easiest place to be badly wrong:

| Provider | Meaning of the input count |
|---|---|
| Anthropic | `input_tokens` **excludes** cache reads and cache writes. Total input is all three added ([docs](https://platform.claude.com/docs/en/build-with-claude/prompt-caching)) |
| OpenAI | The input count **includes** cached tokens, with details in a breakdown ([docs](https://developers.openai.com/api/docs/guides/prompt-caching)) |
| Gemini | `promptTokenCount` **includes** cached content ([docs](https://ai.google.dev/api/generate-content)). Thinking and tool-use tokens have their own fields. Check against `totalTokenCount` in contract tests |
| Self-hosted | Varies by server and version, and may be missing while streaming |

Applying one formula to both either double-charges cached tokens or misses them. Adapters therefore convert to **categories that never overlap**:

| Category | Notes |
|---|---|
| Uncached input | Full input price |
| Cache read | Usually discounted |
| Cache write | May cost more than normal input and vary by cache lifetime |
| Output | Includes reasoning when the provider bills it as output |
| Reasoning | Informational subset of output, never added again |
| Other units | Images, audio seconds, searches, each with its own unit |

Keep the raw provider usage object with each event. When a mapping bug appears, history can be recalculated.

### Usage in streams

- OpenAI-style APIs send usage in a final chunk only when `stream_options.include_usage` is set. The gateway should always set it, and hide that chunk if the client did not ask for it. The chunk [may never arrive](https://rubydoc.info/github/openai/openai-ruby/OpenAI/Models/Chat/ChatCompletionStreamOptions) if the stream is interrupted.
- Anthropic's `message_delta` usage counts are [cumulative](https://platform.claude.com/docs/en/build-with-claude/streaming), so replace the previous value and never add them.
- If final usage is missing, estimate from the text received and mark the record `estimated`. Never record zero.

## Prices

Prices are data, with history:

| Field | Purpose |
|---|---|
| Provider, model, region, service tier | What the price applies to |
| Token category | Input, cache read, output and so on |
| Context threshold | Some models cost more above a prompt size |
| Price per million units | Stored as an integer number of micro-dollars |
| Effective from, effective to | Price history |
| Version and source | Audit trail |

Rules:

1. **Never change a price row.** Close it and add another.
2. **Store the cost and price version on the event.** Reports must not change when prices do.
3. **A missing price is an alert**, not zero. Block unpriced models where hard budgets apply.
4. **Do not hardcode prices** in the application or documentation.

### Money without rounding errors

Never use floating point for money. With prices as whole micro-dollars per million tokens, the calculation is exact integer arithmetic:

> cost in pico-dollars = tokens x price in micro-dollars per million tokens

For example, 1,200 tokens at $3.00 per million is 1,200 x 3,000,000 = 3,600,000,000 pico-dollars, which is $0.0036. The ledger keeps this precision, and rounding happens only on display. Redis counters use micro-dollars, for the reason given in [Redis design](03-rate-limiting-and-caching.md#redis-design).

### Self-hosted models are not free

If self-hosted cost is recorded as zero, least-cost routing will always choose it and reports will mislead. Two useful figures:

- **Internal rate:** a configured price per token, used for routing and charging teams.
- **Effective cost:** hourly GPU cost divided by tokens actually served. An idle GPU makes this very high, which is exactly what you want to see.

## The usage event

One event is written **per provider attempt**, plus one for each cache hit. A request that failed on one target and succeeded on another has two events with the same request ID.

| Group | Fields |
|---|---|
| Identity | event ID, request ID, attempt number, timestamp |
| Ownership | tenant, organisation, team, key ID, user-supplied tags |
| Routing | alias, provider, model requested, model served, reason chosen |
| Usage | normalised categories, raw usage, `reported` or `estimated` |
| Cost | provider cost, currency, price version, cost avoided. Service fees are calculated later from the ledger |
| Performance | time to first token, duration, tokens per second |
| Outcome | success, error kind, cancelled, cache status |

Prompts and answers are deliberately absent. Usage data is widely read and kept for a long time, so it should not contain private content.

## Not losing events

An in-memory buffer sent to Kafka is fast, but a crash loses it. Writing to a database during each request is safe but slow. The design closes the gap with the reservation:

```mermaid
sequenceDiagram
    participant G as Gateway
    participant R as Redis
    participant K as Kafka
    participant W as Usage worker
    participant S as Sweeper

    G->>R: Reserve, creating an open record
    Note over G: Provider call
    G->>K: Publish usage event
    K-->>G: Acknowledged
    G->>R: Settle and close the record
    K->>W: Deliver, possibly more than once
    W->>W: Deduplicate by event ID
    Note over G,R: If the gateway crashes, the record stays open
    S->>R: Find expired open records
    S->>K: Publish an estimated event with the same event ID
```

- Settlement does not wait for the acknowledgement if Kafka is slow. Budget numbers settle at once, while the record stays open until the event is acknowledged.
- If Kafka is down, events go to a bounded disk spool, and an alert fires as it fills.
- The estimated event uses the **same ID** as the real one, and a reported event replaces an estimate. A late real event is therefore never counted twice.
- If a gateway crash and loss of Redis data coincide, an event can still be lost. Invoice reconciliation is the final safety net.

### A ClickHouse trap

`ReplacingMergeTree` removes duplicates eventually, during background merges. A materialised view runs on each insert, **before** deduplication, so totals can count duplicates. Deduplicate in the worker, and rebuild recent rollups from deduplicated data on a schedule.

## Budgets

| Stage | Example action |
|---|---|
| 50% and 80% | Notify the owner |
| Forecast to exceed | Notify with the projected date |
| 100%, soft | Warn, or downgrade to a cheaper alias |
| 100%, hard | Block new requests and let running ones finish |

Define the budget time zone, normally UTC, and assign a request to the period in which it **started**. Otherwise requests that cross midnight cause disputes.

## Reconciliation

Tenants own their provider accounts, so this needs a report they upload or read-only access they grant. Where available, compare the ledger with provider usage reports daily, grouped by provider, model and day. Investigate differences above 1%. Common causes are missing cancelled requests, incorrect cache categories, a missed price change, and provider keys used outside the gateway. Corrections are new adjustment entries. History is never edited.

## Metrics worth showing

- Cost per **successful** request, by alias
- Spend on failed, retried and cancelled attempts
- Cache savings after embedding and storage costs
- Provider prompt cache hit rate
- Estimated versus reported usage, and average estimation error
- Unpriced requests, which should be zero
