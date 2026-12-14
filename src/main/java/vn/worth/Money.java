package vn.worth;

import java.math.*;

final class Money {
    static long cents(String raw) {
        long n = new BigDecimal(raw).movePointRight(2).longValueExact();
        if (n < 0 || n > 4_000_000_000_000_000L / (54 * 127)) throw new IllegalArgumentException(raw);
        return n;
    }
    static String format(long cents) {
        int tier = 0;
        for (long n = cents; n >= 100000 && tier < 4; n /= 1000) tier++;
        return BigDecimal.valueOf(cents, 2 + 3 * tier).setScale(2, RoundingMode.DOWN).stripTrailingZeros().toPlainString()
                + (tier == 0 ? "" : "KMBT".substring(tier - 1, tier));
    }
}
