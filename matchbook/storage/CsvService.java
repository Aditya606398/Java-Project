package matchbook.storage;

import matchbook.model.OrderSide;
import matchbook.model.Trade;
import matchbook.util.MoneyUtils;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Handles the user-facing CSV import/export format, where prices are rupees. */
public class CsvService {
    private static final String ORDER_HEADER = "side,priceRupees,quantity";
    private static final String TRADE_HEADER =
            "tradeId,buyOrderId,sellOrderId,symbol,stockId,priceRupees,quantity,timestamp";

    public void exportTrades(List<Trade> trades, Path file) throws IOException {
        if (trades == null) {
            throw new IllegalArgumentException("Trade list cannot be null.");
        }
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }

        try (BufferedWriter writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            writer.write(TRADE_HEADER);
            writer.newLine();
            for (Trade trade : trades) {
                writer.write(csv(trade.getTradeId()) + ","
                        + csv(trade.getBuyOrderId()) + ","
                        + csv(trade.getSellOrderId()) + ","
                        + csv(trade.getSymbol()) + ","
                        + trade.getStockId() + ","
                        + MoneyUtils.formatPlainRupees(trade.getPricePaise()) + ","
                        + trade.getQuantity() + ","
                        + trade.getTimestamp());
                writer.newLine();
            }
        }
    }

    /** Validates the complete input file before submitting any of its orders. */
    public int importOrders(Path file, OrderImporter importer) throws IOException {
        if (importer == null) {
            throw new IllegalArgumentException("Order importer cannot be null.");
        }

        List<ImportedOrder> validatedOrders = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            if (header == null) {
                throw new IOException("Order CSV is empty.");
            }
            if (!ORDER_HEADER.equalsIgnoreCase(header.trim())) {
                throw new IOException("Invalid order CSV header. Expected: " + ORDER_HEADER);
            }

            String line;
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) {
                    continue;
                }
                String[] values = line.split(",", -1);
                if (values.length != 3) {
                    throw new IOException("Invalid CSV structure at line " + lineNumber
                            + ". Expected side, priceRupees, quantity.");
                }
                try {
                    OrderSide side = OrderSide.valueOf(values[0].trim().toUpperCase());
                    long pricePaise = MoneyUtils.parseRupeesToPaise(values[1]);
                    int quantity = Integer.parseInt(values[2].trim());
                    if (quantity <= 0) {
                        throw new IllegalArgumentException("Quantity must be greater than zero.");
                    }
                    validatedOrders.add(new ImportedOrder(side, pricePaise, quantity));
                } catch (IllegalArgumentException exception) {
                    throw new IOException("Invalid order data at line " + lineNumber
                            + ": " + exception.getMessage(), exception);
                }
            }
        }

        int imported = 0;
        for (ImportedOrder order : validatedOrders) {
            try {
                importer.submit(order.side(), order.pricePaise(), order.quantity());
                imported++;
            } catch (Exception exception) {
                throw new IOException("Order submission failed after " + imported
                        + " successful row(s): " + exception.getMessage(), exception);
            }
        }
        return imported;
    }

    private static String csv(String value) {
        if (value == null) {
            throw new IllegalArgumentException("CSV value cannot be null.");
        }
        if (value.contains(",") || value.contains("\"")
                || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private record ImportedOrder(OrderSide side, long pricePaise, int quantity) {
    }

    @FunctionalInterface
    public interface OrderImporter {
        void submit(OrderSide side, long pricePaise, int quantity) throws Exception;
    }
}
