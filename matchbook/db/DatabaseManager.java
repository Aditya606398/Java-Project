package matchbook.db;

import matchbook.model.Order;
import matchbook.model.OrderSide;
import matchbook.model.OrderStatus;
import matchbook.model.Stock;
import matchbook.model.Trade;
import matchbook.model.User;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** Owns the application's JDBC connection and all MySQL persistence operations. */
public class DatabaseManager {
    private static final String DB_URL = System.getenv().getOrDefault(
            "MATCHBOOK_DB_URL",
            "jdbc:mysql://localhost:3306/matchbook?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
    private static final String DB_USER = System.getenv().getOrDefault("MATCHBOOK_DB_USER", "matchbook");
    private static final String DB_PASSWORD = System.getenv().getOrDefault("MATCHBOOK_DB_PASSWORD", "matchbook123");

    private Connection connection;

    /** Opens the connection, creates tables, applies small schema migrations and seeds stocks. */
    public synchronized void initialize() throws SQLException {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException exception) {
            throw new SQLException("MySQL JDBC Driver not found. Check the lib folder and classpath.", exception);
        }

        connection = DriverManager.getConnection(DB_URL, DB_USER, DB_PASSWORD);

        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS users ("
                    + "user_id INT PRIMARY KEY AUTO_INCREMENT,"
                    + "username VARCHAR(100) NOT NULL UNIQUE,"
                    + "email VARCHAR(255) NOT NULL UNIQUE,"
                    + "password_hash VARCHAR(255) NOT NULL,"
                    + "password_salt VARCHAR(255) NOT NULL,"
                    + "recovery_hash VARCHAR(255) NOT NULL,"
                    + "recovery_salt VARCHAR(255) NOT NULL,"
                    + "created_at BIGINT NOT NULL) ENGINE=InnoDB");

            statement.executeUpdate("CREATE TABLE IF NOT EXISTS stocks ("
                    + "stock_id INT PRIMARY KEY AUTO_INCREMENT,"
                    + "symbol VARCHAR(20) NOT NULL UNIQUE,"
                    + "name VARCHAR(100) NOT NULL,"
                    + "current_price_paise BIGINT NOT NULL,"
                    + "min_price_paise BIGINT NOT NULL,"
                    + "max_price_paise BIGINT NOT NULL) ENGINE=InnoDB");
        }

        // Seed the referenced stock rows before migrating legacy order/trade rows.
        insertDefaultStocks();

        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS orders ("
                    + "order_id VARCHAR(100) PRIMARY KEY,"
                    + "user_id INT NOT NULL,"
                    + "username VARCHAR(100) NOT NULL,"
                    + "stock_id INT NOT NULL,"
                    + "side VARCHAR(10) NOT NULL,"
                    + "price_paise BIGINT NOT NULL,"
                    + "original_quantity INT NOT NULL,"
                    + "remaining_quantity INT NOT NULL,"
                    + "status VARCHAR(30) NOT NULL,"
                    + "created_at BIGINT NOT NULL,"
                    + "CONSTRAINT fk_orders_user FOREIGN KEY(user_id) REFERENCES users(user_id),"
                    + "CONSTRAINT fk_orders_stock FOREIGN KEY(stock_id) REFERENCES stocks(stock_id)) ENGINE=InnoDB");
            migrateOrdersTable(statement);

            statement.executeUpdate("CREATE TABLE IF NOT EXISTS trades ("
                    + "trade_id VARCHAR(100) PRIMARY KEY,"
                    + "buy_order_id VARCHAR(100) NOT NULL,"
                    + "sell_order_id VARCHAR(100) NOT NULL,"
                    + "stock_id INT NOT NULL,"
                    + "symbol VARCHAR(50) NOT NULL,"
                    + "price_paise BIGINT NOT NULL,"
                    + "quantity INT NOT NULL,"
                    + "timestamp BIGINT NOT NULL,"
                    + "CONSTRAINT fk_trades_stock FOREIGN KEY(stock_id) REFERENCES stocks(stock_id)) ENGINE=InnoDB");
            migrateTradesTable(statement);
        }

        // Older versions zeroed remaining_quantity when an order was cancelled.
        // Recover its true unfilled quantity from recorded trade executions when possible.
        repairLegacyCancelledQuantities();
    }

    private void repairLegacyCancelledQuantities() throws SQLException {
        String sql = "UPDATE orders o SET remaining_quantity = GREATEST(0, "
                + "o.original_quantity - COALESCE((SELECT SUM(t.quantity) FROM trades t "
                + "WHERE t.buy_order_id=o.order_id OR t.sell_order_id=o.order_id), 0)) "
                + "WHERE o.status='CANCELLED' AND o.remaining_quantity=0";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        }
    }

    private void insertDefaultStocks() throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM stocks");
             ResultSet result = statement.executeQuery()) {
            if (result.next() && result.getInt(1) > 0) {
                return;
            }
        }

        String sql = "INSERT INTO stocks(symbol,name,current_price_paise,min_price_paise,max_price_paise) "
                + "VALUES(?,?,?,?,?)";
        Object[][] stocks = {
                {"RELIANCE", "Reliance Industries Ltd", 245000L, 235000L, 255000L},
                {"TCS", "Tata Consultancy Services Ltd", 385000L, 375000L, 395000L},
                {"HDFCBANK", "HDFC Bank Ltd", 165000L, 155000L, 175000L},
                {"INFY", "Infosys Ltd", 175000L, 165000L, 185000L},
                {"ICICIBANK", "ICICI Bank Ltd", 110000L, 100000L, 120000L},
                {"HINDUNILVR", "Hindustan Unilever Ltd", 240000L, 230000L, 250000L},
                {"ITC", "ITC Ltd", 45000L, 35000L, 55000L},
                {"SBIN", "State Bank of India", 80000L, 70000L, 90000L},
                {"BHARTIARTL", "Bharti Airtel Ltd", 150000L, 140000L, 160000L},
                {"KOTAKBANK", "Kotak Mahindra Bank Ltd", 175000L, 165000L, 185000L}
        };

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (Object[] stock : stocks) {
                statement.setString(1, (String) stock[0]);
                statement.setString(2, (String) stock[1]);
                statement.setLong(3, (Long) stock[2]);
                statement.setLong(4, (Long) stock[3]);
                statement.setLong(5, (Long) stock[4]);
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private void migrateOrdersTable(Statement statement) throws SQLException {
        if (hasColumn("orders", "stock_id")) {
            return;
        }
        statement.executeUpdate("ALTER TABLE orders ADD COLUMN stock_id INT NULL AFTER username");
        statement.executeUpdate("UPDATE orders SET stock_id=(SELECT MIN(stock_id) FROM stocks) WHERE stock_id IS NULL");
        statement.executeUpdate("ALTER TABLE orders MODIFY stock_id INT NOT NULL");
        statement.executeUpdate("ALTER TABLE orders ADD CONSTRAINT fk_orders_stock "
                + "FOREIGN KEY(stock_id) REFERENCES stocks(stock_id)");
    }

    private void migrateTradesTable(Statement statement) throws SQLException {
        if (hasColumn("trades", "stock_id")) {
            return;
        }
        statement.executeUpdate("ALTER TABLE trades ADD COLUMN stock_id INT NULL AFTER sell_order_id");
        statement.executeUpdate("UPDATE trades SET stock_id=(SELECT MIN(stock_id) FROM stocks) WHERE stock_id IS NULL");
        statement.executeUpdate("ALTER TABLE trades MODIFY stock_id INT NOT NULL");
        statement.executeUpdate("ALTER TABLE trades ADD CONSTRAINT fk_trades_stock "
                + "FOREIGN KEY(stock_id) REFERENCES stocks(stock_id)");
    }

    private boolean hasColumn(String tableName, String columnName) throws SQLException {
        try (ResultSet result = connection.getMetaData().getColumns(
                connection.getCatalog(), null, tableName, columnName)) {
            return result.next();
        }
    }

    public synchronized String getPasswordSalt(String username) throws SQLException {
        String sql = "SELECT password_salt FROM users WHERE username=?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, username);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getString("password_salt") : null;
            }
        }
    }

    /** Returns {email, recovery_hash, recovery_salt}, or null when the user is absent. */
    public synchronized String[] getRecoveryDetails(String username) throws SQLException {
        String sql = "SELECT email,recovery_hash,recovery_salt FROM users WHERE username=?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, username);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                return new String[]{result.getString("email"),
                        result.getString("recovery_hash"), result.getString("recovery_salt")};
            }
        }
    }

    public synchronized void createUser(String username, String email,
                                        String passwordHash, String passwordSalt,
                                        String recoveryHash, String recoverySalt) throws SQLException {
        String sql = "INSERT INTO users(username,email,password_hash,password_salt,"
                + "recovery_hash,recovery_salt,created_at) VALUES(?,?,?,?,?,?,?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, username);
            statement.setString(2, email);
            statement.setString(3, passwordHash);
            statement.setString(4, passwordSalt);
            statement.setString(5, recoveryHash);
            statement.setString(6, recoverySalt);
            statement.setLong(7, System.currentTimeMillis());
            statement.executeUpdate();
        }
    }

    public synchronized User authenticate(String username, String passwordHash) throws SQLException {
        String sql = "SELECT user_id,username,email FROM users WHERE username=? AND password_hash=?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, username);
            statement.setString(2, passwordHash);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? new User(result.getInt("user_id"),
                        result.getString("username"), result.getString("email")) : null;
            }
        }
    }

    public synchronized boolean resetPassword(String username, String email,
                                              String recoveryHash, String newHash,
                                              String newSalt) throws SQLException {
        String sql = "UPDATE users SET password_hash=?,password_salt=? "
                + "WHERE username=? AND email=? AND recovery_hash=?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, newHash);
            statement.setString(2, newSalt);
            statement.setString(3, username);
            statement.setString(4, email);
            statement.setString(5, recoveryHash);
            return statement.executeUpdate() == 1;
        }
    }

    public synchronized void saveOrder(Order order) throws SQLException {
        String sql = "INSERT INTO orders(order_id,user_id,username,stock_id,side,price_paise,"
                + "original_quantity,remaining_quantity,status,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, order.getOrderId());
            statement.setInt(2, order.getUserId());
            statement.setString(3, order.getUsername());
            statement.setInt(4, order.getStockId());
            statement.setString(5, order.getSide().name());
            statement.setLong(6, order.getPricePaise());
            statement.setInt(7, order.getOriginalQuantity());
            statement.setInt(8, order.getRemainingQuantity());
            statement.setString(9, order.getStatus().name());
            statement.setLong(10, order.getCreatedAt());
            statement.executeUpdate();
        }
    }

    public synchronized void updateOrder(Order order) throws SQLException {
        updateOrderState(order.getOrderId(), order.getRemainingQuantity(), order.getStatus());
    }

    private void updateOrderState(String orderId, int remainingQuantity, OrderStatus status)
            throws SQLException {
        String sql = "UPDATE orders SET remaining_quantity=?,status=? WHERE order_id=?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, remainingQuantity);
            statement.setString(2, status.name());
            statement.setString(3, orderId);
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Order record was not found while updating: " + orderId);
            }
        }
    }

    /** Atomically records a trade and updates both orders and the stock's last traded price. */
    public synchronized void recordTradeExecution(Trade trade,
                                                  Order incomingOrder, int incomingRemaining,
                                                  OrderStatus incomingStatus,
                                                  Order restingOrder, int restingRemaining,
                                                  OrderStatus restingStatus) throws SQLException {
        boolean previousAutoCommit = connection.getAutoCommit();
        SQLException transactionFailure = null;
        try {
            connection.setAutoCommit(false);
            saveTradeInternal(trade);
            updateStockPriceInternal(trade.getStockId(), trade.getPricePaise());
            updateOrderState(incomingOrder.getOrderId(), incomingRemaining, incomingStatus);
            updateOrderState(restingOrder.getOrderId(), restingRemaining, restingStatus);
            connection.commit();
        } catch (SQLException exception) {
            transactionFailure = exception;
            try {
                connection.rollback();
            } catch (SQLException rollbackFailure) {
                exception.addSuppressed(rollbackFailure);
            }
            throw exception;
        } finally {
            try {
                connection.setAutoCommit(previousAutoCommit);
            } catch (SQLException resetFailure) {
                if (transactionFailure != null) {
                    transactionFailure.addSuppressed(resetFailure);
                } else {
                    throw resetFailure;
                }
            }
        }
    }

    private void saveTradeInternal(Trade trade) throws SQLException {
        String sql = "INSERT INTO trades(trade_id,buy_order_id,sell_order_id,stock_id,symbol,"
                + "price_paise,quantity,timestamp) VALUES(?,?,?,?,?,?,?,?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, trade.getTradeId());
            statement.setString(2, trade.getBuyOrderId());
            statement.setString(3, trade.getSellOrderId());
            statement.setInt(4, trade.getStockId());
            statement.setString(5, trade.getSymbol());
            statement.setLong(6, trade.getPricePaise());
            statement.setInt(7, trade.getQuantity());
            statement.setLong(8, trade.getTimestamp());
            statement.executeUpdate();
        }
    }

    public synchronized boolean cancelOpenOrder(String orderId, int userId) throws SQLException {
        String sql = "UPDATE orders SET status='CANCELLED' WHERE order_id=? AND user_id=? "
                + "AND remaining_quantity>0 AND status IN ('OPEN','PARTIALLY_FILLED')";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, orderId);
            statement.setInt(2, userId);
            return statement.executeUpdate() == 1;
        }
    }

    public synchronized List<Order> loadOpenOrders() throws SQLException {
        List<Order> orders = new ArrayList<>();
        String sql = "SELECT * FROM orders WHERE remaining_quantity>0 "
                + "AND status IN ('OPEN','PARTIALLY_FILLED') ORDER BY created_at,order_id";
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                Order order = mapOrder(result);
                orders.add(order);
            }
        }
        return orders;
    }

    public synchronized List<Order> getUserOrders(int userId) throws SQLException {
        List<Order> orders = new ArrayList<>();
        String sql = "SELECT * FROM orders WHERE user_id=? ORDER BY created_at DESC,order_id DESC";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    orders.add(mapOrder(result));
                }
            }
        }
        return orders;
    }

    private Order mapOrder(ResultSet result) throws SQLException {
        Order order = new Order(result.getString("order_id"),
                result.getInt("user_id"), result.getString("username"),
                result.getInt("stock_id"), OrderSide.valueOf(result.getString("side")),
                result.getLong("price_paise"), result.getInt("original_quantity"),
                result.getLong("created_at"));
        order.restore(result.getInt("remaining_quantity"),
                OrderStatus.valueOf(result.getString("status")));
        return order;
    }

    public synchronized List<Trade> getTrades() throws SQLException {
        List<Trade> trades = new ArrayList<>();
        String sql = "SELECT * FROM trades ORDER BY timestamp DESC,trade_id DESC";
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                trades.add(mapTrade(result));
            }
        }
        return trades;
    }

    public synchronized List<Trade> getUserTrades(int userId) throws SQLException {
        List<Trade> trades = new ArrayList<>();
        String sql = "SELECT DISTINCT t.* FROM trades t "
                + "JOIN orders o ON (t.buy_order_id=o.order_id OR t.sell_order_id=o.order_id) "
                + "WHERE o.user_id=? ORDER BY t.timestamp DESC,t.trade_id DESC";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    trades.add(mapTrade(result));
                }
            }
        }
        return trades;
    }

    private Trade mapTrade(ResultSet result) throws SQLException {
        return new Trade(result.getString("trade_id"),
                result.getString("buy_order_id"), result.getString("sell_order_id"),
                result.getInt("stock_id"), result.getString("symbol"),
                result.getLong("price_paise"), result.getInt("quantity"),
                result.getLong("timestamp"));
    }

    public synchronized boolean orderBelongsToUser(String orderId, int userId) throws SQLException {
        String sql = "SELECT order_id FROM orders WHERE order_id=? AND user_id=? "
                + "AND remaining_quantity>0 AND status IN ('OPEN','PARTIALLY_FILLED')";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, orderId);
            statement.setInt(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    public synchronized List<Stock> getAllStocks() throws SQLException {
        List<Stock> stocks = new ArrayList<>();
        String sql = "SELECT stock_id,symbol,name,current_price_paise,min_price_paise,max_price_paise "
                + "FROM stocks ORDER BY stock_id";
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                stocks.add(mapStock(result));
            }
        }
        return stocks;
    }

    public synchronized Stock getStockById(int stockId) throws SQLException {
        String sql = "SELECT stock_id,symbol,name,current_price_paise,min_price_paise,max_price_paise "
                + "FROM stocks WHERE stock_id=?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, stockId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? mapStock(result) : null;
            }
        }
    }

    public synchronized Stock getStockBySymbol(String symbol) throws SQLException {
        String sql = "SELECT stock_id,symbol,name,current_price_paise,min_price_paise,max_price_paise "
                + "FROM stocks WHERE symbol=?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, symbol);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? mapStock(result) : null;
            }
        }
    }

    private Stock mapStock(ResultSet result) throws SQLException {
        return new Stock(result.getInt("stock_id"), result.getString("symbol"),
                result.getString("name"), result.getLong("current_price_paise"),
                result.getLong("min_price_paise"), result.getLong("max_price_paise"));
    }

    public synchronized void updateStockPrice(int stockId, long newPricePaise) throws SQLException {
        updateStockPriceInternal(stockId, newPricePaise);
    }

    private void updateStockPriceInternal(int stockId, long newPricePaise) throws SQLException {
        if (newPricePaise <= 0) {
            throw new SQLException("Stock price must be positive.");
        }
        String sql = "UPDATE stocks SET current_price_paise=?,min_price_paise=?,max_price_paise=? "
                + "WHERE stock_id=?";
        long minPrice = Math.max(1, newPricePaise - 10000);
        long maxPrice = newPricePaise + 10000;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, newPricePaise);
            statement.setLong(2, minPrice);
            statement.setLong(3, maxPrice);
            statement.setInt(4, stockId);
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Stock record was not found: " + stockId);
            }
        }
    }

    /** Marks all open orders as cancelled while preserving their unfilled quantities in history. */
    public synchronized void clearOrderBook() throws SQLException {
        String sql = "UPDATE orders SET status='CANCELLED' WHERE remaining_quantity>0 "
                + "AND status IN ('OPEN','PARTIALLY_FILLED')";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        }
    }

    /** Clears only the selected instrument's open orders. */
    public synchronized void clearOrderBook(int stockId) throws SQLException {
        String sql = "UPDATE orders SET status='CANCELLED' WHERE stock_id=? AND remaining_quantity>0 "
                + "AND status IN ('OPEN','PARTIALLY_FILLED')";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, stockId);
            statement.executeUpdate();
        }
    }

    public synchronized void clearAllOrders() throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("DELETE FROM orders")) {
            statement.executeUpdate();
        }
    }

    public synchronized void clearAllTrades() throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("DELETE FROM trades")) {
            statement.executeUpdate();
        }
    }

    /** Deletes trades, orders and users in one transaction, respecting foreign-key order. */
    public synchronized void clearAllData() throws SQLException {
        boolean previousAutoCommit = connection.getAutoCommit();
        SQLException transactionFailure = null;
        try {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM trades");
                statement.executeUpdate("DELETE FROM orders");
                statement.executeUpdate("DELETE FROM users");
            }
            connection.commit();
        } catch (SQLException exception) {
            transactionFailure = exception;
            try {
                connection.rollback();
            } catch (SQLException rollbackFailure) {
                exception.addSuppressed(rollbackFailure);
            }
            throw exception;
        } finally {
            try {
                connection.setAutoCommit(previousAutoCommit);
            } catch (SQLException resetFailure) {
                if (transactionFailure != null) {
                    transactionFailure.addSuppressed(resetFailure);
                } else {
                    throw resetFailure;
                }
            }
        }
    }

    public synchronized void close() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }
}
