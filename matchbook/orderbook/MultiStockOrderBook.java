package matchbook.orderbook;

import matchbook.model.Order;
import matchbook.model.OrderSide;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MultiStockOrderBook {
    private final Map<Integer, OrderBook> orderBooks;

    public MultiStockOrderBook() {
        this.orderBooks = new HashMap<>();
    }

    public OrderBook getOrderBook(int stockId) {
        return orderBooks.computeIfAbsent(stockId, k -> new OrderBook());
    }

    public void add(Order order) {
        getOrderBook(order.getStockId()).add(order);
    }

    public Order getBestOppositeOrder(Order incoming) {
        OrderBook book = orderBooks.get(incoming.getStockId());
        if (book == null) {
            return null;
        }
        return book.getBestOppositeOrder(incoming);
    }

    public void removeIfFinished(Order order) {
        OrderBook book = orderBooks.get(order.getStockId());
        if (book != null) {
            book.removeIfFinished(order);
        }
    }

    public boolean cancel(int stockId, String orderId, int userId) {
        OrderBook book = orderBooks.get(stockId);
        if (book == null) {
            return false;
        }
        return book.cancel(orderId, userId);
    }

    public List<Order> getAllOrders(int stockId) {
        OrderBook book = orderBooks.get(stockId);
        if (book == null) {
            return new ArrayList<>();
        }
        return book.getAllOrders();
    }

    public List<Order> getAllOrders() {
        List<Order> result = new ArrayList<>();
        for (OrderBook book : orderBooks.values()) {
            result.addAll(book.getAllOrders());
        }
        return result;
    }

    public void clear(int stockId) {
        OrderBook book = orderBooks.get(stockId);
        if (book != null) {
            book.clear();
        }
    }

    public void clear() {
        for (OrderBook book : orderBooks.values()) {
            book.clear();
        }
    }

    public boolean hasStock(int stockId) {
        return orderBooks.containsKey(stockId);
    }
}