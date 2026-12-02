package com.acuity.subscribemaster.subscribe;

import com.acuity.subscribemaster.error.ApiError;
import com.acuity.subscribemaster.subscribe.dto.ProviderRequest;
import com.acuity.subscribemaster.subscribe.dto.ProviderResponse;
import io.swagger.v3.oas.annotations.Operation;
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

@RestController
@RequestMapping("/api/v1/staff/providers")
@Tag(name = "Provider Catalog", description = "TO DO")
@SecurityRequirement(name = "bearerAuth")
public class StaffProviderController {
  private final ProviderCatalogService providerCatalogService;

  public StaffProviderController(ProviderCatalogService providerCatalogService) {
    this.providerCatalogService = providerCatalogService;
  }

  @Operation(summary = "TO DO", description = "TO DO")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ProviderResponse.class))),
    @ApiResponse(
        responseCode = "401",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "403",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
  })
  @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
  @PreAuthorize("hasAuthority('view_providers')")
  public ResponseEntity<List<ProviderResponse>> list() {
    var response = providerCatalogService.list();
    return ResponseEntity.ok(response);
  }

  @Operation(summary = "TO DO", description = "TO DO")
  @ApiResponses({
    @ApiResponse(
        responseCode = "201",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ProviderResponse.class))),
    @ApiResponse(
        responseCode = "400",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "401",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "403",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "409",
        description = "TO DO",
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

  @Operation(summary = "TO DO", description = "TO DO")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ProviderResponse.class))),
    @ApiResponse(
        responseCode = "400",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "401",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "403",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "404",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "409",
        description = "TO DO",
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

  @Operation(summary = "TO DO", description = "TO DO")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ProviderResponse.class))),
    @ApiResponse(
        responseCode = "401",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "403",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "404",
        description = "TO DO",
        content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(
        responseCode = "409",
        description = "TO DO",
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
