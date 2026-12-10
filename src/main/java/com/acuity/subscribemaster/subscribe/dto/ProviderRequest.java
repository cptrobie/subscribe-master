package com.acuity.subscribemaster.subscribe.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

/**
 * Body of a provider create or update. Update is a full replace: an optional field sent as {@code
 * null} (or left out) clears it. The service strips the name and stores blank optional fields as
 * {@code null}.
 *
 * @param name required; must not match another active provider's name
 * @param category optional free-text grouping, such as {@code streaming_video}
 * @param logoUrl optional URL of the provider's logo
 * @param websiteUrl optional URL of the provider's website
 */
@Schema(name = "ProviderRequest")
public record ProviderRequest(
    @NotBlank @Size(max = 100) String name,
    @Size(max = 50) String category,
    @URL @Size(max = 2048) String logoUrl,
    @URL @Size(max = 2048) String websiteUrl) {}
