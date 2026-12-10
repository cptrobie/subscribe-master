package com.acuity.subscribemaster.subscribe.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * A catalog provider as staff see it, active or deactivated.
 *
 * @param id the provider's id
 * @param name the provider's name, unique among active providers
 * @param category free-text grouping, or {@code null}
 * @param logoUrl URL of the provider's logo, or {@code null}
 * @param websiteUrl URL of the provider's website, or {@code null}
 * @param deactivatedAt when the provider was deactivated, or {@code null} while it is active
 * @param createdAt when the provider was created
 * @param updatedAt when the provider was last changed
 */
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
