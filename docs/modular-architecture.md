# Modular Architecture

The backend is a modular monolith. The first segment under `com.locnguyen.ecommerce.domains` identifies the business module and its data owner. The business module also owns the use case and data exposed under `/api/v1/admin`.

## Responsibilities inside a module

| Package | Responsibility |
| --- | --- |
| `controller` | HTTP translation, request validation, endpoint authorization and response envelopes |
| `service` | Use-case orchestration, business authorization, idempotency and transaction boundaries |
| `repository`, `specification` | Persistence, query construction, parameter binding, row mapping and fetch plans |
| `entity` | JPA persistence models and mappings |
| `dto`, `mapper` | Data contracts and deterministic conversion |
| `model`, `policy`, `calculator`, `validator` | Value objects, business rules, calculations and independent business validation |
| `event`, `config`, `enums` | Existing domain/application events, configuration and domain vocabulary |

Create these packages as responsibilities emerge. A cohesive feature can nest them, as in `order.tax`, `carrier.calendar` and `carrier.estimate`. Small use-case components can be concrete classes. Use an interface when it defines a stable collaborator contract or supports multiple implementations.

## Ownership and collaboration

- The data owner exposes explicit use cases or read contracts, such as `OrderPurchaseHistory` and `AdminActorLookup`. Prefer IDs, value objects and projections at module boundaries.
- Keep repository, persistence entity, controller, mapper, specification and implementation packages internal. Call the owning module when reading, locking or modifying its data. Existing JPA associations and batch cross-table reads have recorded exceptions. When changing one, preserve the fetch plan and transaction semantics and migrate toward an owning contract.
- Use one direction of dependency per collaboration. Keep orchestration in the module that owns the workflow. Use synchronous calls for existing coordinated transactions. Introduce an event only when the business flow requires decoupled delivery and defines the consistency guarantees.
- Keep shared utilities and framework wiring in `common`. Keep vendor adapters and technical integration in `infrastructure`. Feature-specific policy, values and data access belong with the domain.
- Keep transaction annotations and propagation at existing use-case entry points. When moving SQL, preserve parameter types, predicates, ordering, locks, batch size and the number of statements. Exercise concurrency, rollback and replay against MariaDB where relevant.

## Architecture checks

Run `./mvnw -Dtest=ModularArchitectureTest test` or `.\\mvnw.cmd -Dtest=ModularArchitectureTest test` on Windows. The JUnit test checks compiled production classes, including generated mappers. It runs during Maven `verify` and in the Architecture GitHub Actions workflow.

The files in `src/test/resources/architecture` record reviewed module edges, edges participating in cycles and existing internal class pairs. Remove entries when dependencies are removed. Review the affected owners and rationale for any newly proposed module edge. The internal and cycle files represent legacy debt to pay down. Keep new internal dependencies and new cyclic edges out of them. The checks additionally enforce placement of HTTP endpoints, persistence APIs and Spring repositories. A source check catches statement-shaped SQL and JPQL literals outside data-access packages.

See the [architecture audit](architecture-audit.md) for the ownership map, evidence and remaining work. See the [ArchUnit user guide](https://www.archunit.org/userguide/html/000_Index.html) for bytecode rule syntax.
