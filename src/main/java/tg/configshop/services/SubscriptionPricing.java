package tg.configshop.services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tg.configshop.exceptions.subscription.SubscriptionNotFoundException;
import tg.configshop.model.Subscription;
import tg.configshop.util.PriceUtil;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
public class SubscriptionPricing {
    static final List<Integer> PERIODS = List.of(30, 90, 180, 360);

    @Value("${MIN_DEVICE_COUNT}")
    private int MIN_DEVICE_COUNT;

    @Value("${MAX_DEVICE_COUNT}")
    private int MAX_DEVICE_COUNT;

    @Value("${BASE_PRICE_FOR_1_MONTH}")
    private int BASE_PRICE_FOR_1_MONTH;

    @Value("${BASE_PRICE_FOR_3_MONTH}")
    private int BASE_PRICE_FOR_3_MONTH;

    @Value("${BASE_PRICE_FOR_6_MONTH}")
    private int BASE_PRICE_FOR_6_MONTH;

    @Value("${BASE_PRICE_FOR_12_MONTH}")
    private int BASE_PRICE_FOR_12_MONTH;

    @Value("${EXTRA_PER_DEVICE_1_MONTH}")
    private int EXTRA_PER_DEVICE_1_MONTH;

    @Value("${EXTRA_PER_DEVICE_3_MONTH}")
    private int EXTRA_PER_DEVICE_3_MONTH;

    @Value("${EXTRA_PER_DEVICE_6_MONTH}")
    private int EXTRA_PER_DEVICE_6_MONTH;

    @Value("${EXTRA_PER_DEVICE_12_MONTH}")
    private int EXTRA_PER_DEVICE_12_MONTH;

    @Value("${TRAFFIC_LIMIT_PER_DEVICE}")
    private int TRAFFIC_LIMIT_PER_DEVICE;

    public Subscription getSubscriptionByDaysAndDevices(int days, int devices, BigDecimal rate) {
        if (devices < getMinDeviceCount() || devices > getMaxDeviceCount()) throw new SubscriptionNotFoundException();
        long cost = getBaseSubscriptionCostByDays(days)
                + (long) Math.max(0, devices - getMinDeviceCount()) * getExtraPricePerDeviceByDays(days);
        return Subscription.builder().durationDays(days).deviceCount(devices).cost(PriceUtil.applyRate(cost, rate))
                .trafficLimitGb(devices * getTrafficLimitPerDevice())
                .name("Подписка на " + days + " дней и " + devices + " устройств").build();
    }

    public Map<Integer, Long> getBaseSubscriptionPrices(BigDecimal rate) {
        return PERIODS.stream().collect(Collectors.toUnmodifiableMap(days -> days,
                days -> PriceUtil.applyRate(getBaseSubscriptionCostByDays(days), rate)));
    }

    public int getBaseSubscriptionCostByDays(int days) {
        return switch (days) {
            case 30 -> BASE_PRICE_FOR_1_MONTH;
            case 90 -> BASE_PRICE_FOR_3_MONTH;
            case 180 -> BASE_PRICE_FOR_6_MONTH;
            case 360 -> BASE_PRICE_FOR_12_MONTH;
            default -> throw new SubscriptionNotFoundException(
                    "Базовая стоимость для периода в " + days + " дней не найдена в конфигурации."
            );
        };
    }

    boolean supportsDevices(int devices) {
        return devices > 0 && devices >= getMinDeviceCount() && devices <= getMaxDeviceCount();
    }

    public int getMinDeviceCount() {
        return MIN_DEVICE_COUNT;
    }

    public int getMaxDeviceCount() {
        return MAX_DEVICE_COUNT;
    }

    public int getExtraPricePerDeviceByDays(int days) {
        return switch (days) {
            case 30 -> EXTRA_PER_DEVICE_1_MONTH;
            case 90 -> EXTRA_PER_DEVICE_3_MONTH;
            case 180 -> EXTRA_PER_DEVICE_6_MONTH;
            case 360 -> EXTRA_PER_DEVICE_12_MONTH;
            default -> throw new SubscriptionNotFoundException(
                    "Стоимость доп. устройства для периода в " + days + " дней не найдена в конфигурации."
            );
        };
    }

    public int getTrafficLimitPerDevice() {
        return TRAFFIC_LIMIT_PER_DEVICE;
    }
}
