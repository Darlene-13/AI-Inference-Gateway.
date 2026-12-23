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
    TENANT ||--o{ PRICE_PLAN : "billed by"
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
- Platform-wide provider quotas belong to no tenant, so they live in another slot and need a second reservation. If it fails, release the first.

### Noisy neighbours

Limits alone are not enough, since one tenant within its limits can still fill the system.

- Cap each tenant's share of streams per replica and per provider quota.
- When capacity is scarce, share it by weight, so a paid plan can receive more without starving others.
- Shed the tenant furthest above its share first.

## Provider credentials

| Mode | Who pays the provider | Consequence |
|---|---|---|
| **Platform keys** | You | You bill tenants, and tenants share your provider quota |
| **Tenant keys** | The tenant | Separate quota, and you charge only a service fee |

Both can coexist per tenant. A tenant-key request must **never** fall back silently to a platform key, because that moves the bill to you.

**Tenant-supplied model servers** are a security risk: a customer could enter an internal address and make the gateway call it. Require HTTPS, block private and metadata addresses *after* DNS resolution and again on connection, disable redirects, and use an isolated outbound proxy.

## Two amounts of money

With paying customers, each usage event needs both:

- **Provider cost:** what the request cost you
- **Customer charge:** what the tenant pays under their plan

The difference is your margin. Both have their own price version, and tenants never see provider cost unless you decide to show it. Invoices are produced from the ledger, never from Redis counters.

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
5. A tenant key fails, and no platform key is used.
6. A revoked key stops working within the published delay.
