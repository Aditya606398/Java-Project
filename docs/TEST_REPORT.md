# MatchBook — Regression Test Report

## Build verification

- Java application: compiled with `javac --release 17 -encoding UTF-8 -Xlint:all -Werror`.
- Test source: compiled against the Java 17 API with the same warning checks.
- Compiler warnings: none; warnings are treated as errors in the final verification.
- Test framework: dependency-free Java test harness (`matchbook.tests.ProjectCoreTests`).

## Automated regression checks

| Test | Expected behaviour |
|---|---|
| Currency parsing/display | Exact rupee-to-paise conversion; rejects precision beyond two decimals; groups INR output and keeps CSV numeric values ungrouped |
| Partial fill | 5-share resting order matched by 3 shares leaves 2; trade row records quantity 3 |
| Ask-side price-time priority | Best ask is consumed first; FIFO order is preserved at the same price |
| Bid-side price priority | Highest resting bid is matched first |
| Non-crossing orders and snapshots | BUY below the ask remains open; a displayed copy cannot mutate the live book |
| Open-order restore | Open order and remaining quantity are reloaded by a new service instance |
| Multi-stock isolation | Clearing RELIANCE does not cancel a TCS order |
| Cancellation and ownership | Only the owner can cancel; partially-filled cancellation preserves executed and unfilled quantities separately |
| Self-trade prevention | Opposing orders owned by the same user do not create a trade |
| Invalid order inputs | Out-of-band price, zero quantity, and unknown instrument are rejected before persistence |
| Authentication | Registration validation, salted password hashing, successful/failed login, and password recovery |
| Analytics | Trade count, total quantity, total value, simple average, VWAP and empty-report behaviour |
| Trade CSV round-trip | CSV quoting preserves commas and quotes; paise are exact |
| User-facing export | Trade export writes eight columns and an ungrouped decimal rupee value, so commas do not split a number |
| CSV import validation | Entire input is validated before any row is submitted |
| Concurrent order submissions | Multiple producer threads submit orders; the matching engine serializes order-book changes |
| Producer-consumer | 45 trades, more than the queue capacity, are persisted and included in analytics |

## Test execution

Run `test-windows.ps1` on Windows PowerShell or `scripts/test.sh` on Linux/macOS. The tests use a test-only in-memory `DatabaseManager` subclass. They exercise the service and business logic without requiring MySQL.

## Scope limitation

A MySQL Server process was not available in the isolated audit environment, so live JDBC authentication, table creation/migration, SQL transaction rollback, and restart persistence could not be exercised here. Those must be verified on the developer's local MySQL Server by running the application and the two-user matching scenario in the README. Successful Java compilation and in-memory regression tests do not prove live database integration.

## Audit conclusion

The automated suite contains 17 regression checks and passed during the review run. It includes authentication/password recovery, both sides of best-price priority, price-time FIFO, partial fill followed by cancellation, concurrent order submission, CSV file round-tripping/export/import, analytics, and a producer-consumer workload larger than the bounded queue capacity. The live database path remains a required local integration check. Known project boundaries and unimplemented syllabus topics are listed in the README and project walkthrough; this project is not represented as a production exchange.
