# MatchBook — Code Walkthrough and Viva Notes

This document describes the implementation in the source tree. Use it together with the code: the source is authoritative if a comment or explanation ever differs from a method's behaviour.

## 1. Start-up path

`matchbook.Main.main()` is the entry point.

1. It creates `DatabaseManager` and opens/configures the JDBC connection with `initialize()`.
2. `DatabaseManager.initialize()` creates the schema if needed, seeds the ten stock instruments if the table is empty, and applies the `stock_id` migration for legacy orders/trades tables.
3. `AuthenticationService` is created for registration/login/password recovery.
4. `ExchangeService` loads persisted open orders into the in-memory books and starts the dedicated `MatchingEngine` thread.
5. `TerminalMenu.start()` runs the login/register menu. When the menu exits, the application stops bots, shuts down the matching thread and closes the database connection.

## 2. Package map

| Package | Responsibility | Important files |
|---|---|---|
| `matchbook.model` | Domain data and order state | `Order`, `Trade`, `Stock`, `User`, `OrderSide`, `OrderStatus` |
| `matchbook.orderbook` | Instrument-specific price levels | `OrderBook`, `MultiStockOrderBook` |
| `matchbook.service` | Application business rules | `ExchangeService`, `AuthenticationService` |
| `matchbook.db` | MySQL schema and persistence | `DatabaseManager` |
| `matchbook.concurrency` | Event and background work queues | `OrderEvent`, `OrderEventQueue`, `TradeProcessingQueue`, `ConcurrentTradeProcessor` |
| `matchbook.storage` | User CSV import/export | `CsvService` |
| `matchbook.persistence` | Generic CSV repository abstraction | `CsvMapper`, `CsvRepository`, `TradeCsvMapper`, `TradeCsvRepository`, `TradeRepository` |
| `matchbook.analytics` | Trade metrics | `TradeAnalytics`, `TradeAnalyticsReport` |
| `matchbook.trader` | Demo bot threads | `AutomatedTrader` |
| `matchbook.cli` | Input/output and menu navigation | `TerminalMenu` |
| `matchbook.util` | Financial formatting/conversion | `MoneyUtils` |

## 3. What happens when an order is placed?

1. The menu asks for BUY/SELL, a rupee price, and quantity. `MoneyUtils.parseRupeesToPaise()` converts the input to integer paise; values with more than two decimal places are rejected.
2. `ExchangeService.placeOrder()` checks the side, price, quantity, instrument, and current price band. It creates an `Order` and wraps it in an `OrderEvent`.
3. The event enters the bounded `OrderEventQueue`. The calling menu waits for that event's completion latch.
4. The one `MatchingEngine` thread removes events from the queue. A single `orderBookLock` protects order-book access, including reads and cancellation.
5. `processOrder()` re-checks the current instrument price band, writes the new order to MySQL, and repeatedly asks `MultiStockOrderBook` for the best opposite order for the same stock.
6. A BUY crosses an ask when `buyLimit >= bestAsk`; a SELL crosses a bid when `sellLimit <= bestBid`.
7. The execution price is the resting order's price. Executed quantity is the minimum of the incoming and resting remaining quantities.
8. `DatabaseManager.recordTradeExecution()` saves the trade, updates both order states, and updates the instrument's last traded price in one JDBC transaction. If any SQL statement fails, it rolls back.
9. Only after the database call succeeds does `ExchangeService` mutate the in-memory order objects and remove fully filled resting orders.
10. Any incoming unfilled quantity is added to the book. If no order crosses, the full order is booked.

## 4. Why these collections?

### `TreeMap<Long, ArrayDeque<Order>>` in `OrderBook`

- The map key is the limit price in paise.
- BUY prices use a reverse-order comparator so the highest bid is first.
- SELL prices use natural ascending order so the lowest ask is first.
- Each map value is an `ArrayDeque<Order>` for one price level.
- `addLast()` preserves arrival order. The first order in the queue gets priority when prices are equal.
- This is the price-time priority rule: best price first, then FIFO within that price.

### `HashMap<Integer, OrderBook>` in `MultiStockOrderBook`

The key is `stock_id`; each instrument has its own `OrderBook`. A RELIANCE order cannot match against a TCS order.

### Lists and queues elsewhere

- `ArrayList` holds report/result snapshots and user-visible lists.
- `LinkedList` backs the bounded order-event `Queue` in this implementation.
- `ArrayDeque` backs the post-trade producer-consumer queue.
- `Map`/`TreeMap` group aggregate traded quantity by price.

## 5. Order state and quantities

`Order` stores the original quantity, remaining quantity, and status.

- `OPEN`: nothing has executed; remaining equals original quantity.
- `PARTIALLY_FILLED`: some shares executed and some remain.
- `FILLED`: no shares remain because all original shares executed.
- `CANCELLED`: the remaining unfilled portion was cancelled. `remainingQuantity` is retained so the order history can distinguish executed shares from cancelled shares.

`getExecutedQuantity()` is `originalQuantity - remainingQuantity`. For a cancelled, partially filled order, it reports only the shares that actually traded.

## 6. Database and JDBC

`DatabaseManager` owns a single JDBC connection. Its public database methods are synchronized, so this connection is not used by concurrent calls at the same time. Statements use `PreparedStatement` and try-with-resources closes statements/result sets.

A trade execution is multi-row work, so it uses:

- `setAutoCommit(false)` to start the transaction;
- insert a row in `trades`;
- update `stocks.current_price_paise` and its allowed band;
- update the incoming and resting `orders` rows;
- `commit()` if all operations succeed;
- `rollback()` if any statement fails;
- restore the connection's previous auto-commit setting.

This transaction behaviour is implemented in the Java source but must be demonstrated against a real MySQL server during local integration testing; the automated regression suite uses a fake database.

## 7. Concurrency design

There are two separate concurrency demonstrations.

### Matching engine

Users/bots can submit order events from different threads. `OrderEventQueue` is bounded and synchronized. `wait()` blocks a producer when the queue is full and blocks the consumer when it is empty. `notifyAll()` wakes waiting threads when queue state changes. One matching-engine thread processes order events sequentially so two order matches cannot mutate the same book at the same time.

### Post-trade processing

`ConcurrentTradeProcessor` first takes an immutable snapshot (`List.copyOf`) of the completed trades. A fixed thread pool then runs:

- producer task: places snapshot trades on a bounded queue;
- consumer task: drains the queue and saves a CSV snapshot;
- analytics task: computes a report from the same snapshot.

This is a post-trade demonstration; the worker threads do not access the live order book or shared JDBC connection.

## 8. Currency handling

Prices are stored as `long` paise, where 100 paise = ₹1.00. The program does not use `double` for order prices. `MoneyUtils` parses input with `BigDecimal`, requires no more than two decimal places, and displays grouped rupee strings such as `₹2,450.00`.

## 9. Suggested demo scenario

Use two registered users and the default RELIANCE instrument.

1. User A sells 5 shares at ₹2,450.00.
2. View the book: 5 shares should be on the SELL side.
3. User B buys 3 shares at ₹2,450.00.
4. One trade for 3 shares should execute at ₹2,450.00.
5. The buyer order should be `FILLED`; the seller order should be `PARTIALLY_FILLED` with 2 remaining.
6. User A cancels the remaining amount. It should become `CANCELLED`, with 3 executed and 2 unfilled.
7. Review both users' order/trade history and run analytics.

Do not clear application data on the account used for the demonstration.

## 10. Likely viva questions

**Why use integer paise instead of `double`?**

Binary floating-point cannot exactly represent many decimal fractions. Storing the price as integer paise gives exact two-decimal price comparisons and matching.

**Why TreeMap?**

The matching engine must find the best price quickly and iterate price levels in sorted order. A reverse comparator makes the highest BUY price first; natural order makes the lowest SELL price first.

**Why ArrayDeque for each price level?**

Orders at an identical price need FIFO order. `addLast()` and `peekFirst()` implement that queue behaviour.

**Why is the execution price the resting order's price?**

The resting order was already in the book; the incoming order crossed its limit. The simulator uses the resting limit as the transaction price.

**Why have one matching thread?**

It serializes order-book mutations. Producers may submit concurrently, but the matching operation itself is sequential to avoid concurrent modification/race conditions within the same book.

**What is the transaction protecting?**

The trade row, both changed order rows, and stock's latest price must succeed or fail together. Otherwise the database could record a trade without the corresponding remaining quantities.

**What is the difference between `run()` and `start()`?**

Calling `run()` directly executes on the current thread. Calling `start()` asks the JVM to create/schedule a new thread that later invokes `run()`.

**Why use `PreparedStatement`?**

It binds values separately from SQL text, helps prevent SQL injection for parameterized values, and can reuse the prepared statement structure.

**What does VWAP mean?**

Volume-weighted average price = total traded value divided by total quantity. It weights each execution price by the number of shares traded.

**Does this project connect to the real stock market?**

No. It is a local simulator with seeded stock instruments and local MySQL persistence.

## 11. Topics to study separately

The code does not implement every syllabus item. Study `HashSet`, `LinkedHashSet`, `TreeSet`, `LinkedHashMap`, `PriorityQueue`, `Iterator`/`ListIterator`, `Comparable`, `StringBuffer`, `StreamTokenizer`, and the specific byte/character stream classes separately. The project's Stream API use is limited to `stream().anyMatch()` and related collection pipeline operations are not a major feature.
