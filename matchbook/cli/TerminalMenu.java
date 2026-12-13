package matchbook.cli;

import matchbook.exceptions.AuthenticationException;
import matchbook.model.*;
import matchbook.service.AuthenticationService;
import matchbook.service.ExchangeService;
import matchbook.trader.AutomatedTrader;
import matchbook.analytics.TradeAnalytics;
import matchbook.analytics.TradeAnalyticsReport;
import matchbook.storage.CsvService;
import matchbook.concurrency.ConcurrentTradeProcessor;
import matchbook.util.MoneyUtils;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

public class TerminalMenu {
    private final Scanner scanner;
    private final AuthenticationService authentication;
    private final ExchangeService exchange;
    private final CsvService csvService;
    private User currentUser;
    private Stock currentStock;
    private final List<AutomatedTrader> autoTraders;
    private final List<Thread> traderThreads;
    private boolean inputClosed;

    public TerminalMenu(Scanner scanner, AuthenticationService authentication,
                        ExchangeService exchange) {
        this.scanner = scanner;
        this.authentication = authentication;
        this.exchange = exchange;
        this.csvService = new CsvService();
        this.autoTraders = new ArrayList<>();
        this.traderThreads = new ArrayList<>();
        this.inputClosed = false;
        // Default to RELIANCE (stock_id = 1)
        try {
            this.currentStock = exchange.getDatabase().getStockById(1);
        } catch (Exception e) {
            this.currentStock = null;
        }
    }

    public void start() {
        boolean running = true;
        try {
            while (running && !inputClosed) {
                System.out.println();
                System.out.println("======================================");
                System.out.println("              MATCHBOOK");
                System.out.println("       LIMIT ORDER BOOK SIMULATOR");
                System.out.println("======================================");
                System.out.println("1. Login");
                System.out.println("2. Register");
                System.out.println("3. Reset Password");
                System.out.println("4. Exit");
                System.out.println("5. Help / Instructions");
                System.out.print("Choose: ");

                int choice = readInt();
                if (choice == 1) {
                    login();
                } else if (choice == 2) {
                    register();
                } else if (choice == 3) {
                    resetPassword();
                } else if (choice == 4) {
                    running = false;
                } else if (choice == 5) {
                    showMainMenuHelp();
                } else if (!inputClosed) {
                    System.out.println("Invalid choice. Enter a number from 1 to 5.");
                }
            }
        } finally {
            stopAutomatedTraders();
        }
    }

    private void showMainMenuHelp() {
        System.out.println();
        System.out.println("======================================");
        System.out.println("          MATCHBOOK HELP");
        System.out.println("======================================");
        System.out.println("1. Login - Sign in with your username and password.");
        System.out.println("2. Register - Create a new MatchBook account.");
        System.out.println("3. Reset Password - Recover access using your registered details and recovery answer.");
        System.out.println("4. Exit - Close the application.");
        System.out.println("5. Help / Instructions - Display this help information.");
        System.out.println();
        System.out.println("After registering, choose Login to access the trading menu.");
        System.out.println("======================================");
    }

    private void showUserMenuHelp() {
        System.out.println();
        System.out.println("======================================");
        System.out.println("          MATCHBOOK HELP");
        System.out.println("======================================");
        System.out.println("1. Place limit order - Submit a BUY or SELL order for the selected stock.");
        System.out.println("2. Cancel my open order - Cancel one of your orders that is still open.");
        System.out.println("3. View order book - See the current BUY and SELL orders.");
        System.out.println("4. View my orders - See the orders you have submitted.");
        System.out.println("5. View my trade history - See your completed trades.");
        System.out.println("6. Start automated traders - Start the trading bots.");
        System.out.println("7. Stop automated traders - Stop the trading bots.");
        System.out.println("8. Import orders from CSV - Read orders from a CSV file for the selected stock.");
        System.out.println("9. Export all trades to CSV - Save trade records to data/trades_export.csv.");
        System.out.println("10. View trade analytics - Display statistics calculated from trades.");
        System.out.println("11. Concurrent CSV persistence + analytics - Run CSV persistence and analytics processing concurrently.");
        System.out.println("12. Select stock - Choose the stock for new orders and CSV imports.");
        System.out.println("13. Logout - Return to the main menu.");
        System.out.println("14. Clear data - Open the data-clearing options. Check the confirmation prompts carefully.");
        System.out.println("15. Help / Instructions - Display this help information.");
        System.out.println();
        System.out.println("Tip: Select a stock before placing or importing orders.");
        System.out.println("Prices are entered in rupees and quantities are entered as whole shares.");
        System.out.println("======================================");
    }

    private void register() {
        try {
            System.out.print("Username: ");
            String username = readLine().trim();
            System.out.print("Email: ");
            String email = readLine().trim();
            System.out.print("Password (minimum 8 characters): ");
            String password = readPasswordHidden();
            System.out.print("Recovery question answer: ");
            String answer = readLine();

            authentication.register(username, email, password, answer);
            System.out.println("Registration successful. You can now log in.");
        } catch (Exception exception) {
            System.out.println("Registration failed: " + exception.getMessage());
        }
    }

    private void login() {
        try {
            System.out.print("Username: ");
            String username = readLine().trim();
            System.out.print("Password: ");
            String password = readPasswordHidden();

            currentUser = authentication.login(username, password);
            userMenu();
        } catch (Exception exception) {
            System.out.println("Login failed: " + exception.getMessage());
        }
    }

    private void resetPassword() {
        try {
            System.out.print("Username: ");
            String username = readLine().trim();
            System.out.print("Registered email: ");
            String email = readLine().trim();
            System.out.print("Recovery answer: ");
            String answer = readLine();
            System.out.print("New password: ");
            String newPassword = readPasswordHidden();

            authentication.resetPassword(username, email, answer, newPassword);
            System.out.println("Password updated. You can now log in.");
        } catch (Exception exception) {
            System.out.println("Password reset failed: " + exception.getMessage());
        }
    }

    private void userMenu() {
        boolean loggedIn = true;

        while (loggedIn && !inputClosed) {
            // Refresh stock price from database to reflect latest trades
            if (currentStock != null) {
                try {
                    Stock refreshed = exchange.getDatabase().getStockById(currentStock.getStockId());
                    if (refreshed != null) {
                        currentStock = refreshed;
                    }
                } catch (Exception e) {
                    // Ignore and use cached stock
                }
            }

            System.out.println();
            System.out.println("======================================");
            System.out.println("MATCHBOOK | User: " + currentUser.getUsername());
            if (currentStock != null) {
                System.out.println("Instrument: " + currentStock.getSymbol() + " (" + currentStock.getName() + ")");
                System.out.println("Current Price: " + ExchangeService.formatRupees(currentStock.getCurrentPricePaise()));
                System.out.println("Valid Range: " + currentStock.getPriceRangeDisplay());
            } else {
                System.out.println("Instrument: None selected");
            }
            System.out.println("======================================");
            System.out.println("1. Place limit order");
            System.out.println("2. Cancel my open order");
            System.out.println("3. View order book");
            System.out.println("4. View my orders");
            System.out.println("5. View my trade history");
            System.out.println("6. Start automated traders");
            System.out.println("7. Stop automated traders");
            System.out.println("8. Import orders from CSV");
            System.out.println("9. Export all trades to CSV");
            System.out.println("10. View trade analytics");
            System.out.println("11. Concurrent CSV persistence + analytics");
            System.out.println("12. Select stock");
            System.out.println("13. Logout");
            System.out.println("14. Clear data");
            System.out.println("15. Help / Instructions");
            System.out.print("Choose: ");

            int choice = readInt();

            if (choice == 1) {
                placeOrder();
            } else if (choice == 2) {
                cancelOrder();
            } else if (choice == 3) {
                showOrderBook();
            } else if (choice == 4) {
                showMyOrders();
            } else if (choice == 5) {
                showMyTrades();
            } else if (choice == 6) {
                startAutomatedTraders();
            } else if (choice == 7) {
                stopAutomatedTraders();
            } else if (choice == 8) {
                importOrders();
            } else if (choice == 9) {
                exportTrades();
            } else if (choice == 10) {
                showTradeAnalytics();
            } else if (choice == 11) {
                runConcurrentTradeProcessing();
            } else if (choice == 12) {
                selectStock();
            } else if (choice == 13) {
                stopAutomatedTraders();
                currentUser = null;
                loggedIn = false;
            } else if (choice == 14) {
                runClearDataMenu();
                if (currentUser == null) {
                    loggedIn = false;
                }
            } else if (choice == 15) {
                showUserMenuHelp();
            } else {
                System.out.println("Invalid choice.");
            }
        }
    }

    private void selectStock() {
        try {
            List<Stock> stocks = exchange.getDatabase().getAllStocks();
            if (stocks.isEmpty()) {
                System.out.println("No stocks available.");
                return;
            }

            System.out.println();
            System.out.println("======================================");
            System.out.println("         SELECT STOCK");
            System.out.println("======================================");
            for (int i = 0; i < stocks.size(); i++) {
                Stock s = stocks.get(i);
                String marker = (currentStock != null && s.getStockId() == currentStock.getStockId()) ? " <- current" : "";
                System.out.printf("%d. %s%s%n", i + 1, s, marker);
            }
            System.out.println("0. Cancel");
            System.out.print("Choose: ");

            int choice = readInt();
            if (choice >= 1 && choice <= stocks.size()) {
                currentStock = stocks.get(choice - 1);
                System.out.println("Selected: " + currentStock.getSymbol() + " (" + currentStock.getName() + ")");
            } else if (choice != 0) {
                System.out.println("Invalid choice.");
            }
        } catch (Exception exception) {
            System.out.println("Failed to load stocks: " + exception.getMessage());
        }
    }

    private void placeOrder() {
        if (currentStock == null) {
            System.out.println("No stock selected. Please select a stock first (option 12).");
            return;
        }

        try {
            System.out.print("Side (BUY/SELL): ");
            OrderSide side = OrderSide.valueOf(readLine().trim().toUpperCase());

            System.out.println("Valid price range for " + currentStock.getSymbol() + ": " + currentStock.getPriceRangeDisplay());
            System.out.print("Limit price in ₹ (for example " + ExchangeService.formatPrice(currentStock.getCurrentPricePaise()) + "): ");
            long price = MoneyUtils.parseRupeesToPaise(readLine());

            System.out.print("Quantity: ");
            int quantity = Integer.parseInt(readLine().trim());

            String orderId = exchange.placeOrder(currentUser.getUserId(),
                    currentUser.getUsername(), side, price, quantity, currentStock.getStockId());

            System.out.println("Order accepted. Order ID: " + orderId);
        } catch (Exception exception) {
            System.out.println("Order rejected: " + exception.getMessage());
        }
    }

    private void cancelOrder() {
        try {
            System.out.print("Order ID: ");
            String orderId = readLine().trim();
            exchange.cancelOrder(orderId, currentUser.getUserId());
            System.out.println("Order cancelled.");
        } catch (Exception exception) {
            System.out.println("Cancellation failed: " + exception.getMessage());
        }
    }

    private void showOrderBook() {
        if (currentStock == null) {
            System.out.println("No stock selected. Please select a stock first (option 12).");
            return;
        }

        List<Order> orders = exchange.getBookOrders(currentStock.getStockId());

        System.out.println();
        System.out.println("SELL ORDERS (lowest price first) - " + currentStock.getSymbol());
        printSide(orders, OrderSide.SELL);

        System.out.println("-----------------------------------------------");
        System.out.println("BUY ORDERS (highest price first) - " + currentStock.getSymbol());
        printSide(orders, OrderSide.BUY);

    }

    private void printSide(List<Order> orders, OrderSide side) {
        boolean found = false;
        for (Order order : orders) {
            if (order.getSide() == side) {
                found = true;
                System.out.printf("%-12s %-8s %-12s %-10d %-20s%n",
                        order.getOrderId(), side,
                        ExchangeService.formatRupees(order.getPricePaise()),
                        order.getRemainingQuantity(), order.getUsername());
            }
        }
        if (!found) {
            System.out.println("(no orders)");
        }
    }

    private void showMyOrders() {
        try {
            List<Order> orders = exchange.getMyOrders(currentUser.getUserId());
            if (orders.isEmpty()) {
                System.out.println("No orders found for this account.");
                return;
            }
            System.out.println("ORDER ID | STOCK | SIDE | PRICE | ORIGINAL | REMAINING | STATUS");
            for (Order order : orders) {
                String stockSymbol = getStockSymbol(order.getStockId());
                System.out.println(order.getOrderId() + " | " + stockSymbol
                        + " | " + order.getSide()
                        + " | " + ExchangeService.formatRupees(order.getPricePaise())
                        + " | " + order.getOriginalQuantity()
                        + " | " + order.getRemainingQuantity()
                        + " | " + order.getStatus());
            }
        } catch (SQLException exception) {
            System.out.println("Could not load orders: " + exception.getMessage());
        }
    }

    private void showMyTrades() {
        try {
            List<Trade> trades = exchange.getMyTrades(currentUser.getUserId());
            if (trades.isEmpty()) {
                System.out.println("No completed trades found for this account.");
                return;
            }
            System.out.println("TRADE ID | BUY ORDER | SELL ORDER | STOCK | PRICE | QUANTITY");
            for (Trade trade : trades) {
                System.out.println(trade.getTradeId() + " | "
                        + trade.getBuyOrderId() + " | "
                        + trade.getSellOrderId() + " | "
                        + trade.getSymbol() + " | "
                        + ExchangeService.formatRupees(trade.getPricePaise())
                        + " | " + trade.getQuantity());
            }
        } catch (SQLException exception) {
            System.out.println("Could not load trades: " + exception.getMessage());
        }
    }

    private String getStockSymbol(int stockId) {
        try {
            Stock stock = exchange.getDatabase().getStockById(stockId);
            return stock != null ? stock.getSymbol() : "UNKNOWN";
        } catch (Exception e) {
            return "UNKNOWN";
        }
    }

    private void startAutomatedTraders() {
        if (traderThreads.stream().anyMatch(Thread::isAlive)) {
            System.out.println("Automated traders are already running. Stop them before starting another group.");
            return;
        }
        autoTraders.clear();
        traderThreads.clear();
        if (currentStock == null) {
            System.out.println("No stock selected. Please select a stock first (option 12).");
            return;
        }

        System.out.print("Number of automated traders (1-10): ");
        int count = readInt();

        if (count < 1 || count > 10) {
            System.out.println("Choose between 1 and 10.");
            return;
        }

        for (int index = 1; index <= count; index++) {
            AutomatedTrader trader = new AutomatedTrader(exchange,
                    currentUser.getUserId(),
                    currentUser.getUsername() + "-BOT-" + index, 20, currentStock.getStockId());
            Thread thread = new Thread(trader, "TRADER-" + String.format("%02d", index));
            autoTraders.add(trader);
            traderThreads.add(thread);
            thread.start();
        }
    }

    private void stopAutomatedTraders() {
        if (autoTraders.isEmpty() && traderThreads.isEmpty()) {
            return;
        }
        for (AutomatedTrader trader : autoTraders) {
            trader.stop();
        }

        for (Thread thread : traderThreads) {
            try {
                thread.join(2000);
                if (thread.isAlive()) {
                    thread.interrupt();
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }

        autoTraders.clear();
        traderThreads.clear();
        System.out.println("========== AUTOMATED TRADERS STOPPED ==========");
    }

    private void importOrders() {
        if (currentStock == null) {
            System.out.println("No stock selected. Please select a stock first (option 12).");
            return;
        }

        try {
            System.out.print("CSV path (default data/import_orders.csv): ");
            String value = readLine().trim();
            Path path;
            if (value.isEmpty()) {
                path = Path.of("data/import_orders.csv");
            } else {
                path = Path.of(value);
            }

            int count = csvService.importOrders(path, (side, price, quantity) ->
                    exchange.placeOrder(currentUser.getUserId(),
                            currentUser.getUsername(), side, price, quantity, currentStock.getStockId()));

            System.out.println("Imported orders: " + count);
        } catch (Exception exception) {
            System.out.println("Import failed: " + exception.getMessage());
        }
    }

    private void exportTrades() {
        try {
            List<Trade> trades = exchange.getAllTrades();
            csvService.exportTrades(trades, Path.of("data/trades_export.csv"));
            System.out.println("Trades exported to data/trades_export.csv");
        } catch (Exception exception) {
            System.out.println("Export failed: " + exception.getMessage());
        }
    }

    private void showTradeAnalytics() {
        try {
            List<Trade> trades = exchange.getAllTrades();

            if (trades.isEmpty()) {
                System.out.println("No trades available for analytics.");
                return;
            }

            TradeAnalyticsReport report = TradeAnalytics.generateReport(trades);
            System.out.println();
            System.out.println(report);

            // Additional query options
            System.out.println();
            System.out.println("Additional queries available:");
            System.out.println("  a. Show recent trades (last 10)");
            System.out.println("  b. Show trades above a price");
            System.out.print("Select query (or press Enter to continue): ");

            String queryChoice = readLine().trim().toLowerCase();

            if (queryChoice.equals("a")) {
                List<Trade> recent = TradeAnalytics.getRecentTrades(trades, 10);
                System.out.println("\n--- Recent Trades (newest first) ---");
                for (Trade trade : recent) {
                    System.out.printf("%s | %s | %s | %s | %s | %d shares%n",
                            trade.getTradeId(), trade.getBuyOrderId(), trade.getSellOrderId(),
                            trade.getSymbol(), ExchangeService.formatRupees(trade.getPricePaise()),
                            trade.getQuantity());
                }
            } else if (queryChoice.equals("b")) {
                System.out.print("Minimum price in ₹ (e.g., 1250.00): ");
                String priceInput = readLine().trim();
                try {
                    long minPricePaise = MoneyUtils.parseRupeesToPaise(priceInput);
                    List<Trade> filtered = TradeAnalytics.findTradesAtOrAbovePrice(trades, minPricePaise);
                    System.out.println("\n--- Trades at or above " + ExchangeService.formatRupees(minPricePaise) + " ---");
                    for (Trade trade : filtered) {
                        System.out.printf("%s | %s | %s | %s | %s | %d shares%n",
                                trade.getTradeId(), trade.getBuyOrderId(), trade.getSellOrderId(),
                                trade.getSymbol(), ExchangeService.formatRupees(trade.getPricePaise()),
                                trade.getQuantity());
                    }
                } catch (IllegalArgumentException e) {
                    System.out.println("Invalid price format: " + e.getMessage());
                }
            }

        } catch (SQLException exception) {
            System.out.println("Could not load trades: " + exception.getMessage());
        } catch (Exception exception) {
            System.out.println("Analytics failed: " + exception.getMessage());
        }
    }

    /**
     * Demonstrates post-trade concurrency without allowing worker threads to
     * access or mutate the live matching engine.
     */
    private void runConcurrentTradeProcessing() {
        try {
            List<Trade> trades = exchange.getAllTrades();
            if (trades.isEmpty()) {
                System.out.println("No completed trades available. Execute trades first.");
                return;
            }

            System.out.print("CSV path (default data/concurrent_trades.csv): ");
            String value = readLine().trim();
            Path csvPath = value.isEmpty()
                    ? Path.of("data/concurrent_trades.csv")
                    : Path.of(value);

            ConcurrentTradeProcessor processor = new ConcurrentTradeProcessor();
            ConcurrentTradeProcessor.ProcessingResult result =
                    processor.process(List.copyOf(trades), csvPath);

            System.out.println();
            System.out.println("========== CONCURRENT PROCESSING COMPLETE ==========");
            System.out.println("Trades processed: " + result.processedTradeCount());
            System.out.println("CSV saved to: " + result.csvPath());
            System.out.println();
            System.out.println(result.analyticsReport());
            System.out.println("=====================================================");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            System.out.println("Concurrent processing was interrupted.");
        } catch (Exception exception) {
            System.out.println("Concurrent processing failed: " + exception.getMessage());
        }
    }

    private void runClearDataMenu() {
        boolean inClearMenu = true;
        while (inClearMenu && !inputClosed) {
            System.out.println();
            System.out.println("======================================");
            System.out.println("         CLEAR DATA MENU");
            System.out.println("======================================");
            System.out.println("1. Cancel all open orders for the selected stock (keeps order history)");
            System.out.println("2. Delete all orders (including order history)");
            System.out.println("3. Delete all trades");
            System.out.println("4. Reset all application data (users, orders and trades)");
            System.out.println("5. Back to user menu");
            System.out.print("Choose: ");

            int choice = readInt();

            if (choice == 1) {
                clearOrderBook();
            } else if (choice == 2) {
                clearAllOrders();
            } else if (choice == 3) {
                clearAllTrades();
            } else if (choice == 4) {
                clearAllData();
            } else if (choice == 5) {
                inClearMenu = false;
            } else {
                System.out.println("Invalid choice.");
            }
        }
    }

    private void clearOrderBook() {
        if (currentStock == null) {
            System.out.println("No stock selected. This will clear ALL order books. Confirm (yes/no): ");
            String confirm = readLine().trim().toLowerCase();
            if (!confirm.equals("yes")) {
                System.out.println("Cancelled.");
                return;
            }
            try {
                exchange.clearOrderBook();
                System.out.println("All open orders were cancelled. Order history was preserved.");
            } catch (Exception exception) {
                System.out.println("Failed to clear order book: " + exception.getMessage());
            }
        } else {
            try {
                System.out.print("This will cancel all OPEN orders for " + currentStock.getSymbol() + ". Confirm (yes/no): ");
                String confirm = readLine().trim().toLowerCase();
                if (!confirm.equals("yes")) {
                    System.out.println("Cancelled.");
                    return;
                }
                exchange.clearOrderBook(currentStock.getStockId());
                System.out.println("Open orders for " + currentStock.getSymbol()
                        + " were cancelled. Orders in other stocks were not changed.");
            } catch (Exception exception) {
                System.out.println("Failed to clear order book: " + exception.getMessage());
            }
        }
    }

    private void clearAllOrders() {
        try {
            System.out.print("This will delete ALL orders (history + open). Confirm (yes/no): ");
            String confirm = readLine().trim().toLowerCase();
            if (!confirm.equals("yes")) {
                System.out.println("Cancelled.");
                return;
            }
            exchange.clearAllOrders();
            System.out.println("All orders cleared.");
        } catch (Exception exception) {
            System.out.println("Failed to clear orders: " + exception.getMessage());
        }
    }

    private void clearAllTrades() {
        try {
            System.out.print("This will delete ALL trades. Confirm (yes/no): ");
            String confirm = readLine().trim().toLowerCase();
            if (!confirm.equals("yes")) {
                System.out.println("Cancelled.");
                return;
            }
            exchange.clearAllTrades();
            System.out.println("All trades cleared.");
        } catch (Exception exception) {
            System.out.println("Failed to clear trades: " + exception.getMessage());
        }
    }

    private void clearAllData() {
        try {
            System.out.print("This will delete EVERYTHING (users, orders, trades). Confirm (yes/no): ");
            String confirm = readLine().trim().toLowerCase();
            if (!confirm.equals("yes")) {
                System.out.println("Cancelled.");
                return;
            }
            stopAutomatedTraders();
            exchange.clearAllData();
            System.out.println("All users, orders and trades were deleted. You will be logged out.");
            currentUser = null;
        } catch (Exception exception) {
            System.out.println("Failed to clear all data: " + exception.getMessage());
        }
    }

    private String readPasswordHidden() {
        java.io.Console console = System.console();

        if (console == null) {
            throw new IllegalStateException(
                    "Hidden password input is unavailable. Run MatchBook from an interactive terminal."
            );
        }

        char[] password = console.readPassword();
        if (password == null) {
            inputClosed = true;
            return "";
        }

        try {
            return new String(password);
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }

    /** Reads one line and lets menus exit cleanly when the terminal sends EOF. */
    private String readLine() {
        if (!scanner.hasNextLine()) {
            inputClosed = true;
            return "";
        }
        return scanner.nextLine();
    }

    private int readInt() {
        String value = readLine().trim();
        if (inputClosed) {
            return -1;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            return -1;
        }
    }
}