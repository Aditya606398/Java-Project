package matchbook.model;

public class Order {
    private final String orderId;
    private final int userId;
    private final String username;
    private final int stockId;
    private final OrderSide side;
    private final long pricePaise;
    private final int originalQuantity;
    private int remainingQuantity;
    private OrderStatus status;
    private final long createdAt;

    public Order(String orderId, int userId, String username, OrderSide side,
                 long pricePaise, int quantity, long createdAt) {
        this(orderId, userId, username, 1, side, pricePaise, quantity, createdAt);
    }

    public Order(String orderId, int userId, String username, int stockId,
                 OrderSide side, long pricePaise, int quantity, long createdAt) {
        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException("Order ID cannot be empty.");
        }
        if (userId <= 0 || stockId <= 0) {
            throw new IllegalArgumentException("User ID and stock ID must be positive.");
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username cannot be empty.");
        }
        if (side == null || pricePaise <= 0 || quantity <= 0 || createdAt < 0) {
            throw new IllegalArgumentException("Order side, price, quantity and timestamp must be valid.");
        }

        this.orderId = orderId;
        this.userId = userId;
        this.username = username;
        this.stockId = stockId;
        this.side = side;
        this.pricePaise = pricePaise;
        this.originalQuantity = quantity;
        this.remainingQuantity = quantity;
        this.status = OrderStatus.OPEN;
        this.createdAt = createdAt;
    }

    public String getOrderId() { return orderId; }
    public int getUserId() { return userId; }
    public String getUsername() { return username; }
    public int getStockId() { return stockId; }
    public OrderSide getSide() { return side; }
    public long getPricePaise() { return pricePaise; }
    public int getOriginalQuantity() { return originalQuantity; }
    public int getRemainingQuantity() { return remainingQuantity; }
    public OrderStatus getStatus() { return status; }
    public long getCreatedAt() { return createdAt; }

    public int getExecutedQuantity() {
        return originalQuantity - remainingQuantity;
    }

    public void execute(int quantity) {
        if (status == OrderStatus.CANCELLED || status == OrderStatus.FILLED
                || quantity <= 0 || quantity > remainingQuantity) {
            throw new IllegalArgumentException("Invalid execution quantity or order status.");
        }
        remainingQuantity = remainingQuantity - quantity;
        if (remainingQuantity == 0) {
            status = OrderStatus.FILLED;
        } else {
            status = OrderStatus.PARTIALLY_FILLED;
        }
    }

    /** Marks an open order as cancelled without treating its unfilled shares as executed. */
    public void cancel() {
        if (remainingQuantity <= 0) {
            throw new IllegalStateException("A fully filled order cannot be cancelled.");
        }
        status = OrderStatus.CANCELLED;
    }

    public void restore(int remaining, OrderStatus restoredStatus) {
        if (remaining < 0 || remaining > originalQuantity || restoredStatus == null) {
            throw new IllegalArgumentException("Invalid restored order state.");
        }
        if (restoredStatus == OrderStatus.FILLED && remaining != 0) {
            throw new IllegalArgumentException("A filled order must have zero remaining quantity.");
        }
        if (restoredStatus == OrderStatus.OPEN && remaining != originalQuantity) {
            throw new IllegalArgumentException("An open order must have its original quantity remaining.");
        }
        if (restoredStatus == OrderStatus.PARTIALLY_FILLED
                && (remaining == 0 || remaining == originalQuantity)) {
            throw new IllegalArgumentException("A partially filled order must have some quantity executed and some remaining.");
        }
        remainingQuantity = remaining;
        status = restoredStatus;
    }

    /** Returns an independent copy for safe display outside the order-book lock. */
    public Order copy() {
        Order copy = new Order(orderId, userId, username, stockId, side,
                pricePaise, originalQuantity, createdAt);
        copy.restore(remainingQuantity, status);
        return copy;
    }
}
