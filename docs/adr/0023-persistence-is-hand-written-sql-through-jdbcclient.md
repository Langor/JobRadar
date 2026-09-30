# ADR-0023. Persistence is hand-written SQL through JdbcClient; each table has one writer

- Status: accepted
- Date: 2026-09-29
- Decision made: in the build skeleton without a record, which this ADR supplies after the fact
- Follows: ADR-0003, ADR-0005, ADR-0006, ADR-0011, ADR-0012

## Context

The build skeleton brought in `spring-boot-starter-jdbc` rather than a JPA starter, and nothing recorded
why. Every later package would have met the question again, and a reviewer asks it first: a Spring Boot
project without Hibernate is unusual enough to need a reason.

The reason is in the shape of the work the database does, which the earlier ADRs already fixed:

- **The writes that matter are Postgres statements, not object saves.** A snapshot is inserted with
  `ON CONFLICT DO NOTHING` and read back, never checked and then inserted (ADR-0006). A posting is
  upserted on its natural key (ADR-0004). Notifications are claimed with `FOR UPDATE SKIP LOCKED`
  (ADR-0007).
- **The heavy operations work on sets of rows.** Absence is an anti-join of complete attempts against
  the observation journal, the largest table (ADR-0005). The presence projection is refreshed at the end
  of a run in one statement. A rule version change recomputes skills, attributes and scores for every
  content version at once (ADR-0008).
- **Most data is append-only.** Snapshots, observations, content versions and results bound to rule
  versions are written once and never edited. The strengths of an object-relational mapper — dirty
  checking, lazy loading, a unit of work over a mutable graph — have little to work on.
- **The schema holds the invariants itself.** Named CHECK constraints, partial unique indexes and
  composite foreign keys with generated kind columns refuse bad rows (V2–V4). When one refuses, the
  refusal has to surface at the statement that caused it, so it can be handled explicitly there.

Options considered:

- **JPA with Hibernate.** Each statement above is reachable — `StatelessSession.upsert`, a lock-timeout
  hint for `SKIP LOCKED`, native queries for the rest — and each of them is SQL again, behind a layer
  with its own semantics. Flush is deferred, so a violated constraint fails at flush or commit, away
  from the operation that broke it. Hibernate turns off insert batching for identity keys, which
  V2 made the convention, and batching is what bulk recomputation needs. The generated kind columns and
  the composite foreign keys map awkwardly. What would remain as a genuine gain is create, read, update
  and delete over the handful of `person` tables, which does not pay for a second persistence model.
- **Spring Data JDBC.** Lighter, with no persistence context and no lazy loading. But saving an
  aggregate deletes and re-inserts the members of its collections, which fails against — or, with
  cascades, destroys — history that other tables reference. Its derived queries cover none of the
  statements above, so the SQL is written by hand anyway.
- **jOOQ.** Typed SQL with column names checked by the compiler, and the one serious alternative. Its
  generated code needs the schema at build time: either a database during code generation or jOOQ's own
  parser over the migrations, which then has to understand every Postgres feature the schema uses. That
  is a second build pipeline and a new dependency, justified by a volume of SQL that does not exist yet.
- **Hand-written SQL through `JdbcClient`.** Already on the classpath through the JDBC starter, with
  named parameters and row mapping and nothing else.

## Decision

Persistence is hand-written SQL through Spring's `JdbcClient`. No ORM, no repository framework.

Rules that come with it:

1. **Each table has one writing package**, listed in `docs/design/modules.md`. Other packages ask the
   owner rather than writing its rows. Where a table carries a cached projection that another package
   computes — presence in `radar.posting` — that package writes those columns only, and modules.md
   names them.
2. **Reads may join freely** across the tables of the reader's own context and of the contexts it
   depends on: the read side — search, market, report — is joins by nature. Two exceptions:
   `harvest` reads nothing in `radar` or `person` (ADR-0011, rule 1), and `radar.search` and
   `radar.market` read nothing in `person`, because the index and the slices are what the public
   instance exposes (ADR-0015).
3. **Values are always bound as named parameters.** A statement's text never contains a value, and an
   identifier is never taken from input.
4. **Writes are race-safe by key:** `ON CONFLICT` on the natural key, never a check followed by an insert
   (ADR-0006).
5. **Work on sets is done by set statements** or JDBC batches, never by a loop of single-row statements
   over the result of a query.
6. **A refused statement is handled where it happens.** Where a conflict is an expected outcome — an
   event already queued, a posting already known — the statement says so with `ON CONFLICT`, and a
   refusal that still arrives is an error that propagates. Nothing is caught and ignored.
7. **Rows map to records**, and keys to the typed id records of the schema conventions (`RunId`,
   `SnapshotId`).
8. **Every statement is tested against a real Postgres** through Testcontainers, sharing one container
   across the suite (ADR-0012). Never against a mock or an in-memory database: the constraints under test
   are Postgres constraints.

Revisit jOOQ when either of these happens: queries assembled at run time from optional filters appear in
Postgres rather than in Elasticsearch, or a change to a column has to be followed through more
statements than the tests make comfortable.

## Consequences

Positive:

- The statements the design depends on are written as they run, and a reader sees exactly what reaches
  the database.
- Constraint violations fail at the statement, which is where the explicit handling of rule 6 needs
  them.
- Bulk recomputation and projection refreshes are single statements or batches rather than loops over
  managed entities.
- One fewer framework, and no second mental model beside the SQL.

Negative, accepted:

- Row mapping is written by hand for every query.
- A misspelt column fails at run time, not at compile time. The tests of rule 8 are what catch it, so a
  statement without a test is a defect.
- The single-writer rule is not enforced yet. A source scan for writing statements outside the owning
  package, in the manner of `SourceVocabularyTest`, arrives with the first repository in `src/main`
  (`docs/design/deferred.md`).

## Addendum, 2026-09-29: the single-writer rule is checked

The rule arrived with the first SQL in `src/main`. `TableWritersTest` reads the SQL in the Java sources
and fails on an insert, update, delete or merge of a table outside its writing package, on a write to a
table modules.md gives no writer, and on any mention of `person` tables in `radar.search` or
`radar.market`. Like the other scanners it is tested against deliberate violations. It does not tell
columns apart: a package allowed to update some columns of a table could update the others too, so the
column exceptions of modules.md are held by review.

## Addendum, 2026-09-30: transactions are declared on the method

The first transactional code opened its transactions through a `TransactionTemplate`, because its
components were `final` and Spring cannot proxy a final class. That read as a workaround, and `final`
would have stood in the way of extending a component later. Reversed by the owner's decision:

- **Components are not `final`.** The modifier stays only where Checkstyle's `FinalClass` asks for it:
  classes whose constructors are all private, which nothing outside could extend anyway. SpotBugs'
  `CT_CONSTRUCTOR_THROW`, which reads a non-final class whose constructor can throw as open to a finalizer
  attack, is excluded in `config/spotbugs/exclude.xml`: that attack needs hostile code inside the JVM and
  finalization, which Java has deprecated for removal (JEP 421).
- **The method that is a unit of work carries `@Transactional`:** `ConfigurationImport.importFrom`, each
  method of the fetcher's `Intake`, `FetchAttempts.recordVerdict`. A method that is only one part of its
  caller's unit declares `propagation = MANDATORY`, so it refuses to run alone instead of leaving half an
  import: `CompanyImport.importFile`, `IntentImport.importFile`.
- **The fetch's refusal to run inside a transaction stays a check in code**, not `propagation = NEVER`.
  NEVER opens an empty transaction scope, and Spring keeps the first connection used inside one bound to
  the thread until the scope ends — here, across every network wait of the fetch. Measured on Spring
  Framework 7 before choosing, as was the next point.
- Package-private methods may carry the annotation: Spring reads it on non-public methods of class-based
  proxies, which is what Boot creates.

Declared transactions fail quietly in three ways, and `TransactionDeclarationsTest` checks the main code
for each, every check shown to fail on a deliberate violation:

- **Spring opens a transaction only for a call that reaches the bean through its proxy.** The test fails
  when a declaring class is final, a declared method is final, private or static, the class is not a
  proxied bean, or Spring reads no transaction from it.
- **A method that ends with a checked exception commits what it wrote**, unlike a `TransactionTemplate`,
  whose callback cannot throw one. The test fails on a declared method that throws a checked exception its
  `rollbackFor` does not name.
- **A proxy is built without running a constructor**, and a final method is one it cannot hand on to the
  real object, so the method runs against the proxy's own empty fields. The test fails on a final method,
  other than a private or static one, in any proxied bean.

Two cases no scan sees are held by review: a call from inside the same class, and an object built with
`new` — which is why `Intake` is a component of its own and the fetcher's test harness takes the context's
instance. The first shapes the run orchestration to come: a loop that commits once per item, like the two
commits per source of ADR-0006, calls a method of another component for each item, never one of its own.
