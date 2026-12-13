package matchbook.model;

public class Trade {
    private final String tradeId;
    private final String buyOrderId;
    private final String sellOrderId;
    private final int stockId;
    private final String symbol;
    private final long pricePaise;
    private final int quantity;
    private final long timestamp;

    public Trade(String tradeId, String buyOrderId, String sellOrderId,
                 String symbol, long pricePaise, int quantity, long timestamp) {
        this(tradeId, buyOrderId, sellOrderId, 1, symbol, pricePaise, quantity, timestamp);
    }

    public Trade(String tradeId, String buyOrderId, String sellOrderId,
                 int stockId, String symbol, long pricePaise, int quantity, long timestamp) {
        if (tradeId == null || tradeId.isBlank()
                || buyOrderId == null || buyOrderId.isBlank()
                || sellOrderId == null || sellOrderId.isBlank()
                || stockId <= 0 || symbol == null || symbol.isBlank()
                || pricePaise <= 0 || quantity <= 0 || timestamp < 0) {
            throw new IllegalArgumentException("Invalid trade details.");
        }
        this.tradeId = tradeId;
        this.buyOrderId = buyOrderId;
        this.sellOrderId = sellOrderId;
        this.stockId = stockId;
        this.symbol = symbol;
        this.pricePaise = pricePaise;
        this.quantity = quantity;
        this.timestamp = timestamp;
    }

    public String getTradeId() { return tradeId; }
    public String getBuyOrderId() { return buyOrderId; }
    public String getSellOrderId() { return sellOrderId; }
    public int getStockId() { return stockId; }
    public String getSymbol() { return symbol; }
    public long getPricePaise() { return pricePaise; }
    public int getQuantity() { return quantity; }
    public long getTimestamp() { return timestamp; }
}
