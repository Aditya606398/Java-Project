package matchbook.model;

import matchbook.util.MoneyUtils;

public class Stock {
    private final int stockId;
    private final String symbol;
    private final String name;
    private final long currentPricePaise;
    private final long minPricePaise;
    private final long maxPricePaise;

    public Stock(int stockId, String symbol, String name, long currentPricePaise) {
        this(stockId, symbol, name, currentPricePaise,
                Math.max(1, currentPricePaise - 10000), currentPricePaise + 10000);
    }

    public Stock(int stockId, String symbol, String name, long currentPricePaise, long minPricePaise, long maxPricePaise) {
        if (stockId <= 0 || symbol == null || symbol.isBlank()
                || name == null || name.isBlank() || currentPricePaise <= 0
                || minPricePaise <= 0 || maxPricePaise < minPricePaise
                || currentPricePaise < minPricePaise || currentPricePaise > maxPricePaise) {
            throw new IllegalArgumentException("Invalid stock details or price range.");
        }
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
        return MoneyUtils.formatRupees(minPricePaise) + " - "
                + MoneyUtils.formatRupees(maxPricePaise);
    }

    @Override
    public String toString() {
        return String.format("%s (%s) - Current: %s, Range: %s",
                name, symbol, MoneyUtils.formatRupees(currentPricePaise), getPriceRangeDisplay());
    }
}