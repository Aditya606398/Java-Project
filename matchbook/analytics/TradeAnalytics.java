package matchbook.analytics;

import matchbook.model.Trade;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Calculates statistics from completed trades.
 * Trade prices are stored in paise (100 paise = 1 rupee).
 */
public final class TradeAnalytics {

    private static final int REPORT_SCALE = 4;

    private TradeAnalytics() {
    }

    public static TradeAnalyticsReport generateReport(Collection<Trade> trades) {
        Objects.requireNonNull(trades, "trades cannot be null");

        List<Trade> snapshot = new ArrayList<>(trades);

        if (snapshot.isEmpty()) {
            return new TradeAnalyticsReport(
                    0, 0, BigDecimal.ZERO.setScale(2),
                    Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Map.of());
        }

        long totalQuantity = 0;
        long highestPrice = Long.MIN_VALUE;
        long lowestPrice = Long.MAX_VALUE;
        BigDecimal totalValue = BigDecimal.ZERO;
        BigDecimal sumOfPrices = BigDecimal.ZERO;

        Map<Long, Long> quantityByPrice = new TreeMap<>();

        for (Trade trade : snapshot) {
            long price = trade.getPricePaise();
            int quantity = trade.getQuantity();

            totalQuantity = Math.addExact(totalQuantity, quantity);

            if (price > highestPrice) {
                highestPrice = price;
            }

            if (price < lowestPrice) {
                lowestPrice = price;
            }

            BigDecimal tradeValue = BigDecimal.valueOf(price)
                    .multiply(BigDecimal.valueOf(quantity))
                    .movePointLeft(2);

            totalValue = totalValue.add(tradeValue);
            sumOfPrices = sumOfPrices.add(BigDecimal.valueOf(price));

            long oldQuantity = quantityByPrice.getOrDefault(price, 0L);
            quantityByPrice.put(price, Math.addExact(oldQuantity, quantity));
        }

        totalValue = totalValue.setScale(2, RoundingMode.UNNECESSARY);

        long tradeCount = snapshot.size();

        BigDecimal averagePrice = sumOfPrices.movePointLeft(2)
                .divide(BigDecimal.valueOf(tradeCount),
                        REPORT_SCALE, RoundingMode.HALF_UP);

        BigDecimal vwap = totalValue.divide(BigDecimal.valueOf(totalQuantity),
                REPORT_SCALE, RoundingMode.HALF_UP);

        return new TradeAnalyticsReport(
                tradeCount,
                totalQuantity,
                totalValue,
                Optional.of(averagePrice),
                Optional.of(vwap),
                Optional.of(BigDecimal.valueOf(highestPrice, 2)),
                Optional.of(BigDecimal.valueOf(lowestPrice, 2)),
                quantityByPrice);
    }

    public static List<Trade> findTradesAtOrAbovePrice(
            Collection<Trade> trades, long minimumPricePaise) {

        Objects.requireNonNull(trades, "trades cannot be null");

        if (minimumPricePaise < 0) {
            throw new IllegalArgumentException("Minimum price cannot be negative");
        }

        List<Trade> result = new ArrayList<>();

        for (Trade trade : trades) {
            if (trade.getPricePaise() >= minimumPricePaise) {
                result.add(trade);
            }
        }

        result.sort(Comparator.comparingLong(Trade::getTimestamp));
        return List.copyOf(result);
    }

    public static List<Trade> getRecentTrades(Collection<Trade> trades, int count) {
        Objects.requireNonNull(trades, "trades cannot be null");

        if (count < 0) {
            throw new IllegalArgumentException("Trade count cannot be negative");
        }

        List<Trade> result = new ArrayList<>(trades);
        result.sort(Comparator.comparingLong(Trade::getTimestamp).reversed());

        if (result.size() > count) {
            return List.copyOf(result.subList(0, count));
        }

        return List.copyOf(result);
    }

    public static List<Trade> getTradesPage(
            Collection<Trade> trades, int pageNumber, int pageSize) {

        Objects.requireNonNull(trades, "trades cannot be null");

        if (pageNumber < 0) {
            throw new IllegalArgumentException("Page number cannot be negative");
        }

        if (pageSize <= 0) {
            throw new IllegalArgumentException("Page size must be positive");
        }

        List<Trade> result = new ArrayList<>(trades);
        result.sort(Comparator.comparingLong(Trade::getTimestamp));

        long start = (long) pageNumber * pageSize;

        if (start >= result.size()) {
            return List.of();
        }

        int end = (int) Math.min(start + pageSize, result.size());
        return List.copyOf(result.subList((int) start, end));
    }
}
