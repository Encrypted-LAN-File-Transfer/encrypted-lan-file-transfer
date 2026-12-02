# M5 validation report

**Date:** 2026-12-02  
**Scope:** persistence, contacts, configuration, logging, build and documentation.  
**Documentation branch:** `docs/M5-EX03-finalize-documentation`  
**Reviewed baseline:** `459853ef481666feece93e8f74966a19aa2a6e7a` (develop snapshot supplied as a Git archive).

## 1. Baseline validation

The reviewed snapshot contains 26 Java test source classes. This is a count of classes, not of executed test cases. The following results were reported by the M5 developer on the local workstation; raw execution reports have not yet been supplied.

| Check | Reported result |
| --- | --- |
| Java 21 | Confirmed |
| Configuration and logging tests | Passed |
| Persistence and contact tests | Passed |
| Full Maven verification | BUILD SUCCESS |
| CI workflow configuration | Reviewed |
| Remote GitHub Actions execution | Not verified |

### Full Maven run — reported Surefire totals

| Metric | Result |
| --- | --- |
| Tests run | 366 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 1 |
| Passed (derived) | 365 |

The M5 developer reported these aggregated Surefire totals on 2026-12-02. All 365 non-skipped tests passed (100% of executed tests; 99.73% of all reported cases). The skipped test identity and reason, raw XML reports, and exact tested commit remain unconfirmed. A successful local build does not establish that remote CI passed.

## 2. Reproduction

From the repository root on a clean checkout with Java 21 and Maven:

```powershell
java -version
mvn -version
git rev-parse HEAD
mvn "-Dtest=AppConfigTest,LoggingConfigTest" test
mvn "-Dtest=DatabaseTest,ContactRepositoryTest,ContactServiceImplTest,ContactValidatorTest,TransferRecordTest,TransferRecordRepositoryTest" test
mvn -B clean verify
```

Use the final Maven summary or the `target/surefire-reports/TEST-*.xml` files from the full run. Capture the totals before another test execution overwrites reports. The [CI workflow](../../.github/workflows/ci.yml) runs full Maven verification on Ubuntu with Temurin Java 21 for pushes and pull requests targeting `main` or `develop`.

## 3. Baseline coverage inventory

| Area | Existing test classes | Validation scope |
| --- | --- | --- |
| Configuration | AppConfigTest | Configuration loading and validation |
| Logging | LoggingConfigTest | Logging initialization and levels |
| Contacts | ContactRepositoryTest, ContactServiceImplTest, ContactValidatorTest | Persistence, service and input validation |
| Database | DatabaseTest | Database initialization |
| History | TransferRecordTest, TransferRecordRepositoryTest | Record validation and persistence |

This inventory identifies source files in the baseline; it is not a measured code coverage report.

## 4. Separate feature branches — historical results

The following checks were reported by the M5 developer in earlier development sessions. They are not results of the baseline Maven run above and the feature branches are not assumed merged.

| Ticket | Reported validation | Remaining work |
| --- | --- | --- |
| M5-18 | Listener and repository tests passed after corrections; targeted duplicate handling implemented | Register listener on real M7 service; joint terminal-state and persistence tests |
| M5-EX01 | 13/13 functional checks; final build successful | Review and merge |
| M5-EX02 | 10/10 manual checks for button removal; 10/10 for simulation logic removal; indicator cleanup and final build reported successful; UI handover 6/6 | M6/M7 runtime UI integration and end-to-end validation |

### M5-18 acceptance checks still pending

- Register `TransferHistoryListener` on the real service before transfers begin.
- Verify terminal notifications for COMPLETED, REJECTED, FAILED and CANCELLED.
- Verify timestamps, non-terminal filtering, duplicate notifications and persistence after reopening SQLite.
- Coordinate listener lifecycle, callback threading and error handling with M7.

See [M5/M7 integration contract](../integration/m5-m7-contract.md).

### M5-EX01 manual validation procedure (feature branch)

Use an isolated test database with known history records, never production history. Verify cancellation preserves records, confirmation removes records, and reopening the application shows the same persisted result. Restore the original database configuration after testing.

### M5-EX02 scope boundary

Simulation removal and handover were completed by M5 on its feature branch. The real RSA fingerprint, TCP status, transfer progress, send/receive and cancellation integration remain with the UI and service owners. No end-to-end encrypted transfer or security guarantee is established by these checks.

## 5. Documentation and conclusion

The M5 documentation describes the reviewed baseline separately from pending feature branches. Database documentation is maintained without schema changes. See [README](../../README.md), [architecture decisions](../decisions.md), [conceptual model](../database/mcd.md), [ER diagram](../database/er-diagram.md) and [data dictionary](../database/data-dictionary.md).

Local build success and historical feature validations are reported, not independently reproduced for this report. Aggregated Surefire totals have been reported; raw XML evidence, the skipped test reason, exact tested commit, remote CI status, final documentation link review and pull request approval remain to be recorded. M5-EX03 can be reviewed independently against develop; the M5-18 runtime blocker does not prevent documentation review.
