package tg.configshop.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class PriceUtil {
    private PriceUtil() { }

    public static long applyRate(long price, BigDecimal rate) {
        return BigDecimal.valueOf(price).multiply(rate).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }
}
