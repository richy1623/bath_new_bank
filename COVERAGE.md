# Test coverage

This file is generated. To update it, run `mvn clean verify -Pcoverage` and commit the new `COVERAGE.md`. Please don't edit it by hand.

Generated on 2026-12-03. Target: at least **95.0%** of lines.

**Lines: 97.9%, meets the 95.0% target.**

**Tests:** 506 run, 0 failed, 0 skipped.

| | Lines | Branches | Instructions | Methods |
|---|---|---|---|---|
| Covered | 97.9% (1133/1157) | 95.9% (625/652) | 98.7% (4824/4888) | 98.8% (162/164) |

## By package

| Package | Lines | Branches | Missed lines |
|---|---|---|---|
| `newbank.server` | 97.4% (907/931) | 95.7% (536/560) | 24 |
| `newbank.server.loans.models` | 100.0% (129/129) | 100.0% (12/12) | 0 |
| `newbank.server.loans.services` | 100.0% (97/97) | 96.3% (77/80) | 0 |

## By class

Lowest line coverage first.

| Class | Lines | Branches | Missed lines |
|---|---|---|---|
| `server.CustomerDatabase` | 95.5% (42/44) | 100.0% (16/16) | 2 |
| `server.NewBankClientHandler` | 95.6% (65/68) | 100.0% (26/26) | 3 |
| `server.NewBank` | 96.9% (587/606) | 94.9% (374/394) | 19 |
| `server.Account` | 100.0% (55/55) | 100.0% (20/20) | 0 |
| `server.Account.Status` | 100.0% (6/6) | - | 0 |
| `server.Customer` | 100.0% (55/55) | 100.0% (34/34) | 0 |
| `server.Customer.Role` | 100.0% (2/2) | - | 0 |
| `server.CustomerID` | 100.0% (4/4) | - | 0 |
| `server.LoanDatabase` | 100.0% (77/77) | 94.3% (66/70) | 0 |
| `server.Transaction` | 100.0% (14/14) | - | 0 |
| `server.loans.models.Account` | 100.0% (17/17) | 100.0% (2/2) | 0 |
| `server.loans.models.Customer` | 100.0% (25/25) | 100.0% (2/2) | 0 |
| `server.loans.models.LoanPayment` | 100.0% (18/18) | - | 0 |
| `server.loans.models.LoanRequest` | 100.0% (63/63) | 100.0% (2/2) | 0 |
| `server.loans.models.Money` | 100.0% (6/6) | 100.0% (6/6) | 0 |
| `server.loans.services.LoanService` | 100.0% (97/97) | 96.3% (77/80) | 0 |

## Not measured

These only wire the console, the sockets and the real data file together. The logic they call is tested.

- `newbank.client.ExampleClient`: the console client.
- `newbank.server.NewBankServer`: the socket accept loop.
- `newbank.server.NewBank.Holder`: the singleton holder, which opens the real data file.

For the line-by-line report, run the command above and open `target/site/jacoco/index.html` (it isn't committed).
