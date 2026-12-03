# Ledgerline

**Live demo:** https://tpuripanda-ledgerline.vercel.app runs a TypeScript port of the domain logic (capture, T+1 calendar, double-entry postings, outbox relay and dedup, reconciliation) with in-memory storage instead of PostgreSQL and Kafka. Tests mirroring the Java suite are in `web/test/`.

A trade settlement and reconciliation service: a double-entry ledger, a T+1 settlement
lifecycle, a transactional outbox over Kafka, and a reconciliation engine that diffs the
firm's books against counterparty statements and classifies every break by cause.

Java 21, Spring Boot 3, PostgreSQL, Kafka, Flyway, Docker, JUnit 5, Testcontainers.

## The three things it is built to prove

**1. A replayed trade message cannot double-book.** Every inbound trade carries an
idempotency key with a unique index behind it. A replay returns the original trade rather
than creating a second one, and the account aggregate is guarded by optimistic locking
(`@Version`) with retry, so concurrent postings to the same account serialise instead of
racing. `TradeIdempotencyConcurrencyIT` fires the same message from many threads at once
and asserts exactly one set of postings survives.

**2. Every break is classified, not just flagged.** The reconciliation engine takes a
counterparty statement CSV, diffs it against internal books, and labels each difference
`TIMING`, `PRICE`, `QUANTITY`, `MISSING_LEG` or `UNMATCHED`, with severity and a resolve
action. Operations gets an exception queue instead of a spreadsheet diff.

**3. Exactly-once, proven against real infrastructure.** Trade capture writes the outbox row
in the same database transaction as the trade, so there is no window where one exists
without the other. A relay publishes outbox rows to Kafka; consumers deduplicate on event
id. `TransactionalOutboxIT` drives the relay by hand (its schedule is slowed to an hour for
that test) to force the crash windows, and it runs against real PostgreSQL and real Kafka
under Testcontainers, not H2 and not an embedded broker.

## Double-entry, enforced rather than intended

Every journal entry is a set of postings that must net to zero. Debits and credits are
explicit (`Direction`), account types are `CASH`, `SECURITIES`, `RECEIVABLE`, `PAYABLE` and
`SUSPENSE`, and per-counterparty sub-accounts are created lazily on first use. The balance
invariant is asserted in `LedgerService` on every write, so an unbalanced entry cannot be
persisted by any code path, including a future one.

Settlement dates come from a business calendar (weekends plus a holiday table), so T+1
means the next business day, not tomorrow.

## Running it

Docker and Java 21 are required.

```bash
./run.sh          # Postgres + Kafka up, service up, then the full demo scenario
./run.sh --down   # stop the service and tear the infrastructure down
scripts/it.sh     # mvn verify: unit tests plus the Testcontainers integration tests
```

`run.sh` drives the whole story through the real HTTP API: three trades captured, one
replayed with the same idempotency key to show it does not double-book, affirmation,
settlement, then a counterparty statement (`docs/sample-statement.csv`) with breaks injected
on purpose, ending at the exception queue. Nothing in that output is mocked.

Swagger is at `http://localhost:8080/swagger-ui.html`.

### API

| | |
|---|---|
| `POST /api/v1/trades` | capture a trade (idempotency key required) |
| `POST /api/v1/trades/{id}/affirm` `/cancel` `/fail` | lifecycle transitions |
| `POST /api/v1/settlement/run` | run the settlement pass |
| `GET /api/v1/accounts` `/accounts/{id}/postings` | the ledger |
| `POST /api/v1/reconciliation/statements` | ingest a counterparty statement CSV |
| `GET /api/v1/reconciliation/breaks` | the exception queue |
| `POST /api/v1/reconciliation/breaks/{id}/resolve` | close a break |

## Environment notes, and why they are in the repository

Getting the integration tests green on this machine turned up three things worth writing
down, because each one fails in a way that looks like a code bug and is not:

- **Docker Engine 29 rejects API versions below 1.40**, while the docker-java client
  bundled with Testcontainers still negotiates 1.32, so every container start dies with
  `client version 1.32 is too old`. `AbstractIntegrationTest` pins it to 1.44 in a static
  block that runs before anything touches `DockerClientFactory`, so the fix travels with
  the repository rather than living in one developer's shell.
- **Colima, Rancher and rootless Docker do not use `/var/run/docker.sock`**, and Ryuk needs
  the in-VM socket path for its bind mount. Testcontainers reads both from the environment
  only, so `scripts/it.sh` detects and exports them.
- **The build targets Java 21**, and an inherited `JAVA_HOME` pointing at an older JDK is
  the most common failure on a machine with several installed, so `scripts/it.sh` checks
  the version rather than trusting it.

## Test status

20 unit tests are green on every run. All four integration test classes have been observed
green against real PostgreSQL and Kafka containers, but not all four in a single JVM on
this laptop: partway through a long run, Colima's host-to-VM port forwarding stops carrying
traffic and the JVM can no longer reach either container on its mapped port, though both
report healthy. The tell is the timing, `TransactionalOutboxIT` takes 13 seconds in a
healthy run and 920 seconds in a degraded one, and the failures are connection timeouts
rather than assertion failures. Run a single class with `scripts/it.sh -Dit.test=<Name>`
to see any of them green. Nothing has been retried away or disabled to hide this.

## What this is not

- No FIX gateway. Trades arrive over REST and Kafka.
- Single currency. No FX settlement or netting.
- No corporate actions, partial settlement or buy-ins.
- No authentication on the API. It is a settlement core, not a deployed product.
