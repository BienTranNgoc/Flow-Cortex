---
paths:
  - "backend/**/src/test/java/**/*.java"
  - "backend/**/src/testFixtures/java/**/*.java"
---

# Backend testing

Choose the smallest test that can observe the behavior. Apply these rules to new or changed tests. Leave unrelated suites alone.

## Choose the test

| Behavior | Start with |
| --- | --- |
| Domain rules, services, policies, validators, mappers | Plain JUnit and explicit construction |
| Routes, validation, JSON, status and error mapping | [MockMvcBuilders.standaloneSetup](../../backend/modules/billing/src/test/java/com/flowcortex/billing/catalog/CatalogueControllerWebTest.java) with `setControllerAdvice(...)` for error mapping |
| Security, permissions, filters, interceptors, argument resolvers | `@WebMvcTest` with real wiring, or `@SpringBootTest` for the full chain |
| JPA, SQL, migrations and locking | `@DataJpaTest` with PostgreSQL and the relevant migrations |
| An independently bootable module | `@ApplicationModuleTest` when module wiring matters |
| Cross-module flows, transactions, messaging or object storage | `@SpringBootTest` with [AbstractPostgresBootTest](../../backend/boot/app/src/test/java/com/flowcortex/AbstractPostgresBootTest.java) or a feature base |
| Distributed locks and coordination | `multiInstanceTest` with the suite's fixture |
| HTTP contract changes | [OpenApiSnapshotTest](../../backend/boot/app/src/test/java/com/flowcortex/app/openapi/OpenApiSnapshotTest.java) and review the regenerated client |
| User journeys | End-to-end tests through the real UI and API |

## Construction

- Prefer direct construction in unit tests. Favor real values, then fakes, stubs and finally mocks at boundaries. Use `MockitoExtension`, `@Mock` or `@InjectMocks` when they improve readability and keep dependencies clear. Review long constructors for mixed responsibilities.
- Follow the surrounding Spring test convention, usually field `@Autowired`. Constructor injection is fine when it clarifies required dependencies and works with the test base.
- Prefer a single production constructor. Add a package-private overload only when it simplifies provider adaptation or deterministic control of clocks, tickers or timeouts.

## Isolation

- Reuse equivalent contexts and PostgreSQL containers within a JVM. Group identical flag sets under an existing base. Keep distinct wiring separate.
- Give each test unique users and identifiers. Reset shared buckets, mutable fakes, mocks, spies and caches before each test as needed. Account for committed writes, separate transactions, sequences and background work beyond rollback.
- Prefer targeted cleanup. With job runners or short reaper intervals, verify that background work cannot affect later tests. Use `@DirtiesContext` when isolation cannot be guaranteed otherwise (see [BatchDispatchIT](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchDispatchIT.java)) or when the test requires a fresh context.
- Verify isolation changes alone, with the module suite and in a different order.

## Reading JaCoCo

- Aggregate LINE and BRANCH by summing counters. A backend total cannot prove that each project passed.
- Standalone uses the project's own suites. Combined includes other suites exercising the same classes. Default to standalone. Preserve merged app inputs and the `content` and `trash` exceptions. Require a named cross-module test and equivalent local/CI inputs for new combined gates.
- Verify revision, class identity, suites and shards. Only complete matching data (FULL) supports acceptance. Label filtered or incomplete runs PARTIAL and list gaps. Stop on unusable, corrupt or mismatched data (INVALID).
- Compare unrounded ratios against the configured Gradle gate. The target is 90% LINE per project. Treat changed-line coverage below 90% as advisory unless strict mode applies. Report missing evidence separately from zero coverage.
