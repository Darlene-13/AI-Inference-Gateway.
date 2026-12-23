# 10. Resources

Previous: [Comparison](09-comparison.md) | [Back to README](../../README.md)

You do not need to read everything first. Read the starter set, then each phase's list as you reach it.

## Starter set

| Read | Why |
|---|---|
| [Handling Overload](https://sre.google/sre-book/handling-overload/), Google SRE | Why request counts mislead, and how to reject load well |
| [Timeouts, retries and backoff with jitter](https://aws.amazon.com/builders-library/timeouts-retries-and-backoff-with-jitter/), AWS | The best short explanation of safe retries |
| [Scaling your API with rate limiters](https://stripe.com/blog/rate-limiters), Stripe | Practical limiter types from production |
| [JEP 444: Virtual Threads](https://openjdk.org/jeps/444) | The foundation of the concurrency model |
| [LiteLLM routing](https://docs.litellm.ai/docs/routing) | See what an existing LLM router offers |

## By roadmap phase

### Phase 1: skeleton and streaming

- [JEP 491: Synchronize Virtual Threads without Pinning](https://openjdk.org/jeps/491): why Java 24 and later matter
- [JEP 506: Scoped Values](https://openjdk.org/jeps/506): request context without `ThreadLocal`
- [Spring Boot: SpringApplication](https://docs.spring.io/spring-boot/reference/features/spring-application.html): see the virtual threads section
- [Server-sent events specification](https://html.spec.whatwg.org/multipage/server-sent-events.html): short, and prevents parser bugs
- [Hexagonal architecture](https://alistair.cockburn.us/hexagonal-architecture), Alistair Cockburn: the original description
- *Java Concurrency in Practice*, Brian Goetz and others: older than virtual threads, but still the best source on shared state and safe publication

### Phase 2: model-agnostic core

- [OpenAI chat API reference](https://platform.openai.com/docs/api-reference/chat)
- [Anthropic streaming](https://platform.claude.com/docs/en/build-with-claude/streaming): compare its event structure with OpenAI's
- [Gemini generateContent reference](https://ai.google.dev/api/generate-content)
- [Anthropic's OpenAI compatibility limits](https://platform.claude.com/docs/en/api/openai-sdk): shows what translation loses
- [Ollama's Anthropic compatibility](https://docs.ollama.com/api/anthropic-compatibility)
- [vLLM documentation](https://docs.vllm.ai/en/latest/)
- [LiteLLM documentation](https://docs.litellm.ai/docs/): a catalogue of provider differences

### Phase 3: multi-tenancy

- [Tenant isolation](https://docs.aws.amazon.com/whitepapers/latest/saas-architecture-fundamentals/tenant-isolation.html), AWS SaaS fundamentals
- [Row security policies](https://www.postgresql.org/docs/current/ddl-rowsecurity.html), PostgreSQL: note who bypasses them
- [LiteLLM multi-tenant architecture](https://docs.litellm.ai/docs/proxy/multi_tenant_architecture): an existing hierarchy to compare with

### Phase 4: usage and cost

- [Anthropic prompt caching](https://platform.claude.com/docs/en/build-with-claude/prompt-caching) and [OpenAI prompt caching](https://developers.openai.com/api/docs/guides/prompt-caching): read together and compare the token fields
- [Designing robust and predictable APIs with idempotency](https://stripe.com/blog/idempotency), Stripe
- [Transactional outbox](https://microservices.io/patterns/data/transactional-outbox.html): the general form of the lost event problem
- [JTokkit](https://jtokkit.knuddels.de/): Java token counting for OpenAI encodings. Treat it as an estimate for other models

### Phase 5: limits and budgets

- [Scripting with Lua](https://redis.io/docs/latest/develop/programmability/eval-intro/), Redis
- [Redis Cluster specification](https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/): hash tags and what failover can lose
- [Bucket4j](https://bucket4j.com/): token buckets in Java
- [Anthropic rate limits](https://platform.claude.com/docs/en/api/rate-limits): a good example of a published limit design

### Phase 6: routing and resilience

- [The Tail at Scale](https://research.google/pubs/the-tail-at-scale/), Dean and Barroso
- [The Power of Two Choices in Randomized Load Balancing](https://www.eecs.harvard.edu/~michaelm/postscripts/tpds2001.pdf), Mitzenmacher
- [Addressing Cascading Failures](https://sre.google/sre-book/addressing-cascading-failures/), Google SRE
- [Exponential Backoff and Jitter](https://aws.amazon.com/blogs/architecture/exponential-backoff-and-jitter/), AWS
- [Using load shedding to avoid overload](https://aws.amazon.com/builders-library/using-load-shedding-to-avoid-overload/), AWS
- [Resilience4j circuit breaker](https://resilience4j.readme.io/docs/circuitbreaker) and [Netflix concurrency-limits](https://github.com/Netflix/concurrency-limits)
- [RouteLLM](https://arxiv.org/abs/2406.18665) and [FrugalGPT](https://arxiv.org/abs/2305.05176): choosing models by cost and difficulty
- [Release It!](https://pragprog.com/titles/mnee2/release-it-second-edition/), Michael Nygard: the best book on production failure patterns

### Phase 7: caching

- [Caching challenges and strategies](https://aws.amazon.com/builders-library/caching-challenges-and-strategies/), AWS
- [Caffeine: Efficiency](https://github.com/ben-manes/caffeine/wiki/Efficiency)
- [GPT Semantic Cache](https://arxiv.org/abs/2411.05276): read its evaluation critically and check it against your own prompts

### Phase 8: scale and operations

- [Kafka documentation](https://kafka.apache.org/documentation/): focus on delivery semantics
- ClickHouse [ReplacingMergeTree](https://clickhouse.com/docs/engines/table-engines/mergetree-family/replacingmergetree) and [AggregatingMergeTree](https://clickhouse.com/docs/engines/table-engines/mergetree-family/aggregatingmergetree)
- [OpenTelemetry GenAI conventions](https://github.com/open-telemetry/semantic-conventions-genai)
- [Alerting on SLOs](https://sre.google/workbook/alerting-on-slos/), Google SRE
- [Pod lifecycle](https://kubernetes.io/docs/concepts/workloads/pods/pod-lifecycle/), [horizontal autoscaling](https://kubernetes.io/docs/concepts/workloads/autoscaling/horizontal-pod-autoscale/) and [KEDA](https://keda.sh/)
- [k6: open and closed models](https://grafana.com/docs/k6/latest/using-k6/scenarios/concepts/open-vs-closed/): read before your first load test
- [JMH](https://github.com/openjdk/jmh) and [HdrHistogram](https://github.com/HdrHistogram/HdrHistogram): correct measurement in Java
- [Testcontainers](https://testcontainers.com/) and [WireMock](https://wiremock.org/)
- [OWASP Top 10 for LLM Applications](https://owasp.org/www-project-top-10-for-large-language-model-applications/) and [SSRF prevention](https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html)

## Understand what sits behind the gateway

You will route better if you know why inference servers behave as they do. Read in this order:

1. [Orca](https://www.usenix.org/conference/osdi22/presentation/yu): continuous batching, and why load is not a simple request count
2. [PagedAttention and vLLM](https://arxiv.org/abs/2309.06180): why KV cache memory is the bottleneck
3. [SGLang](https://arxiv.org/abs/2312.07104): prefix reuse, the reason for cache affinity
4. [DistServe](https://arxiv.org/abs/2401.09670): why time to first token and time per token compete
5. [Gateway API Inference Extension](https://gateway-api-inference-extension.sigs.k8s.io/): how Kubernetes approaches model-aware routing

## Projects to study

| Project | Look at |
|---|---|
| [LiteLLM](https://docs.litellm.ai/docs/) | Provider coverage, price data, budgets, and bugs in its issue tracker |
| [LLMRix Router](https://github.com/llmrix-inc/llmrix-router) | Routing design in Java |
| [Bifrost](https://github.com/maximhq/bifrost) | Low-overhead design and budget hierarchy |
| [Agent Router](https://github.com/theagentrouter/agent-router), formerly Envoy AI Gateway | Separation of data plane and control plane |

## The one book

If you read only one: **[Designing Data-Intensive Applications](https://dataintensive.net/)** by Martin Kleppmann. Its chapters on replication, transactions and stream processing explain most of the difficult decisions in this design.

## How to read

For each resource, write three lines: the idea, where it applies here, and what you would do differently. When it changes a choice, add an entry to the [decision log](06-decisions.md).
