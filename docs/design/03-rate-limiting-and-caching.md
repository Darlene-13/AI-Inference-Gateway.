# 3. Rate limiting and caching

Previous: [Routing and resilience](02-routing-and-resilience.md) | Next: [Usage and cost](04-usage-and-cost.md)

## What to limit

| Limit | Protects against |
|---|---|
| Requests per minute | Floods and runaway loops |
| Tokens per minute | A few enormous requests |
| Concurrent requests | Long streams holding capacity |
| Money per day or month | Surprise bills |

They apply at tenant, organisation, team and key level (see [Multi-tenancy](08-multi-tenancy.md)), and a request must pass **all** of them. Also track usage against the provider quota of each tenant's credential, so you route away before receiving a 429.

## Algorithm

| Algorithm | Verdict |
|---|---|
| Fixed window | Simple, but allows double the limit around a window boundary |
| Sliding log | Exact, but memory grows with traffic |
| Sliding window counter | Good approximation, awkward to refund |
| **Token bucket** | **Chosen:** allows controlled bursts, constant memory, easy to refund |

Monthly budgets are different. They are calendar counters, not buckets, because nobody expects a monthly budget to refill gradually.

## Reserve and settle

```mermaid
flowchart LR
    E["Estimate<br/>input + expected output"] --> R["Reserve atomically<br/>all levels or none"]
    R --> C["Call provider"]
    C --> A["Actual usage"]
    A --> D{"Compared with<br/>estimate?"}
    D -- lower --> RF["Refund the difference"]
    D -- higher --> CH["Charge the difference,<br/>balance may go negative"]
    C -- "replica crashes" --> X["Lease expires"]
    X --> SW["Sweeper settles at the<br/>reserved amount and flags it"]
```

How much output to reserve is a real trade-off:

- **Hard budgets:** reserve the full `max_tokens`. Safe, but may refuse requests that would have fitted. If the client gives no maximum, the gateway sets one from policy.
- **Tokens per minute:** reserve a typical output size learned per alias. Better utilisation, with small overshoot corrected at settlement.

A hard budget is only as strict as its input estimate. Tokenisers differ between models, so include a safety margin and tune it with measured estimation error.

## Redis design

- **Atomic scripts.** Checking and updating in separate calls is a race. Use one Lua script that checks every level, then updates every level.
- **Cluster slots.** In Redis Cluster, all keys in a script must share a slot. Use the tenant ID as the hash tag, for example `{tenant_7}:org:retail:team:search:tpm`. A very large tenant can then become a hot slot, so monitor for it.
- **Redis time.** Calculate refills from the Redis clock, not replica clocks, which drift.
- **Numbers.** Redis Lua uses double-precision numbers, exact only up to 2^53. Keep budget counters in micro-dollars, not smaller units, and round reservations up.
- **Concurrency slots need leases.** A plain counter leaks when a replica crashes. Store each slot with an expiry and renew it while the stream is alive.
- **Idempotent settlement.** Settling the same reservation twice must have no second effect.

### When Redis is unavailable

There is no universally right answer, so make it a policy:

| Limit | Default | Reason |
|---|---|---|
| Requests, tokens, concurrency | Local limits, each replica taking a share | Approximate protection beats an outage |
| Soft budget | Allow and record | Billing catches up later |
| Hard budget | Refuse, or allow a small fixed allowance | The customer asked for a guarantee |

Redis replication is asynchronous, so a failover can lose recent updates. Rebuild budget counters from the usage ledger periodically. The ledger is the source of truth and Redis is a fast approximation.

### Response headers

Return the limit, remaining amount and reset time, plus `Retry-After` on every 429. Add jitter to `Retry-After` so blocked clients do not return at the same instant.

## Caching

```mermaid
flowchart TD
    Q["Request"] --> EL{"Eligible?"}
    EL -- no --> P["Provider"]
    EL -- yes --> L1{"In-process hit?"}
    L1 -- yes --> H["Return"]
    L1 -- no --> L2{"Redis hit?"}
    L2 -- yes --> H
    L2 -- no --> SEM{"Semantic cache<br/>enabled and close match?"}
    SEM -- yes --> H
    SEM -- no --> SF{"Same request<br/>already running?"}
    SF -- yes --> W["Follow the running call"]
    SF -- no --> P
    P --> OK{"Complete and<br/>cacheable?"}
    OK -- yes --> ST["Store with expiry"]
    OK -- no --> NS["Do not store"]
```

This is separate from **provider prompt caching**, which discounts repeated prefixes but still generates a new answer. The gateway cache skips generation entirely. The two work together.

### Exact cache

The key is a hash of everything that can change the answer:

- tenant ID
- alias and routing configuration version
- canonical messages, tools and response format
- every sampling parameter
- cache format version

Forgetting one field causes wrong answers, so build the key from the **whole** canonical request and list only the exclusions, such as `stream` and tracing metadata.

**Eligibility.** By default, cache only requests with temperature 0, or requests that explicitly opt in. Do not store errors, truncated answers, interrupted streams or tool calls. A repeated tool call can repeat a real-world action.

**Streaming.** Store the finished answer and replay it as a stream if the client asked for one.

### Coalescing

When identical eligible requests arrive together, one calls the provider and the rest follow it. The subtle case is the first client disconnecting: the call must belong to the group, not to that client, and be cancelled only when nobody is left. Start with coalescing per replica. Cross-replica locks add complexity for little extra benefit.

### Semantic cache

A semantic cache returns an earlier answer to a *similar* question. It is powerful and risky: "Is this drug safe for adults?" and "Is this drug safe for infants?" can be very close in embedding space.

Off by default. Enable it per alias, only when:

- the use case is narrow, such as product FAQs
- the similarity threshold was chosen using labelled real pairs, not guessed
- system prompt, tools, model and language must match exactly
- multi-turn conversations are excluded, since the last message lacks context
- a sample of hits is reviewed for correctness
- the embedding cost and latency are included when calculating savings

### Tenant isolation

Cache entries are never shared across tenants by default. Sharing can leak content directly, and also through timing: a fast response reveals that someone else asked the same thing. Prompts and answers in Redis are customer data, so apply encryption, expiry and deletion rules to them.

### Accounting for hits

A hit records zero provider cost plus the cost it avoided. Whether a hit counts towards token quota is a product decision. The default here is that it counts as a request but not as tokens.
