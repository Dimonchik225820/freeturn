package dev.freeturn.client.util;

import androidx.annotation.NonNull;

import java.util.Locale;

/** Объёмы трафика: двоичные единицы (1 ГБ = 1024³), как в серверном CLI. */
public final class Sizes {
    public static final long KIB = 1L << 10;
    public static final long MIB = 1L << 20;
    public static final long GIB = 1L << 30;
    private static final long MAX_GIB = Long.MAX_VALUE / GIB;

    private Sizes() {
    }

    /** Гигабайты (допускаются дроби) в байты; пустая строка и ноль - «без лимита». */
    public static long gibToBytes(@NonNull String text) throws NumberFormatException {
        String s = text.trim().replace(',', '.');
        if (s.isEmpty()) {
            return 0;
        }
        double gib = Double.parseDouble(s);
        if (Double.isNaN(gib) || Double.isInfinite(gib) || gib < 0 || gib > MAX_GIB) {
            throw new NumberFormatException("out of range: " + text);
        }
        return Math.round(gib * GIB);
    }

    /** Байты в гигабайты для поля ввода: без хвостовых нулей ("50", "1.5"); 0 - пустая строка. */
    @NonNull
    public static String bytesToGibInput(long bytes) {
        if (bytes <= 0) {
            return "";
        }
        double gib = (double) bytes / GIB;
        String s = String.format(Locale.ROOT, "%.2f", gib);
        if (s.indexOf('.') >= 0) {
            s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return s;
    }

    /** Человекочитаемый размер: "512 Б" нельзя локализовать здесь, поэтому единицы передаёт вызывающий. */
    @NonNull
    public static String format(long bytes, @NonNull String[] units) {
        if (bytes < KIB) {
            return bytes + " " + units[0];
        }
        double value = bytes;
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        String pattern = value >= 100 ? "%.0f %s" : value >= 10 ? "%.1f %s" : "%.2f %s";
        return String.format(Locale.ROOT, pattern, value, units[unit]);
    }
}
