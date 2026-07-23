# ADR 0003: Q-01 Open Decision Register

## Status

Open. This register records release-gate decisions that cannot be inferred safely from implementation code. Q-01 technical verification may be complete while this register remains open.

## Context

The implementation contains security-sensitive file handling, consultation records, audit evidence, moderation appeals, crisis-resource content, and performance claims. The repository can provide enforcement points and test evidence, but it cannot choose legal retention periods, operating ownership, regional coverage, or product acceptance thresholds on behalf of the project owner.

## Decision

Keep these gates explicit until the responsible product, operations, legal, or performance owner records an approved value. The owner should update this table and the corresponding PRD/database sections in the same change.

| Gate | Required decision | Responsible input | Implementation consequence |
|---|---|---|---|
| File materials | Avatar and counselor credential formats, size/count limits, malware scanning, quarantine and retry behavior | Product + security/operations | Update `common-file` policies, upload status, and scan integration |
| Consultation records | Body scope, retention, account deletion/anonymization, export and legal hold behavior | Product + legal/operations | Update counseling tables, cleanup jobs, and deletion workflow |
| Audit evidence | Audit/report/credential evidence retention, archival medium, access approval and purge process | Security + legal/operations | Update cleanup policy, archival job, and admin evidence views |
| Community appeals | Appeal window, credential retention and notification retention | Product + moderation/operations | Update moderation state machine, scheduled cleanup and notification policy |
| Crisis resources | Content owner, applicable region, update cadence and unavailable-resource fallback copy | Product + clinical/operations | Update resource catalog, freshness checks and fallback response |
| Performance acceptance | HTTP/message P95 thresholds, dataset shape, test hardware and 500-WebSocket capacity acceptance | Engineering + product | Update Q-01 benchmark script and acceptance thresholds |

## Evidence already available

- Local machine configuration and measured baseline: `docs/q01-baseline.md`.
- Technical Docker/WebSocket smoke and image verification: `docker/q01/stomp-smoke.ps1`, `docker/q01/baseline.ps1`, and `docker/q01/verify-image.ps1`.
- The baseline is evidence for repeatability, not a production capacity or legal/compliance claim.

## Consequences

Q-01 remains `进行中` or `阻塞` in `docs/plan.md` until the project owner closes the applicable gates. This prevents a local implementation result from being presented as an approved product, legal, or compliance policy.
