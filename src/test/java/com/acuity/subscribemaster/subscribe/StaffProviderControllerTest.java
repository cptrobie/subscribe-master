package com.acuity.subscribemaster.subscribe;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.acuity.subscribemaster.error.ErrorCode;
import com.acuity.subscribemaster.error.GlobalExceptionHandler;
import com.acuity.subscribemaster.subscribe.dto.ProviderRequest;
import com.acuity.subscribemaster.subscribe.dto.ProviderResponse;
import com.acuity.subscribemaster.support.EntityNotFoundException;
import com.acuity.subscribemaster.support.InvalidStateTransitionException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

public class StaffProviderControllerTest {
  private static final String IP_ADDRESS =
      "127.0.0.1"; // MockHttpServletRequest's default remote address

  private final ProviderCatalogService providerCatalogService = mock(ProviderCatalogService.class);
  private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

  private UUID staffId;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    staffId = UUID.randomUUID();

    Jwt jwt =
        Jwt.withTokenValue("test-token").header("alg", "none").subject(staffId.toString()).build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

    LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
    validator.afterPropertiesSet();

    StaffProviderController controller = new StaffProviderController(providerCatalogService);

    mvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .setValidator(validator)
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .build();
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  // GET list tests
  @Test
  void acceptsCatalogWithActiveAndDeactivatedProviders_returnsOkWithPopulatedList()
      throws Exception {
    var providers =
        List.of(
            providerResponse(UUID.randomUUID(), "Netflix", null),
            providerResponse(UUID.randomUUID(), "Spotify", Instant.parse("2026-01-01T00:00:00Z")));

    when(providerCatalogService.list()).thenReturn(providers);

    mvc.perform(get("/api/v1/staff/providers").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(2)))
        .andExpect(jsonPath("$[0].name").value("Netflix"))
        .andExpect(jsonPath("$[0].deactivatedAt", nullValue()))
        .andExpect(jsonPath("$[1].name").value("Spotify"))
        .andExpect(jsonPath("$[1].deactivatedAt", notNullValue()));
  }

  @Test
  void acceptsEmptyCatalog_returnsOkWithEmptyList() throws Exception {
    when(providerCatalogService.list()).thenReturn(List.of());

    mvc.perform(get("/api/v1/staff/providers").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
  }

  // POST create tests

  @Test
  void acceptsValidRequestWithAllFields_returnsCreatedWithResponseBody() throws Exception {
    var providerId = UUID.randomUUID();
    var name = "Netflix";
    var category = "streaming_video";
    var logoUrl = "https://example.com/netflix.png";
    var websiteUrl = "https://www.netflix.com";

    var validRequest = new ProviderRequest(name, category, logoUrl, websiteUrl);
    var validResponse =
        new ProviderResponse(
            providerId,
            name,
            category,
            logoUrl,
            websiteUrl,
            null,
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-01-01T00:00:00Z"));

    when(providerCatalogService.create(staffId, validRequest, IP_ADDRESS))
        .thenReturn(validResponse);

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validRequest)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(providerId.toString()))
        .andExpect(jsonPath("$.name").value(name))
        .andExpect(jsonPath("$.category").value(category))
        .andExpect(jsonPath("$.logoUrl").value(logoUrl))
        .andExpect(jsonPath("$.websiteUrl").value(websiteUrl))
        .andExpect(jsonPath("$.deactivatedAt", nullValue()));
  }

  @Test
  void acceptsValidNameOnly_returnsCreatedWithResponseBody() throws Exception {
    var providerId = UUID.randomUUID();
    var name = "Netflix";

    var validRequest = new ProviderRequest(name, null, null, null);
    var validResponse =
        new ProviderResponse(
            providerId, name, null, null, null, null, Instant.parse("2026-01-01T00:00:00Z"), null);

    when(providerCatalogService.create(staffId, validRequest, IP_ADDRESS))
        .thenReturn(validResponse);

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validRequest)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(providerId.toString()))
        .andExpect(jsonPath("$.name").value(name))
        .andExpect(jsonPath("$.category", nullValue()))
        .andExpect(jsonPath("$.logoUrl", nullValue()))
        .andExpect(jsonPath("$.websiteUrl", nullValue()))
        .andExpect(jsonPath("$.deactivatedAt", nullValue()));
  }

  @Test
  void acceptsNameAtMaxLength_returnsCreatedWithResponseBody() throws Exception {
    var providerId = UUID.randomUUID();
    var nameMaxLength = "N".repeat(100);

    var validRequest = new ProviderRequest(nameMaxLength, null, null, null);
    var validResponse =
        new ProviderResponse(
            providerId,
            nameMaxLength,
            null,
            null,
            null,
            null,
            Instant.parse("2026-01-01T00:00:00Z"),
            null);

    when(providerCatalogService.create(staffId, validRequest, IP_ADDRESS))
        .thenReturn(validResponse);

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validRequest)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(providerId.toString()))
        .andExpect(jsonPath("$.name").value(nameMaxLength))
        .andExpect(jsonPath("$.category", nullValue()))
        .andExpect(jsonPath("$.logoUrl", nullValue()))
        .andExpect(jsonPath("$.websiteUrl", nullValue()))
        .andExpect(jsonPath("$.deactivatedAt", nullValue()));
  }

  @Test
  void rejected_nameLengthExceedsLimit_returnsFailedValidation() throws Exception {
    var nameTooLong = "N".repeat(101);

    var invalidRequest = new ProviderRequest(nameTooLong, null, null, null);

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidRequest)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_missingRequiredFieldName_returnsFailedValidation() throws Exception {
    var invalidRequest = new ProviderRequest(null, null, null, null);

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidRequest)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_blankName_returnsFailedValidation() throws Exception {
    var invalidRequest = new ProviderRequest("  ", null, null, null);

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidRequest)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_categoryLengthExceedsLimit_returnsFailedValidation() throws Exception {
    var categoryTooLong = "N".repeat(51);

    var invalidRequest = new ProviderRequest("Netflix", categoryTooLong, null, null);

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidRequest)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_invalidLogoUrl_returnsFailedValidation() throws Exception {
    var invalidLogoUrl = "not-a-url";
    var invalidRequest = new ProviderRequest("Netflix", null, invalidLogoUrl, null);

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidRequest)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_invalidWebsiteUrl_returnsFailedValidation() throws Exception {
    var invalidWebUrl = "not-a-url";

    var invalidRequest = new ProviderRequest("Netflix", null, null, invalidWebUrl);

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidRequest)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_nameTakenOnCreate_returnsProviderNameTakenException() throws Exception {
    var duplicateRequest = new ProviderRequest("Netflix", null, null, null);

    when(providerCatalogService.create(staffId, duplicateRequest, IP_ADDRESS))
        .thenThrow(new ProviderNameTakenException("Netflix"));

    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(duplicateRequest)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value(ErrorCode.PROVIDER_NAME_TAKEN.name()))
        .andExpect(jsonPath("$.message").value(containsString("Netflix")));
  }

  @Test
  void malformedJsonBodyOnCreate_returnsMalformedRequest() throws Exception {
    mvc.perform(
            post("/api/v1/staff/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.MALFORMED_REQUEST.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_unsupportedContentTypeOnCreate_returnsUnsupportedMediaType() throws Exception {
    mvc.perform(post("/api/v1/staff/providers").contentType(MediaType.TEXT_PLAIN))
        .andExpect(status().isUnsupportedMediaType())
        .andExpect(jsonPath("$.code").value(ErrorCode.UNSUPPORTED_MEDIA_TYPE.name()));

    verifyNoInteractions(providerCatalogService);
  }

  /**
   * Accept is checked when the handler is chosen, before the body is read, so no body is needed.
   * The JSON code assertion confirms GlobalExceptionHandler's forced-JSON 406 body works.
   */
  @Test
  void rejected_invalidAcceptOnCreate_returnsNotAcceptableMediaType() throws Exception {
    mvc.perform(
            post("/api/v1/staff/providers")
                .accept(MediaType.TEXT_PLAIN)
                .contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotAcceptable())
        .andExpect(jsonPath("$.code").value(ErrorCode.NOT_ACCEPTABLE.name()));

    verifyNoInteractions(providerCatalogService);
  }

  // PUT update

  @Test
  void acceptsValidRequestOnUpdate_returnsOkWithResponseBody() throws Exception {
    var providerId = UUID.randomUUID();
    var name = "Netflix";
    var category = "streaming_service";
    var logoUrl = "https://www.netflix.com/logo.png";
    var websiteUrl = "https://www.netflix.com";
    var validRequest = new ProviderRequest(name, category, logoUrl, websiteUrl);
    var validResponse =
        new ProviderResponse(
            providerId,
            name,
            category,
            logoUrl,
            websiteUrl,
            null,
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-01-01T00:00:00Z"));

    when(providerCatalogService.update(staffId, providerId, validRequest, IP_ADDRESS))
        .thenReturn(validResponse);

    mvc.perform(
            put("/api/v1/staff/providers/{id}", providerId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validRequest)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(providerId.toString()))
        .andExpect(jsonPath("$.name").value(name))
        .andExpect(jsonPath("$.category").value(category))
        .andExpect(jsonPath("$.logoUrl").value(logoUrl))
        .andExpect(jsonPath("$.websiteUrl").value(websiteUrl))
        .andExpect(jsonPath("$.deactivatedAt", nullValue()));

    verify(providerCatalogService).update(staffId, providerId, validRequest, IP_ADDRESS);
  }

  @Test
  void rejected_blankNameOnUpdate_returnsFailedValidation() throws Exception {
    var providerId = UUID.randomUUID();
    var invalidRequest = new ProviderRequest("  ", null, null, null);

    mvc.perform(
            put("/api/v1/staff/providers/{id}", providerId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidRequest)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_invalidWebsiteUrlOnUpdate_returnsFailedValidation() throws Exception {
    var providerId = UUID.randomUUID();
    var invalidRequest = new ProviderRequest("Netflix", null, null, "not-a-url");

    mvc.perform(
            put("/api/v1/staff/providers/{id}", providerId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidRequest)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_FAILED.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_malformedProviderIdOnUpdate_returnsMalformedRequest() throws Exception {
    var providerId = "not-a-UUID";
    var invalidRequest = new ProviderRequest("Netflix", null, null, null);

    mvc.perform(
            put("/api/v1/staff/providers/{id}", providerId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidRequest)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.MALFORMED_REQUEST.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_providerNotFoundOnUpdate_returnsNotFound() throws Exception {
    var providerId = UUID.randomUUID();
    var validRequest = new ProviderRequest("Netflix", null, null, null);

    when(providerCatalogService.update(staffId, providerId, validRequest, IP_ADDRESS))
        .thenThrow(new EntityNotFoundException("Netflix"));

    mvc.perform(
            put("/api/v1/staff/providers/{id}", providerId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validRequest)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value(ErrorCode.NOT_FOUND.name()))
        .andExpect(jsonPath("$.message").value(containsString("Netflix")));
  }

  @Test
  void rejected_nameTakenOnUpdate_returnsProviderNameTaken() throws Exception {
    var providerId = UUID.randomUUID();
    var duplicateRequest = new ProviderRequest("Netflix", null, null, null);

    when(providerCatalogService.update(staffId, providerId, duplicateRequest, IP_ADDRESS))
        .thenThrow(new ProviderNameTakenException("Netflix"));

    mvc.perform(
            put("/api/v1/staff/providers/{id}", providerId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(duplicateRequest)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value(ErrorCode.PROVIDER_NAME_TAKEN.name()))
        .andExpect(jsonPath("$.message").value(containsString("Netflix")));
  }

  /**
   * The service is mocked, so this proves only the wiring: a stale {@code @Version} reaching the
   * controller becomes 409 CONCURRENT_MODIFICATION through GlobalExceptionHandler. Real locking is
   * covered by StaffProviderApiIT.
   */
  @Test
  void rejected_concurrentModificationOnUpdate_returnsConflict() throws Exception {
    var providerId = UUID.randomUUID();
    var request = new ProviderRequest("Netflix", null, null, null);

    when(providerCatalogService.update(staffId, providerId, request, IP_ADDRESS))
        .thenThrow(
            new ObjectOptimisticLockingFailureException(SubscriptionProvider.class, providerId));

    mvc.perform(
            put("/api/v1/staff/providers/{id}", providerId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value(ErrorCode.CONCURRENT_MODIFICATION.name()))
        .andExpect(
            jsonPath("$.message")
                .value("This record was modified by another request. Refresh and try again."));
  }

  @Test
  void malformedJsonBodyOnUpdate_returnsMalformedRequest() throws Exception {
    var providerId = UUID.randomUUID();

    mvc.perform(
            put("/api/v1/staff/providers/{id}", providerId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.MALFORMED_REQUEST.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_unsupportedContentTypeOnUpdate_returnsUnsupportedMediaType() throws Exception {
    var providerId = UUID.randomUUID();

    mvc.perform(put("/api/v1/staff/providers/{id}", providerId).contentType(MediaType.TEXT_PLAIN))
        .andExpect(status().isUnsupportedMediaType())
        .andExpect(jsonPath("$.code").value(ErrorCode.UNSUPPORTED_MEDIA_TYPE.name()));

    verifyNoInteractions(providerCatalogService);
  }

  /** The update twin of {@link #rejected_invalidAcceptOnCreate_returnsNotAcceptableMediaType}. */
  @Test
  void rejected_invalidAcceptOnUpdate_returnsNotAcceptableMediaType() throws Exception {
    var providerId = UUID.randomUUID();

    mvc.perform(
            put("/api/v1/staff/providers/{id}", providerId)
                .accept(MediaType.TEXT_PLAIN)
                .contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotAcceptable())
        .andExpect(jsonPath("$.code").value(ErrorCode.NOT_ACCEPTABLE.name()));

    verifyNoInteractions(providerCatalogService);
  }

  @Test
  void rejected_unsupportedMethodOnUpdatePath_returnsMethodNotAllowed() throws Exception {
    mvc.perform(delete("/api/v1/staff/providers/{id}", UUID.randomUUID()))
        .andExpect(status().isMethodNotAllowed())
        .andExpect(jsonPath("$.code").value(ErrorCode.METHOD_NOT_ALLOWED.name()))
        .andExpect(header().string(HttpHeaders.ALLOW, containsString("PUT")));

    verifyNoInteractions(providerCatalogService);
  }

  // POST deactivate

  @Test
  void acceptsActiveProviderOnDeactivate_returnsOkWithDeactivatedAt() throws Exception {
    var providerId = UUID.randomUUID();
    var name = "Netflix";
    var validResponse =
        new ProviderResponse(
            providerId,
            name,
            null,
            null,
            null,
            Instant.now(),
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-01-01T00:00:00Z"));

    when(providerCatalogService.deactivate(staffId, providerId, IP_ADDRESS))
        .thenReturn(validResponse);

    mvc.perform(post("/api/v1/staff/providers/{id}/deactivate", providerId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(providerId.toString()))
        .andExpect(jsonPath("$.name").value(name))
        .andExpect(jsonPath("$.deactivatedAt").isNotEmpty());

    verify(providerCatalogService).deactivate(staffId, providerId, IP_ADDRESS);
  }

  @Test
  void rejected_providerNotFoundOnDeactivate_returnsNotFound() throws Exception {
    var providerId = UUID.randomUUID();

    when(providerCatalogService.deactivate(staffId, providerId, IP_ADDRESS))
        .thenThrow(new EntityNotFoundException("Netflix"));

    mvc.perform(post("/api/v1/staff/providers/{id}/deactivate", providerId))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value(ErrorCode.NOT_FOUND.name()))
        .andExpect(jsonPath("$.message").value(containsString("Netflix")));
  }

  @Test
  void rejected_alreadyDeactivated_returnsInvalidStateTransition() throws Exception {
    var providerId = UUID.randomUUID();

    when(providerCatalogService.deactivate(staffId, providerId, IP_ADDRESS))
        .thenThrow(new InvalidStateTransitionException("Provider Spotify is already deactivated"));

    mvc.perform(post("/api/v1/staff/providers/{id}/deactivate", providerId))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_STATE_TRANSITION.name()))
        .andExpect(jsonPath("$.message").value("Provider Spotify is already deactivated"));
  }

  /** The deactivate twin of {@link #rejected_concurrentModificationOnUpdate_returnsConflict}. */
  @Test
  void rejected_concurrentModificationOnDeactivate_returnsConflict() throws Exception {
    var providerId = UUID.randomUUID();

    when(providerCatalogService.deactivate(staffId, providerId, IP_ADDRESS))
        .thenThrow(
            new ObjectOptimisticLockingFailureException(SubscriptionProvider.class, providerId));

    mvc.perform(post("/api/v1/staff/providers/{id}/deactivate", providerId))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value(ErrorCode.CONCURRENT_MODIFICATION.name()))
        .andExpect(
            jsonPath("$.message")
                .value("This record was modified by another request. Refresh and try again."));
  }

  @Test
  void rejected_malformedProviderIdOnDeactivate_returnsMalformedRequest() throws Exception {
    var providerId = "not-a-UUID";

    mvc.perform(post("/api/v1/staff/providers/{id}/deactivate", providerId))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(ErrorCode.MALFORMED_REQUEST.name()));

    verifyNoInteractions(providerCatalogService);
  }

  // --- helpers ---

  private ProviderResponse providerResponse(UUID id, String name, Instant deactivatedAt) {
    return new ProviderResponse(id, name, null, null, null, deactivatedAt, null, null);
  }
}
