package matchbook.persistence;

import matchbook.model.Trade;

/**
 * Maps the integrated project's Trade model to CSV.
 * Prices remain integer paise; symbol, stockId, and timestamp are retained.
 */
public final class TradeCsvMapper implements CsvMapper<Trade> {
    public static final String CSV_HEADER =
            "tradeId,buyOrderId,sellOrderId,symbol,stockId,pricePaise,quantity,timestamp";

    @Override
    public String header() {
        return CSV_HEADER;
    }

    @Override
    public String toCsvRow(Trade trade) {
        if (trade == null) {
            throw new IllegalArgumentException("Trade cannot be null");
        }
        return csv(trade.getTradeId()) + ","
                + csv(trade.getBuyOrderId()) + ","
                + csv(trade.getSellOrderId()) + ","
                + csv(trade.getSymbol()) + ","
                + trade.getStockId() + ","
                + trade.getPricePaise() + ","
                + trade.getQuantity() + ","
                + trade.getTimestamp();
    }

    @Override
    public Trade fromCsvRow(String row) {
        if (row == null || row.isBlank()) {
            throw new IllegalArgumentException("CSV row cannot be empty");
        }
        String[] v = parse(row);
        // Support both old format (7 columns) and new format (8 columns with stockId)
        if (v.length != 7 && v.length != 8) {
            throw new IllegalArgumentException("Expected 7 or 8 columns but found " + v.length);
        }
        try {
            long pricePaise = Long.parseLong(v[v.length - 3].trim());
            int quantity = Integer.parseInt(v[v.length - 2].trim());
            long timestamp = Long.parseLong(v[v.length - 1].trim());
            if (v[0].isBlank() || v[1].isBlank() || v[2].isBlank() || v[3].isBlank()
                    || pricePaise <= 0 || quantity <= 0 || timestamp < 0) {
                throw new IllegalArgumentException("Trade CSV values are outside valid ranges");
            }
            int stockId = 1; // Default to RELIANCE for backward compatibility
            if (v.length == 8) {
                stockId = Integer.parseInt(v[4].trim());
            }
            if (stockId <= 0) {
                throw new IllegalArgumentException("Stock ID must be positive");
            }
            return new Trade(v[0], v[1], v[2], stockId, v[3], pricePaise, quantity, timestamp);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid numeric value in trade CSV row", ex);
        }
    }

    private static String csv(String value) {
        if (value == null) throw new IllegalArgumentException("CSV value cannot be null");
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private static String[] parse(String row) {
        java.util.List<String> values = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        boolean quoteClosed = false;

        for (int i = 0; i < row.length(); i++) {
            char character = row.charAt(i);
            if (quoted) {
                if (character == '"' && i + 1 < row.length() && row.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else if (character == '"') {
                    quoted = false;
                    quoteClosed = true;
                } else {
                    current.append(character);
                }
                continue;
            }

            if (quoteClosed) {
                if (character != ',') {
                    throw new IllegalArgumentException("Unexpected text after a quoted CSV field");
                }
                values.add(current.toString());
                current.setLength(0);
                quoteClosed = false;
            } else if (character == '"') {
                if (current.length() != 0) {
                    throw new IllegalArgumentException("Unexpected quote in CSV row");
                }
                quoted = true;
            } else if (character == ',') {
                values.add(current.toString());
                current.setLength(0);
            } else {
                current.append(character);
            }
        }

        if (quoted) {
            throw new IllegalArgumentException("Unclosed quoted CSV field");
        }
        values.add(current.toString());
        return values.toArray(String[]::new);
    }
}
