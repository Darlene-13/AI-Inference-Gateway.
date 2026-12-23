# 5. Scaling and operations

Previous: [Usage and cost](04-usage-and-cost.md) | Next: [Decision log](06-decisions.md)

## Capacity: think in concurrent streams

Little's Law: concurrent requests = arrival rate x average duration.

| Requests per second | Average duration | Concurrent streams | Replicas at 5,000 each, plus 40% headroom |
|---|---|---|---|
| 50 | 10 s | 500 | 1, but run 3 for availability |
| 500 | 10 s | 5,000 | 2, but run 3 |
| 2,000 | 10 s | 20,000 | 6 |
| 2,000 | 30 s | 60,000 | 17 |

The last two rows have the same request rate and very different needs. If providers slow down, your concurrency rises even though traffic has not.

What runs out first is usually one of these:

- **Memory:** at an assumed 100 KB per stream, 5,000 streams need about 500 MB before cache and heap overhead. Large prompts dominate, so limit body size and release request bodies early.
- **Sockets:** each stream uses about two file descriptors. The default Linux ephemeral port range allows roughly 28,000 connections from one source IP to one destination address and port. HTTP/2 multiplexing helps.
- **CPU:** TLS, JSON and tokenisation. Profile before optimising.
- **Provider quota:** often the real ceiling, and more replicas will not raise it.

## Grow in stages

Do not run Kafka and ClickHouse for ten requests per second.

```mermaid
flowchart LR
    S1["Stage 1<br/>Gateway, Redis,<br/>PostgreSQL"] --> S2["Stage 2<br/>3+ replicas,<br/>Redis with failover"] --> S3["Stage 3<br/>Kafka and<br/>ClickHouse"] --> S4["Stage 4<br/>Multiple regions"]
```

| Move to | When |
|---|---|
| Stage 2 | Others depend on the service |
| Stage 3 | Ledger writes or reports strain PostgreSQL, or several systems need the events |
| Stage 4 | Users need lower latency, data residency or regional failover |

In stage 1, the usage publisher writes batches directly to PostgreSQL, with a unique event ID to remove duplicates. The interface stays the same, so moving to Kafka later does not affect the core.

**Multiple regions:** avoid a global Redis call per request. Give each region a share of every budget and rebalance the shares in the background. The trade-off is that a region may refuse requests while another still has budget left.

## Deployment

```mermaid
flowchart TB
    Net["Internet"] --> LB["Load balancer<br/>TLS, long idle timeout,<br/>no buffering"]
    LB --> P1
    LB --> P2
    LB --> P3
    subgraph K8s["Kubernetes"]
        subgraph Z1["Zone A"]
            P1["Gateway"]
        end
        subgraph Z2["Zone B"]
            P2["Gateway"]
        end
        subgraph Z3["Zone C"]
            P3["Gateway"]
        end
        W["Usage workers"]
        AS["Autoscaler<br/>active streams"]
    end
    AS -.-> P1
    AS -.-> P2
    AS -.-> P3
    P1 --> D[("Redis, PostgreSQL,<br/>Kafka, ClickHouse")]
    P2 --> D
    P3 --> D
    W --> D
```

- **Scale on active streams**, not CPU. Replicas waiting on providers can be full while CPU looks idle.
- **Scale down slowly.** Existing streams do not move to new replicas, and removing a replica means draining it.
- **Drain properly:** fail readiness, wait for the load balancer to notice, refuse new work, let streams finish, flush usage events, exit. The Kubernetes grace period must be longer than the longest allowed stream.
- **Readiness must not depend on providers or Redis.** If it did, a shared outage would remove every replica at once and turn degraded service into none.
- **JVM:** start with generational ZGC for short pauses, compare it with G1 under load, and leave memory outside the heap for network buffers.

## Failure modes

| Failure | Expected behaviour |
|---|---|
| One provider fails | Breakers open and traffic moves to fallbacks |
| All targets for an alias fail | Fast 503 with a clear reason |
| Redis fails | Local limits, exact cache limited to in-process, hard budgets follow policy |
| PostgreSQL fails | Serving continues on the current snapshot, admin changes stop |
| Kafka fails | Events spool to disk, serving continues |
| ClickHouse fails | Events wait in Kafka, reports are delayed |
| A replica crashes | Its streams break, leases expire, the sweeper accounts for usage |
| Bad configuration | Validation rejects it and the previous version stays active |
| Sudden traffic spike | Excess load is shed quickly, low priority first |

Each row should become an automated test.

## Observability

**Service level indicators:** availability excluding client errors, gateway overhead, time to first token, and usage pipeline delay. Always report gateway overhead **separately** from provider time, or you will be blamed for every slow model.

| Signal | Contents |
|---|---|
| Metrics | Rates, errors, active streams, first-token time, tokens, breaker state, cache hits, limit rejections |
| Traces | One span per pipeline stage and provider attempt |
| Logs | Structured, with request ID, and no prompts or credentials |

- Follow the OpenTelemetry GenAI conventions, now kept in [their own repository](https://github.com/open-telemetry/semantic-conventions-genai). Pin a version, because names can change.
- **Do not use key, user or request IDs as metric labels.** Each new value creates new time series and can overwhelm the metrics store. Per-key questions belong to the usage ledger.
- Alert on error budget burn rate, not on individual errors.

## Security

| Risk | Control |
|---|---|
| Stolen gateway key | High-entropy keys stored only as hashes, with expiry, scopes, rotation and fast revocation |
| Exposed provider credentials | Secret manager, never logged, never returned |
| Server-side request forgery | Validate every provider URL and restrict outbound access. Tenant-supplied URLs need [extra controls](08-multi-tenancy.md#provider-credentials) |
| Cross-tenant leakage | [Isolation at every layer](08-multi-tenancy.md#isolation-layer-by-layer), with tests |
| Prompt data exposure | Content logging off by default, opt-in with redaction and short retention |
| Runaway spending | Hard budgets, output caps and anomaly alerts |
| Memory exhaustion | Limits on body size, header size, message count and stream duration |
| Admin misuse | Separate network and authentication, roles and an audit log |

Prompt injection cannot be solved at the gateway. Guardrail hooks can be added before the provider call, but applications must still treat model output as untrusted.

## Testing strategy

| Level | What it proves |
|---|---|
| Unit | Routing, cost and limit rules, using a fake clock |
| Property-based | Invariants: refunds never exceed reservations, token categories never overlap |
| Contract | Every adapter handles the same recorded cases: text, tools, errors, usage, cut-off streams |
| Integration | Redis scripts and SQL against real servers with Testcontainers |
| Concurrency | Many parallel requests cannot exceed a hard budget |
| Load | Capacity and overhead, using a fake provider with realistic streaming delays |
| Soak | Hours of traffic without leaking memory, slots or reservations |
| Failure | Each row in the failure table |

**Load testing traps:**

- Use a fake provider. Real ones are expensive, rate limited and noisy.
- Use an **open** workload model, where arrivals do not wait for responses. A closed model slows down with the server and hides the problem.
- Report percentiles, never only averages.
- Measure the fake provider directly first, then subtract it to find the overhead.
