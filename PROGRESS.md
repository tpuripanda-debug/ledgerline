# PROGRESS

## Done

- [x] Double-entry ledger: accounts, journal entries, postings, balanced-entry invariant
- [x] Account types: cash, securities, receivable, payable, suspense; per-counterparty sub-accounts created lazily
- [x] Trade lifecycle state machine: NEW to AFFIRMED to SETTLING to SETTLED, plus FAILED and CANCELLED
- [x] T+1 settlement dates over a business calendar (weekends and holiday table)
- [x] Idempotency keys with a unique index, so a replayed trade message is a no-op returning the original result
- [x] Optimistic locking (`@Version`) on the account aggregate, with retry
- [x] Transactional outbox: outbox row written in the same transaction as the trade, relay publishes to Kafka
- [x] Consumer-side deduplication by event id (`processed_events`), giving exactly-once effects
- [x] Reconciliation engine: counterparty statement CSV in, breaks classified TIMING / PRICE / QUANTITY / MISSING_LEG / UNMATCHED
- [x] Exception queue REST API with resolve
- [x] Flyway migrations V1 to V5, OpenAPI/Swagger, actuator health
- [x] 20 unit tests (green, fast, no infrastructure)
- [x] 4 Testcontainers integration test classes against real PostgreSQL and Kafka (see the status note below)
- [x] `docker/docker-compose.yml`, `run.sh` (full demo scenario), `scripts/it.sh` (portable IT run)

## Test status, precisely

| | |
|---|---|
| Unit tests | 20/20 green, every run |
| `TransactionalOutboxIT` | 3/3 green against real PostgreSQL and Kafka |
| `TradeLifecycleIT` | 3/3 green |
| `TradeIdempotencyConcurrencyIT` | 1/1 green when run on its own (about 6s) |
| `ReconciliationApiIT` | 1/1 green when run on its own (about 6s) |

Every integration test has been observed passing against real containers. What does not
hold on this machine is running all four classes in one JVM: partway through, the Docker
host-to-VM port forwarding stops carrying traffic, and the JVM can no longer reach either
Postgres or Kafka on their mapped ports even though `docker ps` shows both containers
healthy and up. The signature is unmistakable in the timings: `TransactionalOutboxIT`
takes 13 seconds in a healthy run and 920 seconds in a degraded one, and the failures are
connection timeouts (`total=0, active=0, idle=0`), not assertion failures. This is a
Colima networking limitation on this laptop, not a defect in the service, and it is
written down here rather than hidden behind a retry or a disabled test.

## Environment fixes made while getting the integration tests green

- Docker Engine 29 rejects the docker-java API version Testcontainers negotiates by
  default (1.32, minimum supported is 1.40). Pinned to 1.44 in `AbstractIntegrationTest`
  so the fix lives in the repository.
- Colima does not use `/var/run/docker.sock`, and Ryuk needs the in-VM socket path for its
  bind mount. Both are environment-only settings in Testcontainers, so `scripts/it.sh`
  detects and exports them.
- The build targets Java 21; `scripts/it.sh` checks the inherited `JAVA_HOME` version
  rather than trusting it, because a machine with several JDKs will otherwise fail with
  "release version 21 not supported".

## Not done, deliberately out of scope

- [ ] FIX inbound gateway (trades arrive over REST/Kafka today)
- [ ] Multi-currency FX settlement and netting
- [ ] Corporate actions, partial settlement, buy-ins
- [ ] Authentication and authorisation on the API
- [ ] A UI for the exception queue (it is REST plus Swagger today)
