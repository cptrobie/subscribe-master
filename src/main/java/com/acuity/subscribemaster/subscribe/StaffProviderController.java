package com.acuity.subscribemaster.subscribe;

import com.acuity.subscribemaster.error.ApiError;
import com.acuity.subscribemaster.subscribe.dto.ProviderRequest;
import com.acuity.subscribemaster.subscribe.dto.ProviderResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Staff endpoints for the subscription provider catalog (FR-35). The first production endpoints to
 * use FR-06's staff permissions: each one requires its own permission ({@code view_providers},
 * {@code create_providers}, {@code update_providers}, {@code deactivate_providers}), all granted to
 * {@code admin} in V14.
 *
 * <p>The controller stays thin. The audit actor is the token's subject (the staff user's id) and
 * the audit IP is the request's remote address; the catalog rules live in {@link
 * ProviderCatalogService}. Each endpoint's responses are documented by its OpenAPI annotations.
 */
@RestController
@RequestMapping("/api/v1/staff/providers")
@Tag(
    name = "Provider Catalog",
    description =
        "Staff management of the subscription provider catalog: list, create, update and"
            + " deactivate providers. Every change is audited.")
@SecurityRequirement(name = "bearerAuth")
public class StaffProviderController {
  private final ProviderCatalogService providerCatalogService;

  public StaffProviderController(ProviderCatalogService providerCatalogService) {
    this.providerCatalogService = providerCatalogService;
  }

  /** Lists every provider, including deactivated ones. */
  @Operation(
      summary = "List all catalog providers",
      description =
          "Returns every provider in the catalog, including deactivated ones (their"
              + " `deactivatedAt` is set).\n\nRequires the `view_providers` permission.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Providers returned (an empty list if the catalog is empty)",
        content =
            @Content(
                array = @ArraySchema(schema = @Schema(implementation = ProviderResponse.class)))),
    @ApiResponse(
        responseCode = "401",
        description = "Missing or invalid staff token",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "403",
        description = "Staff user lacks the `view_providers` permission",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
  })
  @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
  @PreAuthorize("hasAuthority('view_providers')")
  public ResponseEntity<List<ProviderResponse>> list() {
    var response = providerCatalogService.list();
    return ResponseEntity.ok(response);
  }

  /** Creates a provider and returns it with a 201. */
  @Operation(
      summary = "Create a catalog provider",
      description =
          "Adds a provider to the catalog. Only `name` is required; it is trimmed and must not"
              + " match another active provider's name.\n\nRequires the `create_providers`"
              + " permission. Audited as `PROVIDER_CREATED`.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "201",
        description = "Provider created",
        content = @Content(schema = @Schema(implementation = ProviderResponse.class))),
    @ApiResponse(
        responseCode = "400",
        description = "Validation failed or the request body is malformed",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "401",
        description = "Missing or invalid staff token",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "403",
        description = "Staff user lacks the `create_providers` permission",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "409",
        description = "An active provider already has this name (`PROVIDER_NAME_TAKEN`)",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
  })
  @PostMapping(
      path = "",
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  @PreAuthorize("hasAuthority('create_providers')")
  public ResponseEntity<ProviderResponse> create(
      @AuthenticationPrincipal Jwt jwt,
      @Valid @RequestBody ProviderRequest request,
      HttpServletRequest httpRequest) {
    var response =
        providerCatalogService.create(
            UUID.fromString(jwt.getSubject()), request, httpRequest.getRemoteAddr());
    return ResponseEntity.status(HttpStatus.CREATED).body(response);
  }

  /** Replaces an active provider's fields; a field left out is cleared. */
  @Operation(
      summary = "Update a catalog provider",
      description =
          "Replaces an active provider's name, category, logo URL and website URL with the"
              + " values sent. A field left out is cleared. If nothing changes, the provider is"
              + " returned as is and no audit entry is written.\n\nRequires the"
              + " `update_providers` permission. Audited as `PROVIDER_UPDATED` with the changed"
              + " fields.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Provider updated (or unchanged)",
        content = @Content(schema = @Schema(implementation = ProviderResponse.class))),
    @ApiResponse(
        responseCode = "400",
        description = "Validation failed, the request body is malformed or the id is not a UUID",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "401",
        description = "Missing or invalid staff token",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "403",
        description = "Staff user lacks the `update_providers` permission",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "404",
        description = "No active provider with this id (deactivated providers can't be updated)",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "409",
        description =
            "Another active provider already has this name (`PROVIDER_NAME_TAKEN`), or the"
                + " provider was changed or deactivated by another request while this one was"
                + " in progress (`CONCURRENT_MODIFICATION`)",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
  })
  @PutMapping(
      path = "/{id}",
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  @PreAuthorize("hasAuthority('update_providers')")
  public ResponseEntity<ProviderResponse> update(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @Valid @RequestBody ProviderRequest request,
      HttpServletRequest httpRequest) {
    var response =
        providerCatalogService.update(
            UUID.fromString(jwt.getSubject()), id, request, httpRequest.getRemoteAddr());
    return ResponseEntity.ok(response);
  }

  /** Deactivates a provider (soft delete, one-way). */
  @Operation(
      summary = "Deactivate a catalog provider",
      description =
          "Marks a provider as deactivated by setting `deactivatedAt`. The provider stays in"
              + " the catalog listing, and its name becomes free for a new provider. A"
              + " deactivated provider can't be reactivated.\n\nRequires the"
              + " `deactivate_providers` permission. Audited as `PROVIDER_DEACTIVATED`.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Provider deactivated",
        content = @Content(schema = @Schema(implementation = ProviderResponse.class))),
    @ApiResponse(
        responseCode = "400",
        description = "The id is not a UUID",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "401",
        description = "Missing or invalid staff token",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "403",
        description = "Staff user lacks the `deactivate_providers` permission",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "404",
        description = "No provider with this id",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "409",
        description =
            "Provider is already deactivated (`INVALID_STATE_TRANSITION`), or it was changed or"
                + " deactivated by another request while this one was in progress"
                + " (`CONCURRENT_MODIFICATION`)",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
  })
  @PostMapping(path = "/{id}/deactivate", produces = MediaType.APPLICATION_JSON_VALUE)
  @PreAuthorize("hasAuthority('deactivate_providers')")
  public ResponseEntity<ProviderResponse> deactivate(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, HttpServletRequest httpRequest) {
    var response =
        providerCatalogService.deactivate(
            UUID.fromString(jwt.getSubject()), id, httpRequest.getRemoteAddr());
    return ResponseEntity.ok(response);
  }
}
