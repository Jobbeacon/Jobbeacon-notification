package com.jobbeacon.notification.delivery.email;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * Salary text as the frontend shows it ({@code formatSalaryRange} in Jobbeacon-fe): VND in "triệu" with at most one
 * decimal, other currencies in full with their code, "Thỏa thuận" when neither bound is known.
 */
public final class SalaryFormatter {

    static final String NEGOTIABLE = "Thỏa thuận";
    private static final long MILLION = 1_000_000L;
    private static final String VND = "VND";

    private SalaryFormatter() {
    }

    public static String format(Long minSalary, Long maxSalary, String currency) {
        Long min = positive(minSalary);
        Long max = positive(maxSalary);
        if (min == null && max == null) {
            return NEGOTIABLE;
        }
        String code = currency == null || currency.isBlank() ? VND : currency.trim().toUpperCase(Locale.ROOT);
        // Hourly or daily pay is below a million: "0 triệu" would be wrong, so such amounts are shown in full đồng.
        boolean inMillions = VND.equals(code) && (min == null || min >= MILLION) && (max == null || max >= MILLION);
        String unit = !VND.equals(code) ? code : inMillions ? "triệu" : "đ";
        String minText = min == null ? null : amount(min, code, inMillions);
        String maxText = max == null ? null : amount(max, code, inMillions);

        if (minText != null && maxText != null) {
            return minText.equals(maxText) ? minText + " " + unit : minText + " - " + maxText + " " + unit;
        }
        return minText != null ? "Từ " + minText + " " + unit : "Đến " + maxText + " " + unit;
    }

    private static String amount(long value, String code, boolean inMillions) {
        if (inMillions) {
            return BigDecimal.valueOf(value)
                .divide(BigDecimal.valueOf(MILLION), 1, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
        }
        return NumberFormat.getIntegerInstance(VND.equals(code) ? Locale.of("vi", "VN") : Locale.US).format(value);
    }

    private static Long positive(Long value) {
        return value != null && value > 0 ? value : null;
    }
}
