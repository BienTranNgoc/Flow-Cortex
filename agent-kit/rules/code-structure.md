---
paths:
  - "backend/**/*.java"
  - "frontend/**/*.ts"
  - "frontend/**/*.tsx"
  - "admin/**/*.ts"
  - "admin/**/*.tsx"
  - "packages/**/*.ts"
  - "packages/**/*.tsx"
  - "**/*.py"
---

# Code structure

Check [ownership and public contracts](architecture-boundaries.md), callers, tests and reusable code first. Keep changes local. Split responsibilities that change independently or need separate tests. Remove leftovers from your change. For a broad package move, use a separate behavior-preserving refactor and compare consumers, tests and builds before and after.

## Java

- Keep one top-level type per file (Checkstyle). Give independent controllers, services, repositories, entities and shared contracts their own files. Keep small features flat when package-private access suffices.
- Nest small records, enums, sealed variants, algorithm-local types and test fixtures with their owner. Extract a request or response type when it gains independent consumers. Preserve port Javadoc and avoid widening visibility to make a move compile.
- After a move, verify Spring discovery and serialization. For HTTP types, check the OpenAPI snapshot, schema names and generated client for unintended changes.

## React and TypeScript

- Prefer one main exported component per TSX file. Keep small children, display helpers, related icons, tightly coupled compositions, stories and fixtures together. Colocate tests and CSS.
- A page and a private row can share a file. Introduce a component folder when several files evolve together. Extract hooks, schemas, mappers or subfeatures when they have a distinct responsibility. Reuse existing UI primitives.
- Check imports, styling, keyboard behavior and focus after moving UI. Follow the feature's public contract without requiring a barrel.

## Python

- Group by capability. Separate independently evolving adapters, engines and consumers. Related dataclasses, Pydantic models, enums, protocols and exceptions can share a module.
- Keep [worker registration](../../worker/src/flowcortex_worker/handlers/registry.py) centralized. Verify each capability loads once without import cycles. Preserve provider settings, capability names and existing job payloads. Test acknowledgement, retry, cancellation and cleanup for async consumers.
- Mirror the source domain in new tests. Keep fixtures in the nearest applicable `conftest.py`.

## Review signals

| Production scope | Review | Prioritize |
| --- | ---: | ---: |
| Java lines | >350 | >500 |
| TS/TSX lines | >300 | >400 |
| Python lines | >400 | >500 |
| Direct source files per directory | >15 | >25 |

Count physical lines including comments and blanks. Exclude build output, caches, vendor, generated files, migrations, locales, CSS, declarations, tests, fixtures and stories. Edit source schemas and regenerate derived code.

These thresholds guide review only. Flag new crossings or new responsibilities in the diff. Avoid unrelated splits, wrapper classes and churn on pure renames. Existing Checkstyle, import and module checks still apply.
