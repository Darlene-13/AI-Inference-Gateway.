# 8. Multi-tenancy

Previous: [API compatibility](07-api-compatibility.md) | Next: [Comparison](09-comparison.md)

One deployment serves many customers, each with several organisations. No customer may see, slow down or spend the money of another.

## Hierarchy

```mermaid
flowchart TB
    P["Platform<br/>you, the operator"] --> T1["Tenant: Acme"]
    P --> T2["Tenant: Globex"]
    T1 --> O1["Organisation: Retail"]
    T1 --> O2["Organisation: Banking"]
    T2 --> O3["Organisation: Default"]
    O1 --> A["Team: Search"]
    O1 --> B["Team: Support"]
    O2 --> C["Team: Fraud"]
    O3 --> D["Team: Platform"]
    A --> K1["API keys"]
    B --> K2["API keys"]
    C --> K3["API keys"]
    D --> K4["API keys"]
```

| Level | Meaning | Owns |
|---|---|---|
| **Tenant** | A customer. The hard boundary for security, data and billing | Contract, region, encryption key, total budget |
| **Organisation** | A division or subsidiary inside a tenant | Allowed models, budgets, administrators |
| **Team** | A group or application | Limits, aliases, keys |
| **API key** | One service or environment | Scope, expiry, optional tighter limits |

A small customer gets one default organisation, so simple cases stay simple. People may belong to several organisations with different roles, but **an API key belongs to exactly one team**.

## Data model

```mermaid
erDiagram
    TENANT ||--o{ ORGANISATION : contains
    ORGANISATION ||--o{ TEAM : contains
    TEAM ||--o{ API_KEY : owns
    TENANT ||--o{ PROVIDER_CREDENTIAL : owns
    TENANT ||--o{ SERVICE_PLAN : "subscribes to"
    ORGANISATION ||--o{ MEMBERSHIP : has
    USER ||--o{ MEMBERSHIP : has
    TEAM ||--o{ MODEL_ALIAS : "may use"
    API_KEY ||--o{ USAGE_EVENT : generates
```

Every tenant-owned table carries `tenant_id`, even when it could be found through a join. This makes isolation rules simple and mistakes visible.

## Identity comes only from the key

```mermaid
sequenceDiagram
    participant C as Client
    participant G as Gateway
    participant S as Config snapshot
    participant P as Pipeline

    C->>G: Request with gateway key
    G->>G: Hash the key
    G->>S: Look up the hash
    S-->>G: Tenant, organisation, team, policy
    G->>G: Check key, team, organisation<br/>and tenant are all active
    G->>P: Immutable tenant context
    Note over P: Limits, cache, routing, credentials<br/>and usage all read this context
```

A tenant ID in a header or body is **never** trusted. Suspending any level blocks everything beneath it.

## Isolation, layer by layer

| Layer | Control |
|---|---|
| PostgreSQL | Row-level security on `tenant_id`, plus filters in queries |
| Redis | Tenant ID starts every key and is the cluster hash tag |
| Response cache | Tenant ID is part of the key, and there is no sharing between tenants |
| Coalescing | Requests join only within the same tenant |
| ClickHouse | `tenant_id` first in the sort key, and required in every query |
| Kafka | Tenant ID on each event. Split very large tenants across partitions |
| Provider credentials | Encrypted per tenant and loaded only for that tenant |
| Logs and traces | Tenant ID attached, access restricted |
| Admin API | Another tenant's resource returns 404, not 403, so its existence is not revealed |

**Row-level security has a catch:** table owners and superusers normally [bypass it](https://www.postgresql.org/docs/current/ddl-rowsecurity.html). Connect with a separate non-owner role, and set the tenant for each *transaction*, so a pooled connection cannot carry one customer's identity into another's query.

## Limits and budgets

A request must pass every level: tenant, organisation, team and key.

- A child may tighten its parent's limits but never exceed them.
- Child budgets may add up to **more** than the parent. This is useful because few teams use everything, and the parent limit still holds.
- All levels are reserved in one atomic operation, which works because one tenant's keys share a Redis slot.
- Provider quotas belong to each tenant's own account, so they are tracked per credential and never shared between tenants.

### Noisy neighbours

Limits alone are not enough, since one tenant within its limits can still fill the system.

- Cap each tenant's share of streams per replica.
- When capacity is scarce, share it by weight, so a paid plan can receive more without starving others.
- Shed the tenant furthest above its share first.

## Provider credentials

**Tenants bring their own provider keys.** Each tenant pays OpenAI, Anthropic or Google directly, so the operator never carries their model bill.

```mermaid
flowchart LR
    R["Request from<br/>tenant Acme"] --> G["Gateway"]
    V[("Encrypted key store")] -- "Acme's key only" --> G
    G --> P["Provider"]
    P -- "model bill" --> A["Acme"]
    O["Operator"] -. "service fee, later" .-> A
```

- **No platform key exists for hosted providers.** Without one, a bug cannot move a tenant's spending onto your bill.
- A missing, invalid or exhausted key returns a clear error, or falls back to another provider for which **that tenant** also has a key.
- An organisation may override its tenant's key, for example when each division has its own provider account.
- Circuit breakers and cooldowns are scoped per credential, so one tenant's bad key does not disable a provider for everyone.

Holding customers' keys is the most sensitive part of the system, because a leak spends **their** money:

- Encrypt each key with a tenant-specific data key, which is itself encrypted by a key management service.
- Keys are write-only. After saving, show only the last four characters.
- Decrypt only in memory and never write keys to logs, traces, errors or configuration snapshots on disk.
- Validate a key when it is added, and support rotation without downtime.
- Advise tenants to create a dedicated key with a spending limit at the provider.

### Self-hosted models

| Who runs the server | Who pays | Notes |
|---|---|---|
| The tenant | The tenant | Fits this policy. The tenant registers a URL and credential |
| The operator | **The operator pays for the GPUs** | Not offered to tenants by default. Enable only with a fee that covers it |

**Tenant-supplied model servers** are a security risk: a customer could enter an internal address and make the gateway call it. Require HTTPS, block private and metadata addresses *after* DNS resolution and again on connection, disable redirects, and use an isolated outbound proxy. Servers on a private network need a tunnel or a dedicated deployment.

## Two amounts of money

| Amount | Paid by | Paid to | Used for |
|---|---|---|---|
| **Provider cost** | Tenant | Provider | Budgets, reports, least-cost routing |
| **Service fee** | Tenant | Operator | Your invoices |

Never add them together. The provider cost is calculated from list prices, so a tenant with negotiated discounts needs price overrides, and the provider's own invoice remains the final word.

### Invoicing, planned for later

Invoicing is outside the first version, but the ledger must collect what it will need from the start: tenant, organisation, timestamp, request count, tokens and streams. The fee model can then be chosen later:

| Fee model | Trade-off |
|---|---|
| Monthly subscription | Simple and predictable, and the best place to start |
| Per request or per token | Follows usage, but needs precise metering |
| Percentage of provider spend | Grows with the customer, but can feel like a tax |

Invoices are produced from the ledger, never from Redis counters. Use an existing billing service for payments, tax and refunds instead of building one.

## Roles

| Role | Scope | Can do |
|---|---|---|
| Platform operator | Everything | Manage tenants. Cannot read content by default, and access is audited |
| Tenant owner | One tenant | Organisations, credentials, billing |
| Organisation admin | One organisation | Teams, budgets, allowed models |
| Team admin | One team | Keys and limits within the organisation's rules |
| Viewer | Assigned scope | Read usage |

People sign in through OpenID Connect. API keys call models only and cannot administer anything.

## How much isolation?

| Model | Cost | Use for |
|---|---|---|
| **Shared everything** | Lowest | Default for most tenants |
| Shared gateway, separate data stores | Medium | Contractual data separation |
| Dedicated deployment | Highest | Regulated customers |

Start with shared, and keep a tenant-to-deployment mapping so that a customer can move later without changing the code.

## Leaving

Offboarding is a feature: revoke keys, let streams finish, export usage, delete cached content and credentials, then remove personal data when the retention period ends. Financial records may have to be kept longer.

## Tests that must exist

1. Two tenants send identical prompts, and neither receives the other's cached answer.
2. A query without tenant context returns no rows.
3. Every admin endpoint is called with another tenant's IDs and returns 404.
4. One tenant floods the gateway while another stays within its latency target.
5. A tenant's provider key fails, and no other tenant's key is ever used.
6. A revoked key stops working within the published delay.
