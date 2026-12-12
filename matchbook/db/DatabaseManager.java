
package matchbook.db;

import matchbook.model.*;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class DatabaseManager {

    private Connection connection;
    private static final String DB_URL =
            "jdbc:mysql://localhost:3306/matchbook?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

    private static final String DB_USER = "matchbook";
    private static final String DB_PASSWORD = "matchbook123";

    public void initialize() throws SQLException {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            throw new SQLException("MySQL JDBC Driver not found. Check your JAR classpath.", e);
        }

        connection = DriverManager.getConnection(
                DB_URL, DB_USER, DB_PASSWORD);

        try (Statement statement = connection.createStatement()) {

            statement.executeUpdate(
                "CREATE TABLE IF NOT EXISTS users (" +
                "user_id INT PRIMARY KEY AUTO_INCREMENT," +
                "username VARCHAR(100) NOT NULL UNIQUE," +
                "email VARCHAR(255) NOT NULL UNIQUE," +
                "password_hash VARCHAR(255) NOT NULL," +
                "password_salt VARCHAR(255) NOT NULL," +
                "recovery_hash VARCHAR(255) NOT NULL," +
                "recovery_salt VARCHAR(255) NOT NULL," +
                "created_at BIGINT NOT NULL" +
                ") ENGINE=InnoDB"
            );

            statement.executeUpdate(
                "CREATE TABLE IF NOT EXISTS stocks (" +
                "stock_id INT PRIMARY KEY AUTO_INCREMENT," +
                "symbol VARCHAR(20) NOT NULL UNIQUE," +
                "name VARCHAR(100) NOT NULL," +
                "current_price_paise BIGINT NOT NULL," +
                "min_price_paise BIGINT NOT NULL," +
                "max_price_paise BIGINT NOT NULL" +
                ") ENGINE=InnoDB"
            );

            statement.executeUpdate(
                "CREATE TABLE IF NOT EXISTS orders (" +
                "order_id VARCHAR(100) PRIMARY KEY," +
                "user_id INT NOT NULL," +
                "username VARCHAR(100) NOT NULL," +
                "stock_id INT NOT NULL," +
                "side VARCHAR(10) NOT NULL," +
                "price_paise BIGINT NOT NULL," +
                "original_quantity INT NOT NULL," +
                "remaining_quantity INT NOT NULL," +
                "status VARCHAR(30) NOT NULL," +
                "created_at BIGINT NOT NULL," +
                "FOREIGN KEY(user_id) REFERENCES users(user_id)," +
                "FOREIGN KEY(stock_id) REFERENCES stocks(stock_id)" +
                ") ENGINE=InnoDB"
            );

            // Migrate existing orders table: add stock_id column if it doesn't exist
            migrateOrdersTable(statement);

            statement.executeUpdate(
                "CREATE TABLE IF NOT EXISTS trades (" +
                "trade_id VARCHAR(100) PRIMARY KEY," +
                "buy_order_id VARCHAR(100) NOT NULL," +
                "sell_order_id VARCHAR(100) NOT NULL," +
                "stock_id INT NOT NULL," +
                "symbol VARCHAR(50) NOT NULL," +
                "price_paise BIGINT NOT NULL," +
                "quantity INT NOT NULL," +
                "timestamp BIGINT NOT NULL," +
                "FOREIGN KEY(stock_id) REFERENCES stocks(stock_id)" +
                ") ENGINE=InnoDB"
            );

            // Migrate existing trades table: add stock_id column if it doesn't exist
            migrateTradesTable(statement);

            // Insert default stocks if table is empty
            insertDefaultStocks();
        }
    }

    private void insertDefaultStocks() throws SQLException {
        String checkSql = "SELECT COUNT(*) FROM stocks";
        try (PreparedStatement stmt = connection.prepareStatement(checkSql);
             ResultSet rs = stmt.executeQuery()) {
            if (rs.next() && rs.getInt(1) > 0) {
                return; // Stocks already exist
            }
        }

        String sql = "INSERT INTO stocks(symbol, name, current_price_paise, min_price_paise, max_price_paise) VALUES(?,?,?,?,?)";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            // Popular Indian stocks with approximate prices (in paise)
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

            for (Object[] stock : stocks) {
                stmt.setString(1, (String) stock[0]);
                stmt.setString(2, (String) stock[1]);
                stmt.setLong(3, (Long) stock[2]);
                stmt.setLong(4, (Long) stock[3]);
                stmt.setLong(5, (Long) stock[4]);
                stmt.addBatch();
            }
            stmt.executeBatch();
        }
    }

    private void migrateOrdersTable(Statement statement) throws SQLException {
        // Check if stock_id column exists in orders table
        try (ResultSet rs = connection.getMetaData().getColumns(null, null, "orders", "stock_id")) {
            if (!rs.next()) {
                // Column doesn't exist, add it with default value of 1 (RELIANCE)
                statement.executeUpdate(
                    "ALTER TABLE orders ADD COLUMN stock_id INT NOT NULL DEFAULT 1 " +
                    "AFTER username"
                );
                // Add foreign key constraint
                statement.executeUpdate(
                    "ALTER TABLE orders ADD FOREIGN KEY (stock_id) REFERENCES stocks(stock_id)"
                );
            }
        }
    }

    private void migrateTradesTable(Statement statement) throws SQLException {
        // Check if stock_id column exists in trades table
        try (ResultSet rs = connection.getMetaData().getColumns(null, null, "trades", "stock_id")) {
            if (!rs.next()) {
                // Column doesn't exist, add it with default value of 1 (RELIANCE)
                statement.executeUpdate(
                    "ALTER TABLE trades ADD COLUMN stock_id INT NOT NULL DEFAULT 1 " +
                    "AFTER sell_order_id"
                );
                // Add foreign key constraint
                statement.executeUpdate(
                    "ALTER TABLE trades ADD FOREIGN KEY (stock_id) REFERENCES stocks(stock_id)"
                );
            }
        }
    }

    public Connection getConnection() {
        return connection;
    }

    public void createUser(String username, String email,
            String passwordHash, String passwordSalt,
            String recoveryHash, String recoverySalt)
            throws SQLException {

        String sql = "INSERT INTO users(username,email,password_hash,password_salt," +
                "recovery_hash,recovery_salt,created_at) VALUES(?,?,?,?,?,?,?)";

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

    public User authenticate(String username, String passwordHash)
            throws SQLException {

        String sql = "SELECT user_id, username, email FROM users " +
                "WHERE username = ? AND password_hash = ?";

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, username);
            statement.setString(2, passwordHash);

            try (ResultSet result = statement.executeQuery()) {
                if (result.next()) {
                    return new User(
                            result.getInt("user_id"),
                            result.getString("username"),
                            result.getString("email"));
                }
            }
        }
        return null;
    }

    public boolean resetPassword(String username, String email,
            String recoveryHash, String newHash, String newSalt)
            throws SQLException {

        String sql = "UPDATE users SET password_hash=?, password_salt=? " +
                "WHERE username=? AND email=? AND recovery_hash=?";

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, newHash);
            statement.setString(2, newSalt);
            statement.setString(3, username);
            statement.setString(4, email);
            statement.setString(5, recoveryHash);

            return statement.executeUpdate() == 1;
        }
    }

    public void saveOrder(Order order) throws SQLException {

        String sql = "INSERT INTO orders(order_id,user_id,username,stock_id,side,price_paise," +
                "original_quantity,remaining_quantity,status,created_at) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?)";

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

    public void updateOrder(Order order) throws SQLException {

        String sql = "UPDATE orders SET remaining_quantity=?, status=? WHERE order_id=?";

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, order.getRemainingQuantity());
            statement.setString(2, order.getStatus().name());
            statement.setString(3, order.getOrderId());
            statement.executeUpdate();
        }
    }

    public void saveTrade(Trade trade) throws SQLException {

        String sql = "INSERT INTO trades(trade_id,buy_order_id,sell_order_id,stock_id,symbol," +
                "price_paise,quantity,timestamp) VALUES(?,?,?,?,?,?,?,?)";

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

    public List<Order> loadOpenOrders() throws SQLException {

        List<Order> orders = new ArrayList<>();

        String sql = "SELECT * FROM orders WHERE remaining_quantity > 0 " +
                "AND status IN ('OPEN','PARTIALLY_FILLED') ORDER BY created_at";

        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {

            while (result.next()) {
                Order order = new Order(
                        result.getString("order_id"),
                        result.getInt("user_id"),
                        result.getString("username"),
                        result.getInt("stock_id"),
                        OrderSide.valueOf(result.getString("side")),
                        result.getLong("price_paise"),
                        result.getInt("original_quantity"),
                        result.getLong("created_at"));

                order.restore(
                        result.getInt("remaining_quantity"),
                        OrderStatus.valueOf(result.getString("status")));

                orders.add(order);
            }
        }
        return orders;
    }

    public List<Order> getUserOrders(int userId) throws SQLException {

        List<Order> orders = new ArrayList<>();

        String sql = "SELECT * FROM orders WHERE user_id=? ORDER BY created_at DESC";

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);

            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {

                    Order order = new Order(
                            result.getString("order_id"),
                            result.getInt("user_id"),
                            result.getString("username"),
                            result.getInt("stock_id"),
                            OrderSide.valueOf(result.getString("side")),
                            result.getLong("price_paise"),
                            result.getInt("original_quantity"),
                            result.getLong("created_at"));

                    order.restore(
                            result.getInt("remaining_quantity"),
                            OrderStatus.valueOf(result.getString("status")));

                    orders.add(order);
                }
            }
        }
        return orders;
    }

    public List<Trade> getTrades() throws SQLException {

        List<Trade> trades = new ArrayList<>();

        String sql = "SELECT * FROM trades ORDER BY timestamp DESC";

        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {

            while (result.next()) {
                trades.add(new Trade(
                        result.getString("trade_id"),
                        result.getString("buy_order_id"),
                        result.getString("sell_order_id"),
                        result.getInt("stock_id"),
                        result.getString("symbol"),
                        result.getLong("price_paise"),
                        result.getInt("quantity"),
                        result.getLong("timestamp")));
            }
        }
        return trades;
    }

    public List<Trade> getUserTrades(int userId) throws SQLException {

        List<Trade> trades = new ArrayList<>();

        String sql = "SELECT DISTINCT t.* FROM trades t " +
                "JOIN orders o ON (t.buy_order_id=o.order_id OR t.sell_order_id=o.order_id) " +
                "WHERE o.user_id=? ORDER BY t.timestamp DESC";

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);

            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    trades.add(new Trade(
                            result.getString("trade_id"),
                            result.getString("buy_order_id"),
                            result.getString("sell_order_id"),
                            result.getInt("stock_id"),
                            result.getString("symbol"),
                            result.getLong("price_paise"),
                            result.getInt("quantity"),
                            result.getLong("timestamp")));
                }
            }
        }
        return trades;
    }

    public boolean orderBelongsToUser(String orderId, int userId)
            throws SQLException {

        String sql = "SELECT order_id FROM orders WHERE order_id=? AND user_id=? " +
                "AND remaining_quantity > 0";

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, orderId);
            statement.setInt(2, userId);

            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    // Stock-related methods
    public List<Stock> getAllStocks() throws SQLException {
        List<Stock> stocks = new ArrayList<>();
        String sql = "SELECT stock_id, symbol, name, current_price_paise, min_price_paise, max_price_paise FROM stocks";
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                stocks.add(new Stock(
                        rs.getInt("stock_id"),
                        rs.getString("symbol"),
                        rs.getString("name"),
                        rs.getLong("current_price_paise"),
                        rs.getLong("min_price_paise"),
                        rs.getLong("max_price_paise")
                ));
            }
        }
        return stocks;
    }

    public Stock getStockById(int stockId) throws SQLException {
        String sql = "SELECT stock_id, symbol, name, current_price_paise, min_price_paise, max_price_paise FROM stocks WHERE stock_id=?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setInt(1, stockId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return new Stock(
                            rs.getInt("stock_id"),
                            rs.getString("symbol"),
                            rs.getString("name"),
                            rs.getLong("current_price_paise"),
                            rs.getLong("min_price_paise"),
                            rs.getLong("max_price_paise")
                    );
                }
            }
        }
        return null;
    }

    public Stock getStockBySymbol(String symbol) throws SQLException {
        String sql = "SELECT stock_id, symbol, name, current_price_paise, min_price_paise, max_price_paise FROM stocks WHERE symbol=?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, symbol);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return new Stock(
                            rs.getInt("stock_id"),
                            rs.getString("symbol"),
                            rs.getString("name"),
                            rs.getLong("current_price_paise"),
                            rs.getLong("min_price_paise"),
                            rs.getLong("max_price_paise")
                    );
                }
            }
        }
        return null;
    }

    public void updateStockPrice(int stockId, long newPricePaise) throws SQLException {
        String sql = "UPDATE stocks SET current_price_paise=?, min_price_paise=?, max_price_paise=? WHERE stock_id=?";
        long minPrice = Math.max(1, newPricePaise - 10000);
        long maxPrice = newPricePaise + 10000;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, newPricePaise);
            stmt.setLong(2, minPrice);
            stmt.setLong(3, maxPrice);
            stmt.setInt(4, stockId);
            stmt.executeUpdate();
        }
    }

    public void close() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }

    public void clearOrderBook() throws SQLException {
        String sql = "DELETE FROM orders WHERE remaining_quantity > 0 AND status IN ('OPEN','PARTIALLY_FILLED')";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        }
    }

    public void clearAllOrders() throws SQLException {
        String sql = "DELETE FROM orders";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        }
    }

    public void clearAllTrades() throws SQLException {
        String sql = "DELETE FROM trades";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        }
    }

    public void clearAllUsers() throws SQLException {
        String sql = "DELETE FROM users";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        }
    }

    public void clearAllData() throws SQLException {
        clearAllTrades();
        clearAllOrders();
        clearAllUsers();
    }
}
