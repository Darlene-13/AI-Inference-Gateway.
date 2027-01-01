# 9. How this differs from existing gateways

Previous: [Multi-tenancy](08-multi-tenancy.md) | Next: [Resources](10-resources.md)

*Based on public documentation checked in December 2026 and January 2027. These products change quickly, so verify before relying on this page.*

## The honest summary

Most individual features here already exist elsewhere. LiteLLM already accepts [Anthropic](https://docs.litellm.ai/docs/anthropic_unified) and [Gemini](https://docs.litellm.ai/docs/generateContent) request formats, tracks cost and supports budgets. "One API for many models" is therefore **not** a differentiator.

The opportunity is the combination: **open multi-tenancy, trustworthy cost accounting and strict translation, in a Java codebase.**

## The field

| Project | What it is | Strength | Relevant difference |
|---|---|---|---|
| [LiteLLM](https://docs.litellm.ai/docs/) | Python gateway and SDK | Broad provider support, mature budgets | Organisations and projects [need an Enterprise licence](https://docs.litellm.ai/docs/proxy/multi_tenant_architecture). In open source, the team is the top level |
| [Bifrost](https://github.com/maximhq/bifrost) | Self-hosted gateway | Focus on low overhead, with virtual keys, budgets and semantic cache | Clustering and adaptive load balancing are listed as enterprise features |
| [Agent Router](https://github.com/theagentrouter/agent-router), formerly Envoy AI Gateway | Gateway built on Envoy | Strong proxy foundation, self-hosted model routing | Its standard deployment uses Kubernetes and Envoy Gateway |
| [Kong AI Gateway](https://developer.konghq.com/ai-gateway/) | Part of a commercial API platform | Governance, guardrails, detailed cost management | Best suited to teams adopting the Kong platform |
| [Portkey](https://github.com/Portkey-AI/gateway) | Open-source gateway plus hosted platform | Many models, guardrails, observability | Its enterprise gateway was being merged into open source in a 2.0 pre-release |
| [OpenRouter](https://openrouter.ai/docs/faq) | Hosted marketplace | One account for many models, nothing to run | Charges a fee on credit purchases, and traffic passes through a third party |
| [JAiRouter](https://github.com/Lincoln-cn/JAiRouter) | Self-hosted Java and Spring Boot gateway | Closest overall: OpenAI and Anthropic formats, failover, quotas, access control, web console | Its guide to [sharing between teams](https://github.com/Lincoln-cn/JAiRouter/blob/master/docs/en/use-cases/multi-tenant-api-keys.md) uses one API key per team. It has cost reports and a reconciliation script, but [cost budgets](https://github.com/Lincoln-cn/JAiRouter/blob/master/docs/en/monitoring/cost-budget.md) only alert and never block a request |
| [LLMRix Router](https://github.com/llmrix-inc/llmrix-router) | Java routing framework | Closest in language, usable as a library | Describes itself as a routing runtime. Study it closely |

## Where this project aims to stand out

| Aim | What it means | How it will be proven |
|---|---|---|
| **1. Open multi-tenancy** | Tenant, organisation, team and key hierarchy in the open-source core | Public isolation tests |
| **2. Auditable cost** | Every attempt recorded, estimates labelled, price versions kept, invoices reconciled | Published reconciliation error |
| **3. Budgets that hold** | Cost reserved before the call, so parallel requests cannot all slip through | Concurrency test against a hard budget |
| **4. No silent translation loss** | Unsupported fields cause a clear error or another target | Generated compatibility matrix |
| **5. Explainable routing** | Each response can be traced to why its target was chosen and others were not | Routing reason in every usage event |
| **6. Java-native** | Fits teams that already run, extend and monitor JVM services | Extension interfaces and documentation |

These are design goals, not claims that every competitor lacks them. The evidence column is what turns a goal into a real advantage.

## Where it will be weaker

- Far fewer providers at first
- No production track record
- No hosted service, support team or compliance certification
- A JVM generally uses more memory than a small native binary
- No finished dashboard in the first version

## Should someone use an existing one?

| Situation | Suggestion |
|---|---|
| Need many providers this week | LiteLLM |
| Do not want to run anything | OpenRouter |
| Already invested in Envoy or Kong | Their gateway |
| Need a working gateway on the JVM today | JAiRouter |
| Need open multi-tenancy and auditable cost on the JVM | This project, once phases 1 to 5 are complete |

## Keeping the difference real

Do not compete on the number of providers. Make tenancy and cost correctness excellent first, because those are difficult to add later. Then benchmark against at least one existing gateway, using the same hardware and fake provider, and publish the method and results even where this project loses.
