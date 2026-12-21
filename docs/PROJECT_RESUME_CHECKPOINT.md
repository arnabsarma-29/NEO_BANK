# NeoBank Project — Resume Checkpoint & Project Memory
**Date:** 14 October 2026  
**Repository:** [https://github.com/rashidh22/NEO_BANK.git](https://github.com/rashidh22/NEO_BANK.git)  
**Branch:** `devRohan` (tracking `origin/devRohan`)  
**Base Commit:** `9c52427 Initial Commit`  
**Working Directory:** `D:\NEO_BANK`  

---

## 1. Project Setup & Infrastructure Reference

### Runtime & Build
- **Java Version:** Java 17 LTS (`OpenJDK 17.0.20.1`)
- **Build Tool:** Apache Maven 3.9.16
- **Architecture Style:** Event-driven microservices architecture with Transactional Outbox pattern

### Microservices
| Service | Port | Base Package | Primary Database | Role & Ownership |
| :--- | :---: | :--- | :--- | :--- |
| **Account Service** | `9081` | `com.neobank.account` | `neobank_account` | Customer-facing balance & transaction history read models |
| **Transfer Service** | `9082` | `com.neobank.transfer` | `neobank_transfer` | Transfer workflow, request-level idempotency & orchestration |
| **Ledger Service** | `9083` | `com.neobank.ledger` | `neobank_ledger` | Authoritative financial execution, double-entry bookkeeping, transactional outbox |
| **Schedule Service** | `9084` | `com.neobank.schedule` | `neobank_schedule` | Recurring schedule management, occurrence claiming & transfer dispatch |

### Local Infrastructure (Docker Compose & PostgreSQL)
- **PostgreSQL 17.11:** `localhost:5432` with databases `neobank_account`, `neobank_transfer`, `neobank_ledger`, and `neobank_schedule`.
- **Apache Kafka 4.2.2 (KRaft):**
  - Host access: `localhost:9092`
  - Docker network access: `kafka:29092`
  - Active topics: `ledger.balance-updated`, `ledger.transaction-created`
- **Redis:** `localhost:6379`
- **Keycloak:** Host port mapped to `8081:8080` (container port 8080) to prevent port collision.

### Key Configuration Properties & Environment Variables
- `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`
- `FLYWAY_USER`, `FLYWAY_PASSWORD`
- `KAFKA_BOOTSTRAP_SERVERS` (default: `localhost:9092`)
- `NEOBANK_LEDGER_OUTBOX_ENABLED` (default: `true`)
- `NEOBANK_ACCOUNT_KAFKA_ENABLED` (default: `true`)
- `NEOBANK_INTERNAL_TRANSFER_TOKEN` (used for Transfer → Ledger internal authentication)
- `neobank.schedule.transfer-service-token` (used for Schedule → Transfer internal authentication)

---

## 2. Approved Architectural Principles & Decisions

1. **Authoritative Source of Truth:**
   - Ledger Service is the sole authoritative system of record for all account balances, journal entries, and financial states.
   - Account Service maintains read-model projections synchronized asynchronously via Kafka.
2. **Double-Entry Bookkeeping:**
   - All balance changes in Ledger Service require paired debit and credit entries (`ledger_entries`) that strictly balance.
3. **Transactional Outbox & Reliable Delivery:**
   - Ledger mutations atomically write events to `outbox_events` in the same database transaction.
   - Background worker `LedgerOutboxPublisher` polls `PENDING` events, publishes them to Kafka with acks, and marks them `PUBLISHED` (with retry count tracking up to 5 retries before `FAILED`).
4. **Idempotent Projections & Deduplication:**
   - Account Service records every applied event ID in `processed_events`.
   - Any duplicate message or retry received by `AccountLedgerEventConsumer` is safely skipped without mutating balances or appending duplicate transaction records.
5. **Schedule Execution Decoupling:**
   - Schedule Service discovers due occurrences and dispatches execution via Transfer Service's internal scheduled execution endpoint (`/internal/transfers/scheduled-executions`), never calling Ledger Service directly.
   - Concurrency is managed via atomic occurrence claiming with 5-minute leases, worker IDs, and fencing tokens (`claim_version`).

---

## 3. Work Completed Today (14 October 2026)

### A. Live Schedule → Transfer → Ledger Flow Verification
- Implemented `ScheduledOccurrencePoller.java` in `schedule-service` running every 5 seconds (`@Scheduled(fixedDelay = 5000, initialDelay = 5000)`).
- Added `@EnableScheduling` to `ScheduleServiceApplication.java`.
- Verified live end-to-end execution without calling Transfer Service directly:
  - Schedule ID: `SCH-C60EC689`
  - Occurrence ID: `OCC-B9B51F06`
  - Transfer ID: `TRF-SCH-1426E592` (Amount: ₹100.00 INR)
  - Successfully transitioned both schedule and occurrence to `COMPLETED` (`execution_outcome: SUCCESS`).
  - Ledger double-entry transaction `TX-7ad0463c-c5a9-4094-a2a3-002fb237d764` committed with debit entry `ENT-00c84a75...` and credit entry `ENT-c41c1bc9...`.

### B. Ledger Outbox & Kafka Publication
- Implemented `LedgerOutboxPublisher.java` in `ledger-service`.
- Implemented `KafkaProducerConfig.java` providing explicit `KafkaTemplate<String, String>` and `ProducerFactory<String, String>`.
- Added `spring-kafka` dependency to `ledger-service/pom.xml`.
- Enabled outbox by default in `ledger-service/src/main/resources/application.yml` (`neobank.ledger.outbox.enabled: ${NEOBANK_LEDGER_OUTBOX_ENABLED:true}`).
- Live publication verified against local Kafka container (`localhost:9092`): all 6 pending events transitioned to `PUBLISHED` with timestamps.

### C. Account Kafka Consumer & Read-Model Projections
- Implemented `AccountLedgerEventConsumer.java` in `account-service` handling both `BALANCE_UPDATED` and `TRANSACTION_CREATED` events.
- Implemented `KafkaConsumerConfig.java` providing `ConsumerFactory<String, String>` and `ConcurrentKafkaListenerContainerFactory<String, String>` with `auto-offset-reset: earliest`.
- Added `@EnableKafka` to `AccountServiceApplication.java`.
- Enabled consumer by default in `account-service/src/main/resources/application.yml` (`neobank.account.kafka.enabled: ${NEOBANK_ACCOUNT_KAFKA_ENABLED:true}`).
- Added `spring-kafka` dependency to `account-service/pom.xml`.
- Live consumption verified against local Kafka container and PostgreSQL `neobank_account`:
  - `ACC-LIVE-TEST-SRC-01` read-model balance updated to **₹750.0000 INR**.
  - `ACC-LIVE-TEST-DST-01` read-model balance updated to **₹450.0000 INR**.
  - 4 transaction history read-model records created in `account_transactions`.
  - 6 events tracked in `processed_events`.
  - Duplicate payload delivery verified: returned `false`, skipped, zero duplicate changes.

### D. Preserved Live Financial Test Records
- `ACC-LIVE-TEST-SRC-01`: Current verified balance ₹750.0000 INR
- `ACC-LIVE-TEST-DST-01`: Current verified balance ₹450.0000 INR
- Transactions: `TRF-LIVE-TEST-001` (₹150.00) and `TRF-SCH-1426E592` (₹100.00)
- *Note:* These IDs are durable test records and must NOT be reused or reset.

---

## 4. Test Suite Execution Results

All four microservice automated test suites passed under Java 17 LTS:

| Service | Tests Run | Failures | Errors | Skipped | Status |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **`account-service`** | 29 | 0 | 0 | 1 | **BUILD SUCCESS** |
| **`ledger-service`** | 52 | 0 | 0 | 9 | **BUILD SUCCESS** |
| **`schedule-service`** | 75 | 0 | 0 | 3 | **BUILD SUCCESS** |
| **`transfer-service`** | 95 | 0 | 0 | 0 | **BUILD SUCCESS** |
| **Total Automated Tests** | **251** | **0** | **0** | **13** | **ALL GREEN** |

*(Skipped tests are optional PostgreSQL/Kafka live harness tests gated by `@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_PASSWORD", matches = ".+")` to ensure CI pipelines without live databases pass cleanly).*

---

## 5. Current Git Status & Pending Changes

- **Branch:** `devRohan` (up to date with `origin/devRohan`)
- **Staged Changes:** None (`git diff --cached` is empty)
- **Modified Tracked Files:**
  1. `backend/services/account-service/src/main/java/com/neobank/account/AccountServiceApplication.java`
  2. `backend/services/account-service/src/main/resources/application.yml`
  3. `backend/services/ledger-service/src/main/resources/application.yml`
- **Untracked Additions:**
  1. `backend/services/account-service/src/main/java/com/neobank/account/config/KafkaConsumerConfig.java`
  2. `backend/services/account-service/src/test/java/com/neobank/account/it/PostgresKafkaAccountConsumerTest.java`
  3. `backend/services/ledger-service/src/main/java/com/neobank/ledger/config/KafkaProducerConfig.java`
  4. `backend/services/ledger-service/src/test/java/com/neobank/ledger/it/PostgresKafkaLedgerOutboxTest.java`
  5. `docs/PROJECT_RESUME_CHECKPOINT.md`
- **Integrity Check:** `git diff --check` passed with zero errors.
- **Git Push Checkpoint:** No commit or push has been performed.

---

## 6. Tomorrow's Resume Point & Next Steps

When resuming work tomorrow:
1. **Inspect Git Working Tree:** Run `git status` to verify working tree matches the state documented above.
2. **Review Changes:** Review `git diff` and unstaged files to ensure only intended integration code is staged.
3. **Commit & Push (With User Approval):**
   - Stage the changes:
     ```bash
     git add backend/services/account-service/ backend/services/ledger-service/ docs/PROJECT_RESUME_CHECKPOINT.md
     ```
   - Commit with a clear, descriptive message (e.g. `feat(integration): complete Ledger to Account Kafka outbox synchronization and pre-push verification`).
   - Push to `origin/devRohan` upon explicit user approval.
   - Verify remote state with `git status` and `git log -1`.
4. **Next Development Objective:** Prompt the user for the next priority feature/epic from the NeoBank roadmap (e.g., API Gateway routing, Keycloak JWT token propagation, Transfer idempotency edge cases, or Frontend account dashboard integration).
