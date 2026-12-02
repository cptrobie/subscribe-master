package com.acuity.subscribemaster.subscribe.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(name = "ProviderResponse")
public record ProviderResponse(
    UUID id,
    String name,
    String category,
    String logoUrl,
    String websiteUrl,
    Instant deactivatedAt,
    Instant createdAt,
    Instant updatedAt) {}
