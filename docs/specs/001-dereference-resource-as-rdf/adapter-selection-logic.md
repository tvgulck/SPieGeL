# Context

!!! note "Historical design prompt"
    This page records an early request for architectural options, not an accepted decision. For the current decision log, see [ADR 0028](../../adr/0028-tenant-configuration-in-yaml.md) (configuration), [ADR 0029](../../adr/0029-route-resources-to-repositories-outside-the-core.md) (routing) and [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md) (endpoint wiring), together with the [current feature 001 specification](spec.md).

The Java / Spring Boot application we want to build follows the Hexagonal Architecture (Ports and Adapters) pattern, as described here:

https://www.happycoders.eu/software-craftsmanship/hexagonal-architecture-spring-boot/

We have multiple outbound adapters, each providing its own technical implementation. They all implement the same outbound port, which exposes a single method:

```java
Optional<Graph> findByResource(
    UserContext userContext,
    SpResource spResource,
    Profile profile
);
```

This outbound port is responsible for retrieving the description of a Resource (i.e. it represents a `ResourceRepository`).

## Multiple implementations / data sources

At application startup, multiple outbound adapters may be configured and initialized. Each adapter represents a different available data source, for example:

- A PostgreSQL database
- Two Virtuoso triple stores
- A Fuseki triple store

Depending on the Resource being requested, the appropriate outbound adapter (i.e. `ResourceRepository` implementation) must be selected and invoked to retrieve the Resource description.

## Adapter selection

The logic determining which data source should be used is defined and configured through URI templates.

More specifically, the combination of the tenant and the matching URI template determines which `ResourceRepository` (and therefore which outbound adapter) should handle a particular request.

## Questions

How can we implement this in a clean and maintainable way while fully adhering to the principles of Hexagonal Architecture and Spring's IoC / dependency injection model?

I'm particularly interested in solutions that:

1. Keep the domain and application layers completely independent of the concrete outbound adapter implementations and Spring-specific infrastructure.
2. Allow multiple outbound adapter implementations to be registered and initialized through Spring's dependency injection mechanism.
3. Support dynamically selecting the appropriate outbound adapter at runtime, based on the tenant and the matching URI template.
4. Keep the adapter selection logic cleanly separated from the actual data access implementations.
5. Are easy to test, both through isolated unit tests and integration tests using Spring's application context.

Please propose multiple possible architectural and implementation approaches.

For each approach, explain:
- How it works architecturally.
- How it can be implemented using Java and Spring Boot.
- Where the adapter selection logic should reside.
- How Spring IoC and dependency injection should be used.
- The advantages and disadvantages.

Finally, provide a comparison table summarizing the different approaches, particularly regarding architectural cleanliness, testability, maintainability, extensibility, and adherence to Hexagonal Architecture principles.