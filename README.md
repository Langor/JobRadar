# JobRadar

Pulls vacancies straight from company ATS endpoints, keeps their full history, scores them
transparently against a profile, and turns the accumulated archive into skill-frequency analytics.

**Status: design, the database schema, the harvest intake path and the configuration import; no adapter
or scoring code yet.** What this repository holds today is the reasoning, and it is meant to be read in
this order:

- [docs/adr/](docs/adr/) — twenty-four architecture decision records, each with context, options,
  decision and consequences. Start with ADR-0001: why this is one focused product rather than a
  scraping platform.
- [docs/design/data-model.md](docs/design/data-model.md) — Postgres schemas and the shape of the
  search document.
- [docs/design/modules.md](docs/design/modules.md) — module boundaries and the dependency rules an
  architecture test enforces.
- [docs/design/configuration.md](docs/design/configuration.md) — the configuration files, what the
  import does with them, and why it refuses what it refuses.
- [docs/design/deferred.md](docs/design/deferred.md) — what was postponed on purpose, and what would
  bring each item back.
- [docs/design/source-research.md](docs/design/source-research.md) — which sources are connectable and
  which are not, each with the evidence it was decided on.

Planned stack: Java 25, Spring Boot 4.1, Maven, PostgreSQL with Flyway, Elasticsearch 9 through the
official Java client, Thymeleaf with HTMX, Testcontainers and WireMock.

This file is a signpost. It gets replaced by an engineering README — the problem, the alternatives
considered, where the bottleneck turned out to be, and figures from a real run — once the first
end-to-end scan exists.
