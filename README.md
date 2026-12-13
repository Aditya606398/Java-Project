# MatchBook — Java Limit Order Book Simulator

MatchBook is a **terminal-based educational stock-market simulator**. Users can register, submit BUY/SELL limit orders, inspect order books, cancel their open orders, review executed trades, run trade analytics, import/export CSV files, and demonstrate concurrent post-trade processing.

It is a simulation. It does not connect to NSE/BSE, place real trades, hold money or shares, or implement production exchange risk controls.

## 1. Requirements

- JDK 17 or later (`java -version` and `javac -version` must work).
- MySQL Server 8.0 or compatible, running locally or at a configured host.
- The MySQL Connector/J JAR already included in `lib/`.
- VS Code is optional; the project can be compiled from a terminal.

## 2. Folder structure

```text
MatchBook/
├── lib/                         # MySQL JDBC driver required at runtime
├── matchbook/                   # Application source code
│   ├── Main.java                # Application entry point and shutdown
│   ├── analytics/               # Trade statistics and report formatting
│   ├── cli/                     # Terminal menus and user interaction
│   ├── concurrency/             # Order events and producer/consumer queues
│   ├── db/                      # MySQL schema, queries and transactions
│   ├── exceptions/              # Custom checked exceptions
│   ├── model/                   # User, Stock, Order, Trade and enums
│   ├── orderbook/               # Price levels and per-stock order books
│   ├── persistence/             # Generic CSV repository and trade mapper
│   ├── service/                 # Authentication and exchange business logic
│   ├── storage/                 # User-facing order import and trade export
│   ├── trader/                  # Automated order-submitting demo bots
│   └── util/                    # Currency conversion and display helpers
├── tests/                       # Dependency-free automated regression tests
├── scripts/                     # Windows and Linux compile/run/test scripts
├── docs/                        # Project walkthrough and test evidence
├── samples/                     # Example input CSV files
├── data/                        # Runtime CSV output (created when needed)
├── .gitignore
├── README.md
├── run-windows.ps1
└── test-windows.ps1
```

Generated `.class` files are deliberately not included. They are recreated by the build scripts from the Java source files.

## 3. Configure MySQL

Start MySQL Server and execute the following in MySQL Workbench or the MySQL shell. The example credentials are for a local academic demonstration only.

```sql
CREATE DATABASE IF NOT EXISTS matchbook
    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

CREATE USER IF NOT EXISTS 'matchbook'@'localhost'
    IDENTIFIED BY 'matchbook123';
ALTER USER 'matchbook'@'localhost'
    IDENTIFIED BY 'matchbook123';

GRANT ALL PRIVILEGES ON matchbook.* TO 'matchbook'@'localhost';
FLUSH PRIVILEGES;
```

On first successful connection, `DatabaseManager.initialize()` creates the `users`, `stocks`, `orders`, and `trades` tables and seeds ten sample instruments if the `stocks` table is empty. It also performs a small migration for older schemas that do not contain `stock_id` in the orders or trades tables. Existing application data is not automatically deleted.

### Optional database configuration

The defaults are:

- URL: `jdbc:mysql://localhost:3306/matchbook?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC`
- User: `matchbook`
- Password: `matchbook123`

Override them with environment variables rather than editing source code:

**Windows PowerShell**

```powershell
$env:MATCHBOOK_DB_URL = "jdbc:mysql://localhost:3306/matchbook?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
$env:MATCHBOOK_DB_USER = "matchbook"
$env:MATCHBOOK_DB_PASSWORD = "your-local-password"
```

**Linux/macOS**

```bash
export MATCHBOOK_DB_URL='jdbc:mysql://localhost:3306/matchbook?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC'
export MATCHBOOK_DB_USER='matchbook'
export MATCHBOOK_DB_PASSWORD='your-local-password'
```

## 4. Run in VS Code on Windows

1. Extract the ZIP.
2. In VS Code, select **File → Open Folder** and open the extracted `MatchBook` folder (the folder containing this README and `lib/`).
3. Open **Terminal → New Terminal** and confirm `java -version` and `javac -version` work.
4. Start MySQL Server and complete the database setup above.
5. Run the following from the project root:

```powershell
.\run-windows.ps1
```

If PowerShell blocks local scripts, run:

```powershell
powershell -ExecutionPolicy Bypass -File .\run-windows.ps1
```

The script sets UTF-8 terminal input/output, compiles every Java source against Java 17 with `--release 17 -Xlint:all -Werror`, and starts `matchbook.Main`. This is the recommended way to ensure the rupee symbol (`₹`) displays correctly in the VS Code terminal.

### Manual Windows commands

```powershell
chcp 65001
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
[Console]::InputEncoding = [System.Text.UTF8Encoding]::new($false)

New-Item -ItemType Directory -Force .\out | Out-Null
$javaFiles = Get-ChildItem .\matchbook -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
javac --release 17 -encoding UTF-8 -Xlint:all -Werror -cp ".\lib\*" -d .\out $javaFiles
if ($LASTEXITCODE -ne 0) { throw "Compilation failed." }
java '-Dfile.encoding=UTF-8' -cp ".\out;.\lib\*" matchbook.Main
```

## 5. Run on Linux/macOS

From the project root:

```bash
chmod +x scripts/*.sh
./scripts/run.sh
```

The script compiles the application and launches it. The MySQL Connector/J JAR is loaded from `lib/*`.

## 6. Run automated tests

The project includes a dependency-free regression suite. It uses an in-memory test double in place of a running MySQL server, so it checks the matching and application logic but does **not** prove that a live MySQL server is configured correctly.

**Windows PowerShell:**

```powershell
.\test-windows.ps1
```

**Linux/macOS:**

```bash
./scripts/test.sh
```

The 17 regression checks verify currency conversion, registration/login/password recovery, partial fills, both buy-side and sell-side price priority, FIFO at the same price, non-crossing orders, read-only order-book snapshots, open-order restoration, multi-stock isolation, partial-fill cancellation and ownership, self-trade prevention, invalid orders, analytics, CSV round-tripping/export/import, concurrent order submissions, and bounded producer-consumer processing.

## 7. Main application flow

1. Register a user or log in.
2. Select an instrument (RELIANCE is selected by default).
3. Submit a BUY or SELL limit order.
4. `ExchangeService` places the order event on a bounded queue.
5. The single matching-engine thread processes events sequentially.
6. `MultiStockOrderBook` finds the best opposing order for the selected instrument.
7. `OrderBook` applies price priority using `TreeMap` and FIFO priority at each price using `ArrayDeque`.
8. A crossing order matches at the resting order's price. Both order quantities, the trade record, and last-traded stock price are committed in one JDBC transaction.
9. The in-memory book is updated after the database transaction succeeds.
10. Users can inspect their order/trade history, view analytics, and export or import CSV files.

See [`docs/PROJECT_WALKTHROUGH.md`](docs/PROJECT_WALKTHROUGH.md) for the class-by-class map and viva explanations, [`docs/RUBRIC_MAPPING.md`](docs/RUBRIC_MAPPING.md) for the CE4 assessment mapping, and [`docs/TEST_REPORT.md`](docs/TEST_REPORT.md) for test evidence.

## 8. Order matching example

A SELL order rests in the book for 5 shares of RELIANCE at ₹2,450.00. Another user submits a BUY order for 3 shares at ₹2,450.00.

- The orders cross because the BUY limit is equal to or higher than the SELL limit.
- The trade executes at ₹2,450.00, the resting SELL order's price.
- The buyer's order becomes `FILLED`.
- The seller's order becomes `PARTIALLY_FILLED` with 2 shares remaining.
- If the seller later cancels the remaining quantity, the order becomes `CANCELLED`; its 2 unfilled shares are not miscounted as executed.

## 9. Menu options

### Login/register menu

| Option | Action |
|---:|---|
| 1 | Login |
| 2 | Register |
| 3 | Reset password using registered email and recovery answer |
| 4 | Exit |

### User menu

| Option | Action |
|---:|---|
| 1 | Place limit order |
| 2 | Cancel an open order belonging to the logged-in user |
| 3 | View the selected stock's order book |
| 4 | View the user's order history |
| 5 | View the user's trade history |
| 6 | Start 1–10 automated traders for the selected stock |
| 7 | Stop automated traders |
| 8 | Import orders from CSV |
| 9 | Export all completed trades to CSV |
| 10 | View trade analytics and optional queries |
| 11 | Run concurrent CSV persistence and analytics on a trade snapshot |
| 12 | Select a stock |
| 13 | Logout |
| 14 | Open the clear-data submenu |

The clear-data submenu asks for confirmation before it cancels open orders, deletes orders, deletes trades, or resets all application data. **Do not choose the reset/delete options in a demonstration database that contains data you need.**

## 10. CSV formats

### Order import file

Default path: `data/import_orders.csv`

```csv
side,priceRupees,quantity
SELL,2450.00,5
BUY,2450.00,3
```

Prices in this user-facing import file are rupees. All rows are validated before any are submitted. Invalid headers, prices, sides, or quantities reject the file before submission.

An example is included at `samples/orders_import_sample.csv`.

### User-facing trade export

Default path: `data/trades_export.csv`

```csv
tradeId,buyOrderId,sellOrderId,symbol,stockId,priceRupees,quantity,timestamp
```

### Concurrent persistence CSV

Default path: `data/concurrent_trades.csv`. This repository format stores `pricePaise` as an integer so that round-tripping does not introduce floating-point rounding.

## 11. Java concepts visibly used

| Area | Examples in this codebase |
|---|---|
| OOP | Classes, objects, constructors, encapsulation, service/model separation, enums, method overriding in tests |
| Collections | `TreeMap`, `ArrayDeque`, `ArrayList`, `LinkedList`, `HashMap`, `Queue`, `Map`, `List` |
| Generics | Generic `CsvRepository<T>` and `CsvMapper<T>` |
| Exceptions | Checked custom exceptions, validation exceptions, try/catch/finally, SQL error propagation |
| JDBC | `DriverManager`, `Connection`, `PreparedStatement`, `ResultSet`, CRUD, transaction/rollback |
| Concurrency | `Thread`, `Runnable`, `ExecutorService`, `Future`, synchronized methods/blocks, `wait()`, `notifyAll()` |
| Lambdas and method references | Queue callbacks, thread tasks, `Comparator`, Stream API `anyMatch()` |
| File handling | UTF-8 `BufferedReader`/`BufferedWriter`, `Files`, CSV read/write, atomic repository replacement |
| Numeric correctness | Integer paise for prices, `BigDecimal` for analytics and exact rupee/paise parsing |

### Syllabus topics not implemented as dedicated project features

This project does not demonstrate every item in the broader CE4 Java syllabus. In particular, it does not currently use `HashSet`, `LinkedHashSet`, `TreeSet`, `LinkedHashMap`, `PriorityQueue`, `Iterator`/`ListIterator`, `Comparable`, `StringBuffer`, `StreamTokenizer`, or the specific `FileInputStream`/`FileOutputStream`/`FileReader`/`FileWriter` classes. The project uses a limited Stream API operation (`stream().anyMatch()`), not a broad `filter/map/sorted/distinct/limit/skip` reporting pipeline. Study these separately if they are part of the examination syllabus; do not claim they are implemented in MatchBook.

## 12. Design boundaries and known limitations

- It is a single-process educational simulator, not an exchange-grade trading system.
- The matching engine processes order events on one dedicated thread. Other threads can submit events and automated traders; post-trade CSV persistence and analytics run concurrently on a separate executor.
- A single synchronized JDBC connection serializes database operations. This keeps this small project simple, but it is not a high-throughput connection-pool design.
- There is no wallet/cash balance, share inventory, margin, fees, settlement, exchange connectivity, live market feed, distributed failover, or production-grade audit/risk control.
- Self-trade prevention cancels the incoming order remainder when its best opposing order belongs to the same user; it does not search past that order for another counterparty.
- SQL transaction behaviour should be demonstrated against the MySQL instance used for the viva. The automated regression suite uses an in-memory test double and cannot replace that integration check.

## 13. Troubleshooting

| Symptom | Check |
|---|---|
| `javac` is not recognized | Install a JDK (not only a JRE) and add its `bin` directory to PATH. |
| MySQL communications failure | Start MySQL Server and confirm host/port in `MATCHBOOK_DB_URL`. |
| Access denied | Check `MATCHBOOK_DB_USER` and `MATCHBOOK_DB_PASSWORD`, then grant privileges on `matchbook`. |
| JDBC driver not found | Confirm `lib/mysql-connector-j-26.10.0.jar` is present and the classpath includes `lib/*`. |
| Rupee symbol displays as `?` on Windows | Run `run-windows.ps1`, which sets terminal code page and Java/PowerShell UTF-8. |
| `No line found` / input ended | Start a fresh terminal session and launch again; do not interrupt the application while it is waiting for input. |

## 14. Academic use

Use the code and walkthrough as a study aid. Before your evaluation, trace the actual methods, run the test script, demonstrate the project on your own MySQL setup, and be able to explain the design decisions and limitations in your own words. Follow your course's rules on permitted assistance and attribution.
