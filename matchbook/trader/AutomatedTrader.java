package matchbook.trader;

import matchbook.db.DatabaseManager;
import matchbook.model.OrderSide;
import matchbook.model.Stock;
import matchbook.service.ExchangeService;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Random;

/** A simple demo bot that submits random BUY and SELL limit orders on its own thread. */
public class AutomatedTrader implements Runnable {
    private static final int DELAY_BETWEEN_ORDERS_MS = 1_000;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final ExchangeService exchange;
    private final DatabaseManager database;
    private final int userId;
    private final String username;
    private final String traderId;
    private final int numberOfOrders;
    private final int stockId;
    private final Random random = new Random();
    private volatile boolean running = true;

    public AutomatedTrader(ExchangeService exchange, int userId,
                           String username, int numberOfOrders, int stockId) {
        this.exchange = exchange;
        this.database = exchange.getDatabase();
        this.userId = userId;
        this.username = username;
        this.numberOfOrders = numberOfOrders;
        this.stockId = stockId;

        int botPosition = username.lastIndexOf("-BOT-");
        this.traderId = botPosition >= 0 ? username.substring(botPosition + 5) : username;
    }

    public void stop() {
        running = false;
    }

    @Override
    public void run() {
        int submittedOrders = 0;
        Stock stock = getStock();
        printStatus("STARTED", "Automated trading session started for "
                + (stock == null ? "UNKNOWN" : stock.getSymbol()));

        while (running && submittedOrders < numberOfOrders) {
            try {
                // Refresh the latest range because completed trades can move the last traded price.
                stock = getStock();
                if (stock == null) {
                    printError("Selected stock is unavailable. Retrying.");
                    Thread.sleep(DELAY_BETWEEN_ORDERS_MS);
                    continue;
                }

                OrderSide side = random.nextBoolean() ? OrderSide.BUY : OrderSide.SELL;
                int quantity = 1 + random.nextInt(20);
                long minPrice = stock.getMinPricePaise();
                long maxPrice = stock.getMaxPricePaise();
                long range = maxPrice - minPrice;
                long pricePaise = minPrice + (long) (random.nextDouble() * (range + 1));

                String orderId = exchange.placeOrder(userId, username, side,
                        pricePaise, quantity, stockId);
                submittedOrders++;
                printOrder(side, quantity, pricePaise, orderId);
                Thread.sleep(DELAY_BETWEEN_ORDERS_MS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception exception) {
                printError(exception.getMessage() == null
                        ? exception.getClass().getSimpleName() : exception.getMessage());
                try {
                    Thread.sleep(DELAY_BETWEEN_ORDERS_MS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        printStatus("STOPPED", "Orders submitted: " + submittedOrders);
    }

    private Stock getStock() {
        try {
            return database.getStockById(stockId);
        } catch (Exception exception) {
            return null;
        }
    }

    private void printStatus(String status, String message) {
        synchronized (System.out) {
            System.out.printf("[%s] [BOT %s] %-8s %s%n",
                    LocalTime.now().format(TIME_FORMAT), traderId, status, message);
        }
    }

    private void printOrder(OrderSide side, int quantity, long pricePaise, String orderId) {
        String shortOrderId = orderId.length() > 12 ? orderId.substring(0, 12) : orderId;
        synchronized (System.out) {
            System.out.printf("[%s] [BOT %s] %-4s %3d %s @ %-14s Order: %s%n",
                    LocalTime.now().format(TIME_FORMAT), traderId, side, quantity,
                    quantity == 1 ? "share" : "shares",
                    ExchangeService.formatRupees(pricePaise), shortOrderId);
        }
    }

    private void printError(String message) {
        synchronized (System.out) {
            System.out.printf("[%s] [BOT %s] ERROR    %s%n",
                    LocalTime.now().format(TIME_FORMAT), traderId, message);
        }
    }
}
