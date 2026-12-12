package matchbook.model;

public class Stock {
    private final int stockId;
    private final String symbol;
    private final String name;
    private final long currentPricePaise;
    private final long minPricePaise;
    private final long maxPricePaise;

    public Stock(int stockId, String symbol, String name, long currentPricePaise) {
        this.stockId = stockId;
        this.symbol = symbol;
        this.name = name;
        this.currentPricePaise = currentPricePaise;
        // Allow orders within ±100 INR = ±10000 paise
        this.minPricePaise = Math.max(1, currentPricePaise - 10000);
        this.maxPricePaise = currentPricePaise + 10000;
    }

    public Stock(int stockId, String symbol, String name, long currentPricePaise, long minPricePaise, long maxPricePaise) {
        this.stockId = stockId;
        this.symbol = symbol;
        this.name = name;
        this.currentPricePaise = currentPricePaise;
        this.minPricePaise = minPricePaise;
        this.maxPricePaise = maxPricePaise;
    }

    public int getStockId() { return stockId; }
    public String getSymbol() { return symbol; }
    public String getName() { return name; }
    public long getCurrentPricePaise() { return currentPricePaise; }
    public long getMinPricePaise() { return minPricePaise; }
    public long getMaxPricePaise() { return maxPricePaise; }

    public boolean isPriceValid(long pricePaise) {
        return pricePaise >= minPricePaise && pricePaise <= maxPricePaise;
    }

    public String getPriceRangeDisplay() {
        return String.format("₹%.2f - ₹%.2f", minPricePaise / 100.0, maxPricePaise / 100.0);
    }

    @Override
    public String toString() {
        return String.format("%s (%s) - Current: ₹%.2f, Range: %s",
                name, symbol, currentPricePaise / 100.0, getPriceRangeDisplay());
    }
}