---
paths:
  - "backend/**/*.java"
  - "backend/**/build.gradle.kts"
  - "frontend/**/*.ts"
  - "frontend/**/*.tsx"
  - "admin/**/*.ts"
  - "admin/**/*.tsx"
  - "packages/**/*.ts"
  - "packages/**/*.tsx"
---

# Architecture Boundaries

Every cross-module change must clarify ownership first, use only allowed public surfaces, and separate target architecture from current state and legacy exceptions.

## 1. Backend Modules & Spring Modulith

- **Ownership:** Each table, entity, state, and business policy (rules, pricing, validation, permissions/limits) has one owner module. Never access another module's internal tables/repositories or duplicate policies; use its public contract.
- **Structure:** Single-domain modules need only the hexagonal layers they use (`api`, `domain`, `application`, `infrastructure`, `web`). Avoid empty wrappers and ports. In multi-domain modules, keep public contracts in the root `api` package. Prefer grouping internals by feature when responsibilities evolve independently. Avoid reorganizing code solely to match a directory convention.
- **Public surfaces & ports:** Cross-module access uses only public `api` ports, `@NamedInterface` contracts, or public SPIs; never import internal packages or package-private types. Reuse or extend existing `api` contracts instead of creating duplicate ports.
- **Sync & cycles:** Keep Gradle dependencies, `allowedDependencies`, and `modules.verify()` in sync. Avoid Gradle/Modulith cycles, and drop unused entries from both Gradle and `allowedDependencies`.

## 2. Workflow Engine vs. Product Modules

- **Ownership:** `workflow` owns orchestration, run/step state, cancellation, step pricing/billing, and lifecycle events. Product modules own inputs/validation, product domain design, and product step executors.
- **Direction & SPI:** Products depend on `workflow` through public contracts. Do not add dependencies from the engine to product modules.
- **Frozen exception:** Keep the existing `workflow -> cvcheck :: api` dependency limited to its current consumers and scope. Remove the exception once `cvcheck` depends on `workflow` instead.

## 3. Frontend (Member & Admin)

- **Feature boundaries:** Within a feature, import directly. Across features, import through an optional `index.ts` or subpaths intentionally exposed as public by the feature owner (e.g. helpers, hooks, components); never access another feature's internal implementation, state/store, or internal business logic. Review based on public intent rather than inferring it from directory names or individual exports; add no annotations or manifests.
- **App vs. features:** Application-level orchestration, including routing, initialization, and account switching, may use public feature contracts. Keep shared utilities, reusable hooks, shared state, and UI primitives independent of features.
- **Packages & import forms:** `packages/*` imports must use declared `exports`, never internals, and no import may cross app boundaries via relative paths. All boundary restrictions apply equally to static imports, re-exports, dynamic/lazy `import()`, path aliases, and relative paths.
- **Review & transition:** Frontend boundaries rely on manual review; missing barrels and intentionally public subpaths are not violations. Narrow legacy exceptions for internal access and bidirectional `src/app/`/`src/features/` dependencies when in scope. Do not add new exceptions or import cycles, force moves into a shared layer, or perform bulk migrations.
