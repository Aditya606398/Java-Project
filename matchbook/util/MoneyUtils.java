package matchbook.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Utility methods for exact rupee/paise conversion and consistent display. */
public final class MoneyUtils {
    private MoneyUtils() {
    }

    /** Converts a rupee amount with at most two decimal places into paise. */
    public static long parseRupeesToPaise(String amount) {
        if (amount == null || amount.isBlank()) {
            throw new IllegalArgumentException("Enter an amount in rupees.");
        }

        try {
            BigDecimal rupees = new BigDecimal(amount.trim());
            long paise = rupees.setScale(2, RoundingMode.UNNECESSARY)
                    .movePointRight(2)
                    .longValueExact();
            if (paise <= 0) {
                throw new IllegalArgumentException("Price must be greater than zero.");
            }
            return paise;
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Enter a valid amount with no more than two decimal places (example: 2450.00).",
                    exception);
        }
    }

    /** Formats integer paise as a rupee amount with grouping and two decimals. */
    public static String formatRupees(long paise) {
        return "₹" + format(paise, "#,##0.00");
    }

    /** Formats a plain decimal rupee value without grouping separators, suitable for CSV. */
    public static String formatPlainRupees(long paise) {
        return format(paise, "0.00");
    }

    private static String format(long paise, String pattern) {
        DecimalFormat formatter = new DecimalFormat(
                pattern, DecimalFormatSymbols.getInstance(Locale.US));
        formatter.setRoundingMode(RoundingMode.UNNECESSARY);
        return formatter.format(BigDecimal.valueOf(paise, 2));
    }
}
