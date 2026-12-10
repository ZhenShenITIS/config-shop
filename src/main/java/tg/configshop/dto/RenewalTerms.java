package tg.configshop.dto;

import java.time.Instant;

public record RenewalTerms(int days, long price, Instant currentExpiresAt) {}
