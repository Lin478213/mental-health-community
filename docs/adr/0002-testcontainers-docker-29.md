# ADR 0002: Use Testcontainers 2 for Docker 29

- Status: Accepted
- Date: 2026-07-21

## Context

The development environment uses Docker Engine 29.1.3, whose minimum API version is 1.44. Testcontainers 1.21.3 cannot complete Docker discovery against that engine and receives an HTTP 400 response from the named pipe endpoint.

## Decision

Use Testcontainers 2.0.2 and its modular artifact names, including `testcontainers-mysql` and `testcontainers-junit-jupiter`.

## Consequences

All later container tests must use the Testcontainers 2 artifact names. The public Java packages remain under `org.testcontainers`, so test source structure remains stable.
