# 6. Decision log

Previous: [Scaling and operations](05-scaling-and-operations.md) | Next: [API compatibility](07-api-compatibility.md)

Each entry records the choice, its cost, and what would change it. When a decision changes, add an entry and mark the old one superseded.

| # | Decision | Status |
|---|---|---|
| 1 | Java 25 with virtual threads | Accepted |
| 2 | Spring Boot 4 with Spring MVC | Proposed |
| 3 | OpenAI, Anthropic and Gemini compatible public APIs | Accepted |
| 4 | Hexagonal core with provider adapters | Proposed |
| 5 | Redis for limits, with reserve and settle | Proposed |
| 6 | PostgreSQL first, Kafka and ClickHouse later | Proposed |
| 7 | Exact cache by default, semantic cache opt-in | Proposed |
| 8 | Build rather than adopt | Accepted |
| 9 | Multi-tenant from the first schema | Accepted |
| 10 | Tenants bring their own provider keys | Accepted |
| 11 | Invoicing later, metering now | Accepted |

## 1. Java 25 with virtual threads

**Alternatives:** Java 21, reactive Java.

**Reasoning:** Gateway work is mostly waiting on the network, which virtual threads handle well with simple code. Java 25 is an LTS release and includes the JDK 24 fix for `synchronized` pinning.

**Cost:** higher memory use, JVM tuning, and concurrency limits that must be explicit.

**Revisit if:** a required library cannot run on Java 25.

## 2. Spring Boot 4 with Spring MVC

| Option | Strength | Weakness |
|---|---|---|
| **Spring MVC and virtual threads** | Simple, familiar, broad integration | More overhead than a minimal server |
| Spring WebFlux | Mature streaming and backpressure | Reactive code is harder to debug, and one blocking call harms everything |
| Spring Cloud Gateway | Ready-made proxying | Built for routing HTTP, while this needs token accounting and body translation |
| Netty or Vert.x | Highest control and performance ceiling | Much more to build and maintain |
| Helidon or Quarkus | Lean, with good virtual thread support | Smaller ecosystem |

**Reasoning:** provider latency is far larger than framework overhead, so maintainability wins until measurements say otherwise.

**Revisit if:** profiling shows the web layer prevents the latency target. Because the core has no framework dependency, only `gateway-http` would be replaced.

## 3. OpenAI, Anthropic and Gemini compatible public APIs

**Alternative:** accept only the OpenAI format, which is less work.

**Reasoning:** applications built on any of the three SDKs can adopt the gateway by changing the base URL and key. Self-hosted servers mostly use the OpenAI format, so they need no fourth format.

**Cost:** three formats that change outside our control, and translation that is sometimes impossible. A separate canonical model and a shared test suite contain this. See [API compatibility](07-api-compatibility.md).

## 4. Hexagonal core with provider adapters

**Alternatives:** adopt a library such as Spring AI or LangChain4j as the internal abstraction, or use each vendor's SDK.

**Reasoning:** those tools are designed for building applications. A gateway needs raw usage data, exact stream control, preserved unknown fields and its own retry policy. Direct HTTP adapters provide this.

**Cost:** we maintain the adapters. Contract tests are essential.

## 5. Redis for limits, with reserve and settle

**Alternatives:** local limits only (wrong across replicas), PostgreSQL (row contention on busy keys), a dedicated limiter service (another network hop and system to run).

**Reasoning:** Redis scripts are atomic and fast. Bucket4j with Redis is a reasonable start for simple request limits. Checking several levels, refunds and leases will probably need custom scripts.

**Cost:** Redis becomes important infrastructure and needs a clear outage policy.

## 6. PostgreSQL first, Kafka and ClickHouse later

**Reasoning:** the destination is known but the load is not. Starting with one database keeps development simple, and the event interface makes the move straightforward.

**Revisit if:** ledger inserts affect configuration queries, reports become slow, or a second consumer needs the events.

## 7. Exact cache by default, semantic cache opt-in

**Reasoning:** an exact cache repeats a previous answer to the same question. A semantic cache can answer a *different* question incorrectly, and the client cannot tell. That risk must be accepted deliberately, per use case.

## 8. Build rather than adopt

LiteLLM and Envoy-based AI gateways already cover much of this. For a company that needs a gateway quickly, adopting one is often right.

**Reasons to build:** learning how these systems work, a Java-native codebase, open multi-tenancy, and full control of cost accounting. See the [comparison](09-comparison.md). Study the existing projects closely, because their issue trackers are a free list of edge cases.

## 9. Multi-tenant from the first schema

**Alternative:** build for one organisation and add tenants later.

**Reasoning:** tenant identity affects every table, cache key, limit and event. Adding it later means a risky migration and a high chance of leaking data.

**Cost:** more setup and testing early on. A default organisation keeps small customers simple. See [Multi-tenancy](08-multi-tenancy.md).

## 10. Tenants bring their own provider keys

**Alternative:** use the operator's keys and resell usage.

**Reasoning:** the operator avoids model costs, unpaid bills and shared provider quotas. Tenants keep their own provider terms and discounts.

**Cost:** onboarding takes an extra step, the gateway must protect valuable customer secrets, and invoice reconciliation needs the tenant's cooperation. See [Provider credentials](08-multi-tenancy.md#provider-credentials).

## 11. Invoicing later, metering now

**Reasoning:** a fee model can be chosen later, but usage that was never recorded cannot be recovered.

## Open questions

These need an answer before the phase shown:

| Question | Needed by |
|---|---|
| Will you offer tenants models running on your own GPUs? | Phase 3 |
| Which fee model will invoices use? | Before invoicing |
| What is the maximum stream duration? | Phase 1 |
| How strict must hard budgets be during a Redis outage? | Phase 5 |
| How long is usage data kept, and are there residency rules? | Phase 4 |
