package tg.configshop.services;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SubscriptionPricingTest {
    @Test
    void configuredBasePricesOverrideDefaultsAndStillUseTheAccountRate() {
        var environment = new MockEnvironment()
                .withProperty("BASE_PRICE_FOR_1_MONTH", "200")
                .withProperty("BASE_PRICE_FOR_3_MONTH", "500")
                .withProperty("BASE_PRICE_FOR_6_MONTH", "900")
                .withProperty("BASE_PRICE_FOR_12_MONTH", "1750");

        assertEquals(Map.of(30, 150L, 90, 375L, 180, 675L, 360, 1313L),
                prices(environment, new BigDecimal("0.75")));
    }

    @Test
    void missingSettingsUseTheNewModelDefaults() {
        assertEquals(Map.of(30, 179L, 90, 469L, 180, 919L, 360, 1729L),
                prices(new MockEnvironment(), BigDecimal.ONE));
    }

    private Map<Integer, Long> prices(MockEnvironment environment, BigDecimal rate) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(environment);
            context.register(SubscriptionPricing.class);
            context.refresh();
            return context.getBean(SubscriptionPricing.class).prices(rate);
        }
    }
}
