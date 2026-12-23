package com.acuity.subscribemaster.support;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.URL;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Per-deployment branding ({@code app.branding.*}), bound and validated at startup. The one place a
 * buyer rebrands the product, so customer-facing text never hardcodes the product name. See {@code
 * design-docs/white_label_branding_and_multipart_email.md} for the fuller white-label scope.
 *
 * <p>Only {@code productName} is required. The support and license values are optional, and feed
 * the OpenAPI spec's {@code info.contact} and {@code info.license} ({@code OpenApiConfig}, #195):
 *
 * <ul>
 *   <li>{@code supportEmail} and {@code supportUrl} become the contact's email and URL, under
 *       {@code productName} as the contact name. The contact is left out when both are unset.
 *   <li>{@code licenseName} and {@code licenseUrl} become the license. It is left out when {@code
 *       licenseName} is unset, since OpenAPI requires a license to have a name.
 * </ul>
 *
 * <p>{@code application.yaml} sets this repository's own values (its GitHub issues page and its MIT
 * {@code LICENSE}) and no support email, since none is staffed; a buyer overrides them with theirs.
 * A value that is set must be well formed: an email address, or a URL.
 *
 * @param productName the product's display name, shown to customers and as the API contact name
 * @param supportEmail where API users can write for support; optional
 * @param supportUrl a support page for API users; optional
 * @param licenseName the API's license, for example {@code MIT}; optional
 * @param licenseUrl the license text; optional
 */
@Validated
@ConfigurationProperties(prefix = "app.branding")
public record BrandingProperties(
    @NotBlank String productName,
    @Email String supportEmail,
    @URL String supportUrl,
    String licenseName,
    @URL String licenseUrl) {}
