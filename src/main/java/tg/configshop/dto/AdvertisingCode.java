package tg.configshop.dto;

import java.util.UUID;

public record AdvertisingCode(UUID id, String code, String description, boolean enabled, long activations) {}
