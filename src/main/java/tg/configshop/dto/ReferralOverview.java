package tg.configshop.dto;

import java.util.List;

public record ReferralOverview(List<Level> levels, List<Code> codes, long availableAmount) {
    public record Level(int level, long count, long earned, int percentage) {}
    public record Code(String code, long activations) {}
}
