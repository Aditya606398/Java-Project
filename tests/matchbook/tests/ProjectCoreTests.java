package matchbook.tests;

import matchbook.analytics.TradeAnalytics;
import matchbook.analytics.TradeAnalyticsReport;
import matchbook.service.AuthenticationService;
import matchbook.exceptions.AuthenticationException;
import matchbook.model.User;
import matchbook.db.DatabaseManager;
import matchbook.exceptions.InvalidOrderException;
import matchbook.model.Order;
import matchbook.model.OrderSide;
import matchbook.model.OrderStatus;
import matchbook.model.Stock;
import matchbook.model.Trade;
import matchbook.persistence.TradeCsvRepository;
import matchbook.service.ExchangeService;
import matchbook.storage.CsvService;
import matchbook.util.MoneyUtils;
import matchbook.concurrency.ConcurrentTradeProcessor;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Dependency-free regression tests for the project's core behaviour.
 * Uses an in-memory DatabaseManager subclass so tests do not need a running MySQL server.
 */
public final class ProjectCoreTests {
    private static int passed;

    private ProjectCoreTests() {
    }

    public static void main(String[] args) throws Exception {
        run("exact rupee/paise conversion and display", ProjectCoreTests::testMoneyUtils);
        run("partial fill and remaining quantity", ProjectCoreTests::testPartialFill);
        run("price-time priority on the ask side", ProjectCoreTests::testPriceTimePriority);
        run("best bid priority on the buy side", ProjectCoreTests::testBestBidPriority);
        run("non-crossing orders remain open and snapshots are isolated", ProjectCoreTests::testNonCrossingOrders);
        run("open orders restore when the exchange service restarts", ProjectCoreTests::testOpenOrderRestore);
        run("separate order books and stock-specific clearing", ProjectCoreTests::testStockIsolation);
        run("cancellation preserves unfilled quantity and enforces ownership", ProjectCoreTests::testCancellation);
        run("self-trade prevention", ProjectCoreTests::testSelfTradePrevention);
        run("invalid order values are rejected", ProjectCoreTests::testInvalidOrders);
        run("registration, login and password recovery", ProjectCoreTests::testAuthentication);
        run("analytics calculations", ProjectCoreTests::testAnalytics);
        run("trade CSV round-trip with quoted fields", ProjectCoreTests::testTradeCsvRoundTrip);
        run("user-facing trade export format", ProjectCoreTests::testTradeExport);
        run("CSV order import validates all rows before submitting", ProjectCoreTests::testCsvImportValidation);
        run("concurrent order submissions are serialized", ProjectCoreTests::testConcurrentOrderSubmission);
        run("bounded producer-consumer processing", ProjectCoreTests::testConcurrentProcessing);
        System.out.println();
        System.out.println("RESULT: " + passed + " tests passed.");
    }

    private static void testMoneyUtils() {
        equal(245000L, MoneyUtils.parseRupeesToPaise("2450.00"), "rupees to paise");
        equal("₹2,450.00", MoneyUtils.formatRupees(245000), "currency format");
        expect(IllegalArgumentException.class,
                () -> MoneyUtils.parseRupeesToPaise("2450.001"), "more than two decimal places");
        expect(IllegalArgumentException.class,
                () -> MoneyUtils.parseRupeesToPaise("-1"), "negative amount");
    }

    private static void testPartialFill() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService exchange = new ExchangeService(db);
        try {
            String sellId = exchange.placeOrder(1, "seller", OrderSide.SELL, 245000, 5, 1);
            String buyId = exchange.placeOrder(2, "buyer", OrderSide.BUY, 245000, 3, 1);

            List<Order> book = exchange.getBookOrders(1);
            equal(1, book.size(), "only seller remainder is open");
            Order remainingSell = findOrder(book, sellId);
            equal(2, remainingSell.getRemainingQuantity(), "seller remainder");
            equal(OrderStatus.PARTIALLY_FILLED, remainingSell.getStatus(), "seller status");
            equal(0L, exchange.getBookOrders(1).stream()
                    .filter(order -> order.getOrderId().equals(buyId)).count(), "buyer fully removed");
            equal(1, exchange.getAllTrades().size(), "one trade created");
            Trade trade = exchange.getAllTrades().get(0);
            equal(3, trade.getQuantity(), "traded quantity");
            equal(245000L, trade.getPricePaise(), "execution price comes from resting order");
            equal(OrderStatus.FILLED, findOrder(db.getUserOrders(2), buyId).getStatus(), "buyer status persisted");
            equal(1, exchange.getMyTrades(1).size(), "seller sees the executed trade");
            equal(1, exchange.getMyTrades(2).size(), "buyer sees the executed trade");
        } finally {
            exchange.shutdown();
        }
    }

    private static void testPriceTimePriority() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService exchange = new ExchangeService(db);
        try {
            String firstAtBestPrice = exchange.placeOrder(1, "seller-one", OrderSide.SELL, 245000, 1, 1);
            String secondAtBestPrice = exchange.placeOrder(2, "seller-two", OrderSide.SELL, 245000, 1, 1);
            exchange.placeOrder(3, "seller-higher", OrderSide.SELL, 246000, 2, 1);
            exchange.placeOrder(4, "buyer", OrderSide.BUY, 247000, 3, 1);

            List<Trade> trades = db.getTrades();
            equal(3, trades.size(), "three matched shares");
            Trade first = trades.stream().filter(t -> t.getSellOrderId().equals(firstAtBestPrice)).findFirst().orElseThrow();
            Trade second = trades.stream().filter(t -> t.getSellOrderId().equals(secondAtBestPrice)).findFirst().orElseThrow();
            equal(firstAtBestPrice, trades.get(0).getSellOrderId(), "earliest order at the best price executes first");
            equal(secondAtBestPrice, trades.get(1).getSellOrderId(), "second order at the same price executes second");
            equal(245000L, first.getPricePaise(), "best ask price is used first");
            equal(245000L, second.getPricePaise(), "same-price orders both execute");
            equal(246000L, trades.get(2).getPricePaise(), "higher ask executes after the best-price queue");
            List<Order> book = exchange.getBookOrders(1);
            equal(1, book.size(), "one higher-priced sell remainder");
            equal(1, book.get(0).getRemainingQuantity(), "remaining share at higher ask");
        } finally {
            exchange.shutdown();
        }
    }

    private static void testBestBidPriority() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService exchange = new ExchangeService(db);
        try {
            String bestBid = exchange.placeOrder(1, "buyer-one", OrderSide.BUY, 247000, 1, 1);
            exchange.placeOrder(2, "buyer-two", OrderSide.BUY, 246000, 1, 1);
            exchange.placeOrder(3, "seller", OrderSide.SELL, 245000, 1, 1);
            Trade trade = db.getTrades().get(0);
            equal(bestBid, trade.getBuyOrderId(), "highest bid is matched first");
            equal(247000L, trade.getPricePaise(), "execution uses resting best-bid price");
        } finally {
            exchange.shutdown();
        }
    }

    private static void testNonCrossingOrders() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService exchange = new ExchangeService(db);
        try {
            exchange.placeOrder(1, "seller", OrderSide.SELL, 246000, 2, 1);
            exchange.placeOrder(2, "buyer", OrderSide.BUY, 245000, 2, 1);
            equal(0, exchange.getAllTrades().size(), "no trade for non-crossing prices");
            List<Order> snapshot = exchange.getBookOrders(1);
            equal(2, snapshot.size(), "both orders remain open");
            snapshot.get(0).cancel();
            equal(2, exchange.getBookOrders(1).size(), "mutating a displayed snapshot cannot mutate the live book");
        } finally {
            exchange.shutdown();
        }
    }

    private static void testOpenOrderRestore() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService firstRun = new ExchangeService(db);
        String orderId;
        try {
            orderId = firstRun.placeOrder(1, "persisted-seller", OrderSide.SELL, 245000, 4, 1);
            equal(1, firstRun.getBookOrders(1).size(), "order exists before service restart");
        } finally {
            firstRun.shutdown();
        }

        ExchangeService secondRun = new ExchangeService(db);
        try {
            Order restored = findOrder(secondRun.getBookOrders(1), orderId);
            equal(4, restored.getRemainingQuantity(), "restored remaining quantity");
            equal(OrderStatus.OPEN, restored.getStatus(), "restored open status");
        } finally {
            secondRun.shutdown();
        }
    }

    private static void testStockIsolation() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService exchange = new ExchangeService(db);
        try {
            String reliance = exchange.placeOrder(1, "seller", OrderSide.SELL, 245000, 2, 1);
            String tcs = exchange.placeOrder(2, "seller", OrderSide.SELL, 385000, 2, 2);
            exchange.clearOrderBook(1);
            equal(0, exchange.getBookOrders(1).size(), "selected stock book cleared");
            equal(1, exchange.getBookOrders(2).size(), "other stock order retained");
            equal(OrderStatus.CANCELLED, findOrder(db.getUserOrders(1), reliance).getStatus(), "selected order history retained as cancelled");
            equal(OrderStatus.OPEN, findOrder(db.getUserOrders(2), tcs).getStatus(), "other stock still open in persistence");
        } finally {
            exchange.shutdown();
        }
    }

    private static void testCancellation() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService exchange = new ExchangeService(db);
        try {
            String sellId = exchange.placeOrder(1, "seller", OrderSide.SELL, 245000, 5, 1);
            exchange.placeOrder(2, "buyer", OrderSide.BUY, 245000, 3, 1);
            expect(Exception.class, () -> exchange.cancelOrder(sellId, 3), "another user cannot cancel the order");
            equal(1, exchange.getBookOrders(1).size(), "unauthorized cancellation leaves the remainder in the book");
            exchange.cancelOrder(sellId, 1);
            equal(0, exchange.getBookOrders(1).size(), "cancelled remainder removed from book");
            Order cancelled = findOrder(db.getUserOrders(1), sellId);
            equal(OrderStatus.CANCELLED, cancelled.getStatus(), "cancelled status");
            equal(2, cancelled.getRemainingQuantity(), "unfilled shares are preserved after partial fill");
            equal(3, cancelled.getExecutedQuantity(), "only actually matched shares count as executed");
        } finally {
            exchange.shutdown();
        }
    }

    private static void testSelfTradePrevention() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService exchange = new ExchangeService(db);
        try {
            String restingSell = exchange.placeOrder(1, "same-user", OrderSide.SELL, 245000, 2, 1);
            String incomingBuy = exchange.placeOrder(1, "same-user", OrderSide.BUY, 245000, 2, 1);
            equal(0, exchange.getAllTrades().size(), "self-trade does not create a trade");
            equal(1, exchange.getBookOrders(1).size(), "resting order remains open");
            equal(restingSell, exchange.getBookOrders(1).get(0).getOrderId(), "resting order is preserved");
            equal(OrderStatus.CANCELLED, findOrder(db.getUserOrders(1), incomingBuy).getStatus(), "incoming self-trade order cancelled");
        } finally {
            exchange.shutdown();
        }
    }

    private static void testInvalidOrders() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService exchange = new ExchangeService(db);
        try {
            expect(InvalidOrderException.class,
                    () -> exchange.placeOrder(1, "user", OrderSide.BUY, 260000, 1, 1), "price outside allowed band");
            expect(InvalidOrderException.class,
                    () -> exchange.placeOrder(1, "user", OrderSide.BUY, 245000, 0, 1), "zero quantity");
            expect(InvalidOrderException.class,
                    () -> exchange.placeOrder(1, "user", OrderSide.BUY, 245000, 1, 999), "unknown instrument");
            equal(0, db.getUserOrders(1).size(), "invalid orders are not persisted");
        } finally {
            exchange.shutdown();
        }
    }

    private static void testAuthentication() throws Exception {
        FakeDatabase db = new FakeDatabase();
        AuthenticationService authentication = new AuthenticationService(db);
        authentication.register("matchbook-user", "matchbook@example.com", "StrongPass123", "bluebird");
        User user = authentication.login("matchbook-user", "StrongPass123");
        equal("matchbook-user", user.getUsername(), "authenticated username");
        expect(AuthenticationException.class,
                () -> authentication.login("matchbook-user", "WrongPassword"), "wrong password rejected");
        authentication.resetPassword("matchbook-user", "matchbook@example.com", "bluebird", "NewStrongPass456");
        equal("matchbook-user", authentication.login("matchbook-user", "NewStrongPass456").getUsername(),
                "new password works after recovery");
        expect(AuthenticationException.class,
                () -> authentication.login("matchbook-user", "StrongPass123"), "old password no longer works");
        expect(AuthenticationException.class,
                () -> authentication.register("ab", "bad-email", "short", "x"), "invalid registration data rejected");
    }

    private static void testAnalytics() {
        List<Trade> trades = List.of(
                new Trade("T1", "B1", "S1", 1, "RELIANCE", 10000, 2, 1),
                new Trade("T2", "B2", "S2", 1, "RELIANCE", 12000, 3, 2));
        TradeAnalyticsReport report = TradeAnalytics.generateReport(trades);
        equal(2L, report.getTradeCount(), "trade count");
        equal(5L, report.getTotalQuantity(), "total quantity");
        equal(new java.math.BigDecimal("560.00"), report.getTotalTradedValue(), "total traded value");
        equal(new java.math.BigDecimal("110.0000"), report.getAverageExecutionPrice().orElseThrow(), "simple average");
        equal(new java.math.BigDecimal("112.0000"), report.getVolumeWeightedAveragePrice().orElseThrow(), "VWAP");
        TradeAnalyticsReport empty = TradeAnalytics.generateReport(List.of());
        equal(Optional.empty(), empty.getVolumeWeightedAveragePrice(), "empty report has no VWAP");
    }

    private static void testTradeCsvRoundTrip() throws IOException {
        Path directory = Files.createTempDirectory("matchbook-csv-test-");
        Path csv = directory.resolve("trades.csv");
        try {
            Trade trade = new Trade("T,\"1\"", "B1", "S1", 1,
                    "RELIANCE, LTD", 245000, 4, 123456789L);
            TradeCsvRepository repository = new TradeCsvRepository(csv);
            repository.saveAll(List.of(trade));
            List<Trade> restored = repository.findAll();
            equal(1, restored.size(), "one row restored");
            equal(trade.getTradeId(), restored.get(0).getTradeId(), "quoted trade ID");
            equal(trade.getSymbol(), restored.get(0).getSymbol(), "quoted symbol");
            equal(245000L, restored.get(0).getPricePaise(), "paise remain exact");
        } finally {
            deleteTree(directory);
        }
    }

    private static void testTradeExport() throws IOException {
        Path directory = Files.createTempDirectory("matchbook-export-test-");
        Path csv = directory.resolve("exports.csv");
        try {
            Trade trade = new Trade("T1", "B1", "S1", 1, "RELIANCE", 245050, 2, 123L);
            new CsvService().exportTrades(List.of(trade), csv);
            String content = Files.readString(csv).replace("\r\n", "\n");
            if (!content.startsWith("tradeId,buyOrderId,sellOrderId,symbol,stockId,priceRupees,quantity,timestamp\n")) {
                throw new AssertionError("Trade export header does not match the documented eight-column format.");
            }
            String[] lines = content.strip().split("\\R");
            if (lines.length != 2 || lines[1].split(",", -1).length != 8) {
                throw new AssertionError("Trade export row must contain exactly eight comma-separated fields.");
            }
            if (!content.contains(",1,2450.50,2,123")) {
                throw new AssertionError("Trade export did not write an exact, ungrouped rupee decimal price.");
            }
        } finally {
            deleteTree(directory);
        }
    }

    private static void testCsvImportValidation() throws IOException {
        Path directory = Files.createTempDirectory("matchbook-import-test-");
        Path csv = directory.resolve("orders.csv");
        try {
            Files.writeString(csv, "side,priceRupees,quantity\nBUY,2450.00,2\nSELL,not-a-price,1\n");
            int[] submitted = {0};
            CsvService service = new CsvService();
            expect(IOException.class, () -> service.importOrders(csv, (side, price, quantity) -> submitted[0]++),
                    "invalid row rejected");
            equal(0, submitted[0], "no valid prefix submitted when any row is invalid");
            Files.writeString(csv, "side,priceRupees,quantity\nBUY,2450.00,2\nSELL,2451.50,1\n");
            int count = service.importOrders(csv, (side, price, quantity) -> submitted[0]++);
            equal(2, count, "two valid orders imported");
            equal(2, submitted[0], "two importer calls");
        } finally {
            deleteTree(directory);
        }
    }

    private static void testConcurrentOrderSubmission() throws Exception {
        FakeDatabase db = new FakeDatabase();
        ExchangeService exchange = new ExchangeService(db);
        ExecutorService callers = Executors.newFixedThreadPool(8);
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> submitted = new ArrayList<>();
            for (int index = 0; index < 16; index++) {
                final int userId = index + 1;
                submitted.add(callers.submit(() -> {
                    ready.countDown();
                    start.await();
                    return exchange.placeOrder(userId, "concurrent-" + userId,
                            OrderSide.SELL, 245000, 1, 1);
                }));
            }
            ready.await();
            start.countDown();
            for (Future<String> future : submitted) {
                String orderId = future.get();
                if (orderId == null || orderId.isBlank()) {
                    throw new AssertionError("A concurrent order submission returned no order ID.");
                }
            }
            equal(16, exchange.getBookOrders(1).size(), "all concurrent, non-crossing orders appear in the book");
        } finally {
            callers.shutdownNow();
            exchange.shutdown();
        }
    }

    private static void testConcurrentProcessing() throws Exception {
        Path directory = Files.createTempDirectory("matchbook-concurrent-test-");
        Path csv = directory.resolve("concurrent.csv");
        try {
            List<Trade> trades = new ArrayList<>();
            for (int index = 1; index <= 45; index++) {
                trades.add(new Trade("T" + index, "B" + index, "S" + index,
                        1, "RELIANCE", 245000 + index, 1 + (index % 3), index));
            }
            ConcurrentTradeProcessor.ProcessingResult result =
                    new ConcurrentTradeProcessor().process(trades, csv);
            equal(45, result.processedTradeCount(), "all trades processed");
            equal(45, new TradeCsvRepository(csv).findAll().size(), "all trades saved by consumer");
            equal(45L, result.analyticsReport().getTradeCount(), "analytics sees complete snapshot");
        } finally {
            deleteTree(directory);
        }
    }

    private static Order findOrder(List<Order> orders, String orderId) {
        return orders.stream().filter(order -> order.getOrderId().equals(orderId))
                .findFirst().orElseThrow(() -> new AssertionError("Order not found: " + orderId));
    }

    private static void run(String name, CheckedRunnable test) throws Exception {
        PrintStream originalOutput = System.out;
        ByteArrayOutputStream capturedOutput = new ByteArrayOutputStream();
        try (PrintStream quietOutput = new PrintStream(capturedOutput, true, StandardCharsets.UTF_8)) {
            System.setOut(quietOutput);
            test.run();
        } catch (Throwable throwable) {
            System.setOut(originalOutput);
            System.err.println("[FAIL] " + name + " -> " + throwable.getMessage());
            String details = capturedOutput.toString(StandardCharsets.UTF_8);
            if (!details.isBlank()) System.err.println(details);
            throw throwable;
        } finally {
            System.setOut(originalOutput);
        }
        passed++;
        originalOutput.println("[PASS] " + name);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void expect(Class<? extends Throwable> expectedType,
                               CheckedRunnable action, String message) {
        try {
            action.run();
        } catch (Throwable throwable) {
            if (expectedType.isInstance(throwable)) return;
            throw new AssertionError(message + ": expected " + expectedType.getSimpleName()
                    + " but got " + throwable.getClass().getSimpleName(), throwable);
        }
        throw new AssertionError(message + ": expected " + expectedType.getSimpleName());
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    @FunctionalInterface
    private interface CheckedRunnable {
        void run() throws Exception;
    }

    private static final class FakeDatabase extends DatabaseManager {
        private final Map<Integer, Stock> stocks = new HashMap<>();
        private final Map<String, Order> orders = new HashMap<>();
        private final Map<String, AuthRecord> users = new HashMap<>();
        private final List<Trade> trades = new ArrayList<>();

        private FakeDatabase() {
            stocks.put(1, new Stock(1, "RELIANCE", "Reliance Industries Ltd", 245000, 235000, 255000));
            stocks.put(2, new Stock(2, "TCS", "Tata Consultancy Services Ltd", 385000, 375000, 395000));
        }

        @Override
        public synchronized void createUser(String username, String email,
                                            String passwordHash, String passwordSalt,
                                            String recoveryHash, String recoverySalt) throws SQLException {
            if (users.containsKey(username)) throw new SQLException("Duplicate user");
            users.put(username, new AuthRecord(email, passwordHash, passwordSalt, recoveryHash, recoverySalt));
        }

        @Override
        public synchronized String getPasswordSalt(String username) {
            AuthRecord record = users.get(username);
            return record == null ? null : record.passwordSalt();
        }

        @Override
        public synchronized String[] getRecoveryDetails(String username) {
            AuthRecord record = users.get(username);
            return record == null ? null : new String[]{record.email(), record.recoveryHash(), record.recoverySalt()};
        }

        @Override
        public synchronized User authenticate(String username, String passwordHash) {
            AuthRecord record = users.get(username);
            if (record == null || !record.passwordHash().equals(passwordHash)) return null;
            return new User(1, username, record.email());
        }

        @Override
        public synchronized boolean resetPassword(String username, String email,
                                                  String recoveryHash, String newHash,
                                                  String newSalt) {
            AuthRecord record = users.get(username);
            if (record == null || !record.email().equalsIgnoreCase(email)
                    || !record.recoveryHash().equals(recoveryHash)) return false;
            users.put(username, new AuthRecord(record.email(), newHash, newSalt,
                    record.recoveryHash(), record.recoverySalt()));
            return true;
        }

        @Override
        public synchronized List<Order> loadOpenOrders() {
            return orders.values().stream()
                    .filter(FakeDatabase::isOpen)
                    .sorted(java.util.Comparator.comparingLong(Order::getCreatedAt))
                    .map(Order::copy).toList();
        }

        @Override
        public synchronized Stock getStockById(int stockId) {
            return stocks.get(stockId);
        }

        @Override
        public synchronized List<Stock> getAllStocks() {
            return List.copyOf(stocks.values());
        }

        @Override
        public synchronized void saveOrder(Order order) {
            orders.put(order.getOrderId(), order.copy());
        }

        @Override
        public synchronized void recordTradeExecution(Trade trade,
                                                       Order incomingOrder, int incomingRemaining,
                                                       OrderStatus incomingStatus,
                                                       Order restingOrder, int restingRemaining,
                                                       OrderStatus restingStatus) throws SQLException {
            Order persistedIncoming = orders.get(incomingOrder.getOrderId());
            Order persistedResting = orders.get(restingOrder.getOrderId());
            if (persistedIncoming == null || persistedResting == null) {
                throw new SQLException("Test database could not locate both orders.");
            }
            // Simulate one committed database transaction by validating before changing the store.
            persistedIncoming.restore(incomingRemaining, incomingStatus);
            persistedResting.restore(restingRemaining, restingStatus);
            trades.add(trade);
            Stock old = stocks.get(trade.getStockId());
            long min = Math.max(1, trade.getPricePaise() - 10000);
            long max = trade.getPricePaise() + 10000;
            stocks.put(old.getStockId(), new Stock(old.getStockId(), old.getSymbol(), old.getName(),
                    trade.getPricePaise(), min, max));
        }

        @Override
        public synchronized boolean cancelOpenOrder(String orderId, int userId) {
            Order order = orders.get(orderId);
            if (order == null || order.getUserId() != userId || !isOpen(order)) return false;
            order.cancel();
            return true;
        }

        @Override
        public synchronized boolean orderBelongsToUser(String orderId, int userId) {
            Order order = orders.get(orderId);
            return order != null && order.getUserId() == userId && isOpen(order);
        }

        @Override
        public synchronized List<Order> getUserOrders(int userId) {
            return orders.values().stream().filter(order -> order.getUserId() == userId)
                    .map(Order::copy).toList();
        }

        @Override
        public synchronized List<Trade> getTrades() {
            return List.copyOf(trades);
        }

        @Override
        public synchronized List<Trade> getUserTrades(int userId) {
            return trades.stream().filter(trade -> {
                Order buy = orders.get(trade.getBuyOrderId());
                Order sell = orders.get(trade.getSellOrderId());
                return (buy != null && buy.getUserId() == userId)
                        || (sell != null && sell.getUserId() == userId);
            }).toList();
        }

        @Override
        public synchronized void clearOrderBook(int stockId) {
            for (Order order : orders.values()) {
                if (order.getStockId() == stockId && isOpen(order)) order.cancel();
            }
        }

        @Override
        public synchronized void clearOrderBook() {
            for (Order order : orders.values()) if (isOpen(order)) order.cancel();
        }

        @Override
        public synchronized void clearAllOrders() {
            orders.clear();
        }

        @Override
        public synchronized void clearAllTrades() {
            trades.clear();
        }

        @Override
        public synchronized void clearAllData() {
            trades.clear();
            orders.clear();
        }

        private record AuthRecord(String email, String passwordHash, String passwordSalt,
                                  String recoveryHash, String recoverySalt) { }

        private static boolean isOpen(Order order) {
            return order.getRemainingQuantity() > 0
                    && (order.getStatus() == OrderStatus.OPEN
                    || order.getStatus() == OrderStatus.PARTIALLY_FILLED);
        }
    }
}
