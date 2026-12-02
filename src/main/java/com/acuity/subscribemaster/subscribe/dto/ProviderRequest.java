package com.acuity.subscribemaster.subscribe.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

@Schema(name = "ProviderRequest")
public record ProviderRequest(
    @NotBlank @Size(max = 100) String name,
    @Size(max = 50) String category,
    @URL @Size(max = 2048) String logoUrl,
    @URL @Size(max = 2048) String websiteUrl) {}
