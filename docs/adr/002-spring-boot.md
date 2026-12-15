# ADR 002: Java 21 and Spring Boot

Date: 2026-12-14

Status: accepted design; implementation is phased.

## Decision

Use Java 21, Maven 3.9.11, and Spring Boot 3.5.16 dependency management. Use constructor injection for application collaborators, explicit transaction boundaries, Spring Security, and Spring Data JPA with Flyway. Reject non-21 build JDKs. Test with JUnit 5 and Testcontainers.

## Alternatives

Boot 4 with Spring Framework 7 requires JUnit 6. The request specifies JUnit 5, so forcing older test libraries into Boot 4 is rejected. Plain Spring or custom server wiring offers control at the cost of infrastructure work unrelated to the financial problem.

## Consequences and verification

The 3.5 choice preserves the requested test baseline but is not a claim of indefinite OSS support. Reassess maintenance and vulnerabilities before deployment; a Boot 4/JUnit 6 migration needs explicit approval. Add other libraries only when their feature arrives. See ../architecture/dependencies.md.

## Interview prompts

What does Boot auto-configuration do? Why use a BOM rather than choose each Spring library version independently?
