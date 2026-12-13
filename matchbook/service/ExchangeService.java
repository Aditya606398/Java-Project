package matchbook.service;

import matchbook.concurrency.OrderEvent;
import matchbook.concurrency.OrderEventQueue;
import matchbook.db.DatabaseManager;
import matchbook.exceptions.InvalidOrderException;
import matchbook.exceptions.OrderNotFoundException;
import matchbook.model.Order;
import matchbook.model.OrderSide;
import matchbook.model.OrderStatus;
import matchbook.model.Stock;
import matchbook.model.Trade;
import matchbook.orderbook.MultiStockOrderBook;
import matchbook.util.MoneyUtils;

import java.sql.SQLException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Coordinates validation, the single-threaded matching engine and persistence. */
public class ExchangeService {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final DatabaseManager database;
    private final MultiStockOrderBook multiStockOrderBook;
    private final OrderEventQueue eventQueue;
    private final Thread matchingThread;
    /** One lock protects every order-book read and write, including cancellation. */
    private final Object orderBookLock = new Object();

    public ExchangeService(DatabaseManager database) throws Exception {
        this.database = database;
        this.multiStockOrderBook = new MultiStockOrderBook();
        this.eventQueue = new OrderEventQueue(500);

        for (Order order : database.loadOpenOrders()) {
            multiStockOrderBook.add(order);
        }

        matchingThread = new Thread(this::matchingLoop, "MatchingEngine");
        matchingThread.setDaemon(false);
        matchingThread.start();
    }

    public DatabaseManager getDatabase() {
        return database;
    }

    public String placeOrder(int userId, String username, OrderSide side,
                             long pricePaise, int quantity, int stockId) throws Exception {
        if (side == null) {
            throw new InvalidOrderException("Order side must be BUY or SELL.");
        }
        if (pricePaise <= 0 || quantity <= 0) {
            throw new InvalidOrderException("Price and quantity must be greater than zero.");
        }

        Stock stock = database.getStockById(stockId);
        validateStockAndPrice(stock, pricePaise);

        String orderId = "O-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Order order = new Order(orderId, userId, username, stockId, side,
                pricePaise, quantity, System.currentTimeMillis());
        OrderEvent event = new OrderEvent(OrderEvent.EventType.PLACE, order, null, userId);
        submitAndWait(event);
        return orderId;
    }

    private void validateStockAndPrice(Stock stock, long pricePaise) throws InvalidOrderException {
        if (stock == null) {
            throw new InvalidOrderException("Invalid stock selected.");
        }
        if (!stock.isPriceValid(pricePaise)) {
            throw new InvalidOrderException(String.format(
                    "Price must be within %s for %s (current price: %s).",
                    stock.getPriceRangeDisplay(), stock.getSymbol(),
                    formatRupees(stock.getCurrentPricePaise())));
        }
    }

    public void cancelOrder(String orderId, int userId) throws Exception {
        if (orderId == null || orderId.isBlank()
                || !database.orderBelongsToUser(orderId.trim(), userId)) {
            throw new OrderNotFoundException("Open order not found for your account.");
        }
        OrderEvent event = new OrderEvent(OrderEvent.EventType.CANCEL,
                null, orderId.trim(), userId);
        submitAndWait(event);
    }

    private void submitAndWait(OrderEvent event) throws Exception {
        eventQueue.put(event);
        while (!event.getCompletion().await(10, TimeUnit.SECONDS)) {
            if (!matchingThread.isAlive()) {
                throw new IllegalStateException("Matching engine stopped before processing the request.");
            }
        }
        if (event.getFailure() != null) {
            throw event.getFailure();
        }
    }

    private void matchingLoop() {
        while (true) {
            OrderEvent event = null;
            try {
                event = eventQueue.take();
                if (event == null) {
                    break;
                }

                synchronized (orderBookLock) {
                    if (event.getType() == OrderEvent.EventType.PLACE) {
                        processOrder(event.getOrder());
                    } else if (event.getType() == OrderEvent.EventType.CANCEL) {
                        processCancellation(event.getOrderId(), event.getUserId());
                    }
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception exception) {
                if (event != null) {
                    event.setFailure(exception);
                }
                log("ENGINE ERROR", exception.getMessage() == null
                        ? exception.getClass().getSimpleName() : exception.getMessage());
            } finally {
                if (event != null) {
                    event.getCompletion().countDown();
                }
            }
        }
    }

    private void processOrder(Order incoming) throws Exception {
        // Recheck against the latest price after the event reaches the matching engine.
        Stock stock = database.getStockById(incoming.getStockId());
        validateStockAndPrice(stock, incoming.getPricePaise());
        database.saveOrder(incoming);
        String symbol = stock.getSymbol();

        log("ORDER ACCEPTED", incoming.getUsername() + " | " + incoming.getSide()
                + " " + incoming.getOriginalQuantity() + " " + symbol + " @ "
                + formatRupees(incoming.getPricePaise()) + " | " + incoming.getOrderId());

        while (incoming.getRemainingQuantity() > 0) {
            Order resting = multiStockOrderBook.getBestOppositeOrder(incoming);
            if (resting == null) {
                break;
            }

            // A user's own resting order must never be used to create a self-trade.
            if (resting.getUserId() == incoming.getUserId()) {
                cancelIncomingRemainder(incoming,
                        "Self-trade prevention: an opposite open order belongs to the same user.");
                return;
            }

            int tradedQuantity = Math.min(
                    incoming.getRemainingQuantity(), resting.getRemainingQuantity());
            long executionPrice = resting.getPricePaise();
            int incomingRemaining = incoming.getRemainingQuantity() - tradedQuantity;
            int restingRemaining = resting.getRemainingQuantity() - tradedQuantity;
            OrderStatus incomingStatus = statusAfterExecution(incomingRemaining);
            OrderStatus restingStatus = statusAfterExecution(restingRemaining);

            String buyId = incoming.getSide() == OrderSide.BUY
                    ? incoming.getOrderId() : resting.getOrderId();
            String sellId = incoming.getSide() == OrderSide.SELL
                    ? incoming.getOrderId() : resting.getOrderId();
            String buyer = incoming.getSide() == OrderSide.BUY
                    ? incoming.getUsername() : resting.getUsername();
            String seller = incoming.getSide() == OrderSide.SELL
                    ? incoming.getUsername() : resting.getUsername();

            Trade trade = new Trade("T-" + UUID.randomUUID().toString()
                    .substring(0, 8).toUpperCase(), buyId, sellId,
                    incoming.getStockId(), symbol, executionPrice,
                    tradedQuantity, System.currentTimeMillis());

            try {
                // DatabaseManager commits the trade, both order updates and price update together.
                database.recordTradeExecution(trade, incoming, incomingRemaining,
                        incomingStatus, resting, restingRemaining, restingStatus);
            } catch (SQLException exception) {
                cancelAfterPersistenceFailure(incoming, exception);
                throw new SQLException("Trade could not be committed. The unfilled remainder was "
                        + "cancelled where possible; any earlier successful fills remain recorded.", exception);
            }

            // Update the in-memory model only after the database transaction commits.
            incoming.execute(tradedQuantity);
            resting.execute(tradedQuantity);
            multiStockOrderBook.removeIfFinished(resting);
            printTrade(trade, buyer, seller);
        }

        if (incoming.getRemainingQuantity() > 0) {
            multiStockOrderBook.add(incoming);
            int remaining = incoming.getRemainingQuantity();
            log("BOOKED", incoming.getUsername() + " | " + remaining + " "
                    + shareLabel(remaining) + (remaining == 1 ? " remains open | " : " remain open | ")
                    + incoming.getOrderId());
        } else {
            log("ORDER FILLED", incoming.getUsername() + " | " + incoming.getOrderId());
        }
    }

    private OrderStatus statusAfterExecution(int remainingQuantity) {
        return remainingQuantity == 0 ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
    }

    private void cancelIncomingRemainder(Order incoming, String reason) throws SQLException {
        if (!database.cancelOpenOrder(incoming.getOrderId(), incoming.getUserId())) {
            throw new SQLException("Could not cancel the incoming order after self-trade prevention.");
        }
        incoming.cancel();
        log("SELF-TRADE PREVENTED", reason + " Order " + incoming.getOrderId()
                + " was cancelled with " + incoming.getRemainingQuantity() + " "
                + shareLabel(incoming.getRemainingQuantity()) + " unfilled.");
    }

    private void cancelAfterPersistenceFailure(Order incoming, SQLException originalFailure) {
        try {
            if (database.cancelOpenOrder(incoming.getOrderId(), incoming.getUserId())) {
                incoming.cancel();
                log("REMAINDER CANCELLED", "Order " + incoming.getOrderId()
                        + " could not continue matching after a database error.");
            } else {
                // If cancellation cannot be persisted, retain the last committed open state in memory.
                if (incoming.getRemainingQuantity() > 0) {
                    multiStockOrderBook.add(incoming);
                }
                log("REMAINDER RETAINED", "Order " + incoming.getOrderId()
                        + " remains in the book because the database could not confirm cancellation.");
            }
        } catch (SQLException cancellationFailure) {
            originalFailure.addSuppressed(cancellationFailure);
            if (incoming.getRemainingQuantity() > 0) {
                multiStockOrderBook.add(incoming);
            }
            log("REMAINDER RETAINED", "Cancellation could not be saved; the remaining order was retained in memory.");
        }
    }

    private void printTrade(Trade trade, String buyer, String seller) {
        synchronized (System.out) {
            System.out.println();
            System.out.println("  +--------------------------------------------------+");
            System.out.println("  |                  TRADE EXECUTED                  |");
            System.out.println("  +--------------------------------------------------+");
            System.out.printf("  | Trade ID   : %-36s |%n", trade.getTradeId());
            System.out.printf("  | Symbol     : %-36s |%n", trade.getSymbol());
            System.out.printf("  | Buyer      : %-36s |%n", buyer);
            System.out.printf("  | Seller     : %-36s |%n", seller);
            System.out.printf("  | Price      : %-36s |%n", formatRupees(trade.getPricePaise()));
            System.out.printf("  | Quantity   : %-36s |%n", trade.getQuantity() + " "
                    + shareLabel(trade.getQuantity()));
            System.out.printf("  | Buy Order  : %-36s |%n", trade.getBuyOrderId());
            System.out.printf("  | Sell Order : %-36s |%n", trade.getSellOrderId());
            System.out.println("  +--------------------------------------------------+");
        }
    }

    private void processCancellation(String orderId, int userId) throws Exception {
        Order found = null;
        for (Order order : multiStockOrderBook.getAllOrders()) {
            if (order.getOrderId().equals(orderId) && order.getUserId() == userId) {
                found = order;
                break;
            }
        }
        if (found == null) {
            throw new OrderNotFoundException("Order is no longer open in the order book.");
        }
        if (!database.cancelOpenOrder(orderId, userId)) {
            throw new OrderNotFoundException("Order is no longer open in the database.");
        }
        multiStockOrderBook.cancel(found.getStockId(), orderId, userId);
        found.cancel();
        log("CANCELLED", found.getUsername() + " | " + orderId
                + " | " + found.getRemainingQuantity() + " "
                + shareLabel(found.getRemainingQuantity()) + " left unfilled");
    }

    /** Returns copies so terminal rendering cannot observe an order while it is being changed. */
    public List<Order> getBookOrders(int stockId) {
        synchronized (orderBookLock) {
            List<Order> snapshot = new ArrayList<>();
            for (Order order : multiStockOrderBook.getAllOrders(stockId)) {
                snapshot.add(order.copy());
            }
            return List.copyOf(snapshot);
        }
    }

    public List<Order> getBookOrders() {
        synchronized (orderBookLock) {
            List<Order> snapshot = new ArrayList<>();
            for (Order order : multiStockOrderBook.getAllOrders()) {
                snapshot.add(order.copy());
            }
            return List.copyOf(snapshot);
        }
    }

    public List<Order> getMyOrders(int userId) throws SQLException {
        return database.getUserOrders(userId);
    }

    public List<Trade> getMyTrades(int userId) throws SQLException {
        return database.getUserTrades(userId);
    }

    public List<Trade> getAllTrades() throws SQLException {
        return database.getTrades();
    }

    public void shutdown() {
        eventQueue.stop();
        try {
            matchingThread.join(5000);
            if (matchingThread.isAlive()) {
                matchingThread.interrupt();
                matchingThread.join(1000);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    public void clearOrderBook(int stockId) throws SQLException {
        synchronized (orderBookLock) {
            database.clearOrderBook(stockId);
            multiStockOrderBook.clear(stockId);
        }
    }

    public void clearOrderBook() throws SQLException {
        synchronized (orderBookLock) {
            database.clearOrderBook();
            multiStockOrderBook.clear();
        }
    }

    public void clearAllOrders() throws SQLException {
        synchronized (orderBookLock) {
            database.clearAllOrders();
            multiStockOrderBook.clear();
        }
    }

    public void clearAllTrades() throws SQLException {
        database.clearAllTrades();
    }

    public void clearAllData() throws SQLException {
        synchronized (orderBookLock) {
            database.clearAllData();
            multiStockOrderBook.clear();
        }
    }

    private static void log(String status, String message) {
        synchronized (System.out) {
            System.out.printf("[%s] [MATCHING ENGINE] %-22s | %s%n",
                    LocalTime.now().format(TIME_FORMAT), status, message);
        }
    }

    private static String shareLabel(int quantity) {
        return quantity == 1 ? "share" : "shares";
    }

    public static String formatPrice(long paise) {
        return MoneyUtils.formatPlainRupees(paise);
    }

    public static String formatRupees(long paise) {
        return MoneyUtils.formatRupees(paise);
    }
}
