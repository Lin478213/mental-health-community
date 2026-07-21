# ADR 0001: Backend Technical Baseline

- Status: Accepted
- Date: 2026-07-21

## Context

The first release is a modular monolith with a Vue client, an Nginx entry point, and one Spring Boot process. The baseline must remain consistent across common and business modules.

## Decision

- Java 21 and Maven 3.9.10 with Maven Wrapper.
- Spring Boot 3.5.4.
- REST plus STOMP 1.2 over native WebSocket.
- MyBatis-Plus 3.5.12 and Flyway with MySQL 8.x.
- Redis 7.x for cache and short-lived state, never as the source of appointment correctness.
- Spring Boot Actuator, Micrometer Tracing, and the OpenTelemetry bridge using W3C Trace Context.
- JUnit 5, Spring Boot Test, Testcontainers 2.0.2, and ArchUnit 1.4.1. See ADR 0002.
- Local mounted file storage behind an application-owned abstraction.
- Docker Compose for local deployment and Nginx as the only public entry point.

## Consequences

Changing any item requires a separate ADR and compatibility review. Business modules may not replace the ORM, tracing protocol, JSON stack, or WebSocket protocol independently.
