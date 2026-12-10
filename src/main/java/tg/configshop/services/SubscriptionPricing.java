package tg.configshop.services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tg.configshop.exceptions.subscription.SubscriptionNotFoundException;
import tg.configshop.util.PriceUtil;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
public class SubscriptionPricing {
    static final List<Integer> PERIODS = List.of(30, 90, 180, 360);

    private final long priceForOneMonth;
    private final long priceForThreeMonths;
    private final long priceForSixMonths;
    private final long priceForTwelveMonths;

    public SubscriptionPricing(@Value("${BASE_PRICE_FOR_1_MONTH:179}") long priceForOneMonth,
                               @Value("${BASE_PRICE_FOR_3_MONTH:469}") long priceForThreeMonths,
                               @Value("${BASE_PRICE_FOR_6_MONTH:919}") long priceForSixMonths,
                               @Value("${BASE_PRICE_FOR_12_MONTH:1729}") long priceForTwelveMonths) {
        this.priceForOneMonth = priceForOneMonth;
        this.priceForThreeMonths = priceForThreeMonths;
        this.priceForSixMonths = priceForSixMonths;
        this.priceForTwelveMonths = priceForTwelveMonths;
    }

    public long price(int days, BigDecimal rate) {
        long base = switch (days) {
            case 30 -> priceForOneMonth;
            case 90 -> priceForThreeMonths;
            case 180 -> priceForSixMonths;
            case 360 -> priceForTwelveMonths;
            default -> throw new SubscriptionNotFoundException();
        };
        return PriceUtil.applyRate(base, rate);
    }

    public Map<Integer, Long> prices(BigDecimal rate) {
        return PERIODS.stream().collect(Collectors.toUnmodifiableMap(days -> days, days -> price(days, rate)));
    }
}
