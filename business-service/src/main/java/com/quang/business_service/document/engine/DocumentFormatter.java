package com.quang.business_service.document.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

// Tiện ích định dạng dữ liệu chuẩn hợp đồng ngân hàng/bảo hiểm Việt Nam (ngày, tiền VNĐ, số tiền bằng chữ, phần trăm)
public final class DocumentFormatter {

    private static final DateTimeFormatter VN_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String[] DIGITS = {"không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"};
    private static final String[] UNITS = {"", "nghìn", "triệu", "tỷ", "nghìn tỷ", "triệu tỷ"};

    private DocumentFormatter() {
    }

    public static String formatDate(LocalDate date) {
        return date == null ? "" : date.format(VN_DATE);
    }

    public static String formatDate(LocalDate date, String pattern) {
        if (date == null) return "";
        if (pattern == null || pattern.isBlank()) return date.format(VN_DATE);
        return date.format(DateTimeFormatter.ofPattern(pattern));
    }

    public static String formatNumber(BigDecimal value) {
        if (value == null) return "";
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.forLanguageTag("vi-VN"));
        symbols.setGroupingSeparator('.');
        symbols.setDecimalSeparator(',');
        return new DecimalFormat("#,##0.##", symbols).format(value);
    }

    public static String formatVnd(BigDecimal amount) {
        if (amount == null) return "";
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.forLanguageTag("vi-VN"));
        symbols.setGroupingSeparator('.');
        symbols.setDecimalSeparator(',');
        return new DecimalFormat("#,##0", symbols).format(amount.setScale(0, RoundingMode.HALF_UP)) + " VNĐ";
    }

    public static String formatPercent(BigDecimal rate) {
        if (rate == null) return "";
        return rate.stripTrailingZeros().toPlainString() + "%";
    }

    public static String amountToVietnameseWords(BigDecimal amount) {
        if (amount == null) return "";
        long value = amount.setScale(0, RoundingMode.HALF_UP).longValue();
        if (value == 0) return "Không đồng";
        boolean negative = value < 0;
        value = Math.abs(value);

        StringBuilder result = new StringBuilder();
        int unitIdx = 0;
        while (value > 0 && unitIdx < UNITS.length) {
            int group = (int) (value % 1000);
            value /= 1000;
            if (group > 0) {
                String groupText = readThreeDigits(group, value > 0);
                String unit = UNITS[unitIdx];
                String chunk = unit.isEmpty() ? groupText : groupText + " " + unit;
                if (!result.isEmpty()) result.insert(0, " ");
                result.insert(0, chunk);
            }
            unitIdx++;
        }
        String text = result.toString().trim();
        if (negative) text = "âm " + text;
        return Character.toUpperCase(text.charAt(0)) + text.substring(1) + " đồng";
    }

    private static String readThreeDigits(int number, boolean showZeroHundred) {
        int hundreds = number / 100;
        int tens = (number % 100) / 10;
        int ones = number % 10;
        StringBuilder sb = new StringBuilder();

        if (hundreds > 0 || showZeroHundred) {
            sb.append(DIGITS[hundreds]).append(" trăm");
        }
        if (tens > 1) {
            if (!sb.isEmpty()) sb.append(" ");
            sb.append(DIGITS[tens]).append(" mươi");
            if (ones == 1) sb.append(" mốt");
            else if (ones == 4) sb.append(" tư");
            else if (ones == 5) sb.append(" lăm");
            else if (ones > 0) sb.append(" ").append(DIGITS[ones]);
        } else if (tens == 1) {
            if (!sb.isEmpty()) sb.append(" ");
            sb.append("mười");
            if (ones == 5) sb.append(" lăm");
            else if (ones > 0) sb.append(" ").append(DIGITS[ones]);
        } else if (ones > 0) {
            if (!sb.isEmpty()) sb.append(" lẻ ");
            sb.append(DIGITS[ones]);
        }
        return sb.toString();
    }
}
