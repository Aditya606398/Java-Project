package matchbook.trader;

import matchbook.db.DatabaseManager;
import matchbook.model.OrderSide;
import matchbook.model.Stock;
import matchbook.service.ExchangeService;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Random;

/**
 * A simple bot that places random BUY and SELL limit orders.
 * Each bot runs on its own thread.
 */
public class AutomatedTrader implements Runnable {

    private static final int DELAY_BETWEEN_ORDERS = 1000;
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss");

    private static final String RESET = "\u001B[0m";
    private static final String BOLD = "\u001B[1m";
    private static final String GREEN = "\u001B[32m";
    private static final String RED = "\u001B[31m";
    private static final String CYAN = "\u001B[36m";
    private static final String GRAY = "\u001B[90m";

    private final ExchangeService exchange;
    private final DatabaseManager database;
    private final int userId;
    private final String username;
    private final String traderId;
    private final int numberOfOrders;
    private final int stockId;
    private final Random random;

    private volatile boolean running = true;

    public AutomatedTrader(ExchangeService exchange, int userId,
                           String username, int numberOfOrders, int stockId) {
        this.exchange = exchange;
        this.database = exchange.getDatabase();
        this.userId = userId;
        this.username = username;
        this.numberOfOrders = numberOfOrders;
        this.stockId = stockId;
        this.random = new Random();

        int botPosition = username.lastIndexOf("-BOT-");
        if (botPosition >= 0) {
            this.traderId = username.substring(botPosition + 5);
        } else {
            this.traderId = username;
        }
    }

    public void stop() {
        running = false;
    }

    @Override
    public void run() {
        int submittedOrders = 0;

        Stock stock = getStock();
        printStatus("STARTED", "Automated trading session started for " + (stock != null ? stock.getSymbol() : "UNKNOWN"), GREEN);

        while (running && submittedOrders < numberOfOrders) {
            try {
                OrderSide side;
                if (random.nextBoolean()) {
                    side = OrderSide.BUY;
                } else {
                    side = OrderSide.SELL;
                }

                long pricePaise;
                int quantity = 1 + random.nextInt(20);

                if (stock != null) {
                    // Generate price within stock's valid range
                    long minPrice = stock.getMinPricePaise();
                    long maxPrice = stock.getMaxPricePaise();
                    long range = maxPrice - minPrice;
                    pricePaise = minPrice + (long) (random.nextDouble() * range);
                } else {
                    // Fallback
                    pricePaise = 124500 + random.nextInt(1101);
                }

                String orderId = exchange.placeOrder(
                        userId, username, side, pricePaise, quantity, stockId);

                submittedOrders++;
                printOrder(side, quantity, pricePaise, orderId);

                // Pause so the bot output is readable in the terminal.
                Thread.sleep(DELAY_BETWEEN_ORDERS);

            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception exception) {
                printError(exception.getMessage());

                try {
                    Thread.sleep(DELAY_BETWEEN_ORDERS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        printStatus("STOPPED", "Orders submitted: " + submittedOrders, CYAN);
    }

    private Stock getStock() {
        try {
            return database.getStockById(stockId);
        } catch (Exception e) {
            return null;
        }
    }

    private void printStatus(String status, String message, String color) {
        String time = LocalTime.now().format(TIME_FORMAT);

        synchronized (System.out) {
            System.out.printf("%s[%s] [BOT %s] %-8s %s%s%n",
                    GRAY, time, traderId, color + BOLD + status + RESET,
                    GRAY, message + RESET);
        }
    }

    private void printOrder(OrderSide side, int quantity,
                            long pricePaise, String orderId) {
        String time = LocalTime.now().format(TIME_FORMAT);
        String color = side == OrderSide.BUY ? GREEN : RED;
        String shortOrderId = orderId;

        if (orderId.length() > 12) {
            shortOrderId = orderId.substring(0, 12);
        }

        synchronized (System.out) {
            System.out.printf("%s[%s] [BOT %s] %s%-4s%s  %3d shares @ %-12s Order: %s%n",
                    GRAY, time, traderId, color + BOLD, side, RESET,
                    quantity, ExchangeService.formatRupees(pricePaise), shortOrderId);
        }
    }

    private void printError(String message) {
        String time = LocalTime.now().format(TIME_FORMAT);

        synchronized (System.out) {
            System.out.printf("%s[%s] [BOT %s] %sERROR%s  %s%n",
                    GRAY, time, traderId, RED + BOLD, RESET, message);
        }
    }
}
