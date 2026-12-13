package com.acuity.subscribemaster.subscribe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.acuity.subscribemaster.auditlog.ActorType;
import com.acuity.subscribemaster.auditlog.AuditAction;
import com.acuity.subscribemaster.auditlog.AuditLogRepository;
import com.acuity.subscribemaster.error.ApiError;
import com.acuity.subscribemaster.error.ErrorCode;
import com.acuity.subscribemaster.staff.RoleRepository;
import com.acuity.subscribemaster.staff.StaffUser;
import com.acuity.subscribemaster.staff.StaffUserRepository;
import com.acuity.subscribemaster.staff.dto.StaffLoginRequest;
import com.acuity.subscribemaster.staff.dto.StaffLoginResponse;
import com.acuity.subscribemaster.subscribe.dto.ProviderRequest;
import com.acuity.subscribemaster.subscribe.dto.ProviderResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * End-to-end tests for the staff provider catalog (FR-35): real HTTP with JWT auth, real permission
 * checks, and Postgres with the V14 active-name index and the seed catalog.
 *
 * <p>Tests run on a random port, so nothing rolls back between them: every provider uses {@link
 * #uniqueName()}, and audit rows are found by the test's own staff id. Unit-level rules (blank to
 * null, changed-fields-only audit details) are covered by {@code ProviderCatalogServiceTest}.
 *
 * <p>The two optimistic-locking tests (NFR-04) can't interleave two HTTP requests reliably, so they
 * drive the race with transactions instead: a stale copy is read in one transaction while another
 * commits a deactivate, as in {@code CustomerSubscriptionOptimisticLockingIT}.
 */
@Testcontainers
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.cloud.vault.enabled=false")
@AutoConfigureTestRestTemplate
class StaffProviderApiIT {
  private static final String PASSWORD = "easyPassword!#123";
  private static final String PROVIDERS = "/api/v1/staff/providers";
  private static final List<String> PROVIDER_PERMISSIONS =
      List.of("view_providers", "create_providers", "update_providers", "deactivate_providers");

  @Container
  static final PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:16-alpine")
          .withDatabaseName("subscribe_master")
          .withUsername("subscribe_master")
          .withPassword("test_only_not_a_real_secret");

  @DynamicPropertySource
  static void registerProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("jwt.private-key", () -> readTestResource("test-jwt-keys/jwt-private.pem"));
    registry.add("jwt.public-key", () -> readTestResource("test-jwt-keys/jwt-public.pem"));
    registry.add("app.idempotency.hmac-secret", () -> "test_only_not_a_real_secret");
  }

  private static String readTestResource(String location) {
    try (var in = new ClassPathResource(location).getInputStream()) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Autowired private TestRestTemplate restTemplate;
  @Autowired private StaffUserRepository staffRepo;
  @Autowired private RoleRepository roleRepo;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private SubscriptionProviderRepository providerRepo;
  @Autowired private AuditLogRepository auditLogRepo;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ProviderCatalogService providerCatalogService;
  @Autowired private PlatformTransactionManager txManager;

  /** Saves an active staff user with a unique email and PASSWORD, holding the named role. */
  private StaffUser saveStaffUser(String roleName) {
    var email = "staff-" + UUID.randomUUID() + "@example.com";
    var role = roleRepo.findByName(roleName).orElseThrow();
    return staffRepo.saveAndFlush(new StaffUser(email, passwordEncoder.encode(PASSWORD), role));
  }

  /** Logs in through the real staff login endpoint and returns the token; asserts the 200. */
  private String loginForToken(StaffUser user) {
    var response =
        restTemplate.postForEntity(
            "/api/v1/staff/auth/login",
            new StaffLoginRequest(user.getEmail(), PASSWORD),
            StaffLoginResponse.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).isNotNull();
    return response.getBody().token();
  }

  /** Creates a test-only role with no permissions and returns its unique name. */
  private String createRole() {
    var name = "test_role_" + UUID.randomUUID();
    jdbc.update("INSERT INTO roles (name, description) VALUES (?, 'test only')", name);
    return name;
  }

  /** Grants the named permission to the named role. */
  private void grant(String roleName, String permissionName) {
    jdbc.update(
        "INSERT INTO role_permissions (role_id, permission_id)"
            + " SELECT r.id, p.id FROM roles r, permissions p WHERE r.name = ? AND p.name = ?",
        roleName,
        permissionName);
  }

  /**
   * Sends a request with an optional bearer token and JSON body. A null {@code token} sends no
   * Authorization header; a null {@code body} sends no Content-Type.
   */
  private <T> ResponseEntity<T> exchange(
      HttpMethod method, String path, String token, Object body, Class<T> type) {
    var headers = new HttpHeaders();
    if (token != null) headers.setBearerAuth(token);
    if (body != null) headers.setContentType(MediaType.APPLICATION_JSON);
    return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), type);
  }

  /**
   * Creates a role holding every provider permission except {@code missing}, so a 403 can only come
   * from that one permission. Fails fast on an unknown permission name, before creating the role.
   */
  private String roleWithProviderPermissionsExcept(String missing) {
    if (!PROVIDER_PERMISSIONS.contains(missing)) throw new IllegalArgumentException(missing);
    var role = createRole();
    PROVIDER_PERMISSIONS.stream().filter(p -> !p.equals(missing)).forEach(p -> grant(role, p));
    return role;
  }

  /** Returns a provider name no other test or seed row uses, since this IT does not roll back. */
  private String uniqueName() {
    return "Test-" + UUID.randomUUID();
  }

  /**
   * Creates a provider through the real POST endpoint as setup for other tests; asserts the 201.
   */
  private ProviderResponse createProvider(String token, String name) {
    var request = new ProviderRequest(name, null, null, null);
    var response =
        exchange(
            HttpMethod.POST, "/api/v1/staff/providers", token, request, ProviderResponse.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody()).isNotNull();
    return response.getBody();
  }

  /** Deactivates a provider through the real endpoint as setup for other tests; asserts the 200. */
  private ProviderResponse deactivateProvider(String token, UUID id) {
    var response =
        exchange(
            HttpMethod.POST,
            PROVIDERS + "/" + id + "/deactivate",
            token,
            null,
            ProviderResponse.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).isNotNull();
    return response.getBody();
  }

  /** Logs in a new staff user whose role has every provider permission except {@code missing}. */
  private String tokenWithoutPermission(String missing) {
    return loginForToken(saveStaffUser(roleWithProviderPermissionsExcept(missing)));
  }

  /** The from/to shape the service writes for one changed field; a {@code null} side is kept. */
  private static Map<String, Object> fromTo(Object from, Object to) {
    var change = new LinkedHashMap<String, Object>();
    change.put("from", from);
    change.put("to", to);
    return change;
  }

  /** An outer transaction, and one that commits on its own while the outer one is still open. */
  private TransactionTemplate[] outerAndIndependent() {
    var independent = new TransactionTemplate(txManager);
    independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    return new TransactionTemplate[] {new TransactionTemplate(txManager), independent};
  }

  // GET list()

  @Test
  void list_returnsActiveAndDeactivatedProviders() {
    // Arrange
    var token = loginForToken(saveStaffUser("admin"));
    var active = createProvider(token, uniqueName());
    var deactivated = createProvider(token, uniqueName());
    deactivateProvider(token, deactivated.id());

    // Act
    var response = exchange(HttpMethod.GET, PROVIDERS, token, null, ProviderResponse[].class);

    // Assert
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody())
        .extracting(ProviderResponse::name)
        .contains("Netflix", active.name());
    assertThat(response.getBody())
        .filteredOn(p -> p.id().equals(deactivated.id()))
        .singleElement()
        .satisfies(p -> assertThat(p.deactivatedAt()).isNotNull());
  }

  @Test
  void list_noToken_returns401() {
    var response = exchange(HttpMethod.GET, PROVIDERS, null, null, ApiError.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void list_withoutViewProviders_returns403() {
    var token = tokenWithoutPermission("view_providers");

    var response = exchange(HttpMethod.GET, PROVIDERS, token, null, ApiError.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().code()).isEqualTo("ACCESS_DENIED");
  }

  // POST create()

  @Test
  void create_newName_returns201PersistsAndAudits() {
    // Arrange
    var staff = saveStaffUser("admin");
    var token = loginForToken(staff);
    var request =
        new ProviderRequest(uniqueName(), "streaming_video", null, "https://example.com/watch");

    // Act
    var response = exchange(HttpMethod.POST, PROVIDERS, token, request, ProviderResponse.class);

    // Assert
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    var body = response.getBody();
    assertThat(body).isNotNull();
    assertThat(body.id()).isNotNull();
    assertThat(body.name()).isEqualTo(request.name());
    assertThat(body.category()).isEqualTo("streaming_video");
    assertThat(body.websiteUrl()).isEqualTo("https://example.com/watch");
    assertThat(body.deactivatedAt()).isNull();
    assertThat(body.createdAt()).isNotNull();
    assertThat(body.updatedAt()).isNotNull();

    var row = providerRepo.findById(body.id()).orElseThrow();
    assertThat(row.getName()).isEqualTo(request.name());
    assertThat(row.getDeletedAt()).isNull();

    assertThat(auditLogRepo.findByActorIdAndAction(staff.getId(), AuditAction.PROVIDER_CREATED))
        .filteredOn(a -> body.id().equals(a.getResourceId()))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.getActorType()).isEqualTo(ActorType.STAFF);
              assertThat(a.getResource()).isEqualTo("subscription_provider");
              assertThat(a.getDetails()).isEqualTo(Map.of("name", request.name()));
            });
  }

  /** Blank optional fields reach the database as SQL NULL, never as an empty string. */
  @Test
  void create_blankOptionalFields_storesNulls() {
    var token = loginForToken(saveStaffUser("admin"));
    var request = new ProviderRequest(uniqueName(), "   ", "", null);

    var response = exchange(HttpMethod.POST, PROVIDERS, token, request, ProviderResponse.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody()).isNotNull();
    var row = providerRepo.findById(response.getBody().id()).orElseThrow();
    assertThat(row.getCategory()).isNull();
    assertThat(row.getLogoUrl()).isNull();
    assertThat(row.getWebsiteUrl()).isNull();
  }

  /**
   * The V14 unique index only covers active rows, so a deactivated provider's name can be reused.
   */
  @Test
  void create_nameOfDeactivatedProvider_returns201WithNewId() {
    // Arrange
    var token = loginForToken(saveStaffUser("admin"));
    var name = uniqueName();
    var original = createProvider(token, name);
    deactivateProvider(token, original.id());

    // Act
    var response =
        exchange(
            HttpMethod.POST,
            PROVIDERS,
            token,
            new ProviderRequest(name, null, null, null),
            ProviderResponse.class);

    // Assert
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().id()).isNotEqualTo(original.id());
    assertThat(response.getBody().name()).isEqualTo(name);
    assertThat(providerRepo.findById(original.id()).orElseThrow().getDeletedAt()).isNotNull();
  }

  @Test
  void create_activeNameTaken_returns409() {
    // Arrange
    var staff = saveStaffUser("admin");
    var token = loginForToken(staff);
    var existing = createProvider(token, uniqueName());

    // Act
    var response =
        exchange(
            HttpMethod.POST,
            PROVIDERS,
            token,
            new ProviderRequest(existing.name(), null, null, null),
            ApiError.class);

    // Assert
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().code()).isEqualTo("PROVIDER_NAME_TAKEN");
    assertThat(auditLogRepo.findByActorIdAndAction(staff.getId(), AuditAction.PROVIDER_CREATED))
        .hasSize(1);
  }

  @Test
  void create_withoutCreateProviders_returns403() {
    var token = tokenWithoutPermission("create_providers");
    var name = uniqueName();

    var response =
        exchange(
            HttpMethod.POST,
            PROVIDERS,
            token,
            new ProviderRequest(name, null, null, null),
            ApiError.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(providerRepo.existsByNameAndDeletedAtIsNull(name)).isFalse();
  }

  // PUT update()

  /**
   * Audit details survive the JSONB round trip as from/to pairs, including a {@code null} "from"
   * for a field that had no value, and list only the fields that changed.
   */
  @Test
  void update_changedFields_returns200AndAuditsFromTo() {
    // Arrange
    var staff = saveStaffUser("admin");
    var token = loginForToken(staff);
    var created = createProvider(token, uniqueName());
    var request =
        new ProviderRequest(uniqueName(), "streaming_video", null, "https://example.com/watch");

    // Act
    var response =
        exchange(
            HttpMethod.PUT, PROVIDERS + "/" + created.id(), token, request, ProviderResponse.class);

    // Assert
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    var body = response.getBody();
    assertThat(body).isNotNull();
    assertThat(body.id()).isEqualTo(created.id());
    assertThat(body.name()).isEqualTo(request.name());
    assertThat(body.category()).isEqualTo("streaming_video");
    assertThat(body.logoUrl()).isNull();
    assertThat(body.websiteUrl()).isEqualTo("https://example.com/watch");

    var row = providerRepo.findById(created.id()).orElseThrow();
    assertThat(row.getName()).isEqualTo(request.name());
    assertThat(row.getCategory()).isEqualTo("streaming_video");

    assertThat(auditLogRepo.findByActorIdAndAction(staff.getId(), AuditAction.PROVIDER_UPDATED))
        .filteredOn(a -> created.id().equals(a.getResourceId()))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.getActorType()).isEqualTo(ActorType.STAFF);
              assertThat(a.getDetails())
                  .containsOnlyKeys("name", "category", "websiteUrl")
                  .containsEntry("name", fromTo(created.name(), request.name()))
                  .containsEntry("category", fromTo(null, "streaming_video"))
                  .containsEntry("websiteUrl", fromTo(null, "https://example.com/watch"));
            });
  }

  @Test
  void update_withoutUpdateProviders_returns403() {
    var created = createProvider(loginForToken(saveStaffUser("admin")), uniqueName());
    var token = tokenWithoutPermission("update_providers");

    var response =
        exchange(
            HttpMethod.PUT,
            PROVIDERS + "/" + created.id(),
            token,
            new ProviderRequest(uniqueName(), null, null, null),
            ApiError.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(providerRepo.findById(created.id()).orElseThrow().getName())
        .isEqualTo(created.name());
  }

  @Test
  void update_deactivatedProvider_returns404AndChangesNothing() {
    // Arrange
    var staff = saveStaffUser("admin");
    var token = loginForToken(staff);
    var created = createProvider(token, uniqueName());
    deactivateProvider(token, created.id());
    var deletedAt = providerRepo.findById(created.id()).orElseThrow().getDeletedAt();
    var updateRequest = new ProviderRequest(uniqueName(), "streaming_video", null, null);

    // Act
    var updateResponse =
        exchange(
            HttpMethod.PUT, PROVIDERS + "/" + created.id(), token, updateRequest, ApiError.class);

    // Assert
    assertThat(updateResponse.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(updateResponse.getBody()).isNotNull();
    assertThat(updateResponse.getBody().code()).isEqualTo("NOT_FOUND");

    var row = providerRepo.findById(created.id()).orElseThrow();
    assertThat(row.getName()).isEqualTo(created.name());
    assertThat(row.getCategory()).isNull();
    assertThat(row.getDeletedAt()).isEqualTo(deletedAt);

    assertThat(auditLogRepo.findByActorIdAndAction(staff.getId(), AuditAction.PROVIDER_UPDATED))
        .filteredOn(a -> created.id().equals(a.getResourceId()))
        .isEmpty();
  }

  /**
   * The race {@code @Version} was added for: an update reads the provider while it's active, a
   * deactivate commits, then the update saves. An update writes back every column, so without
   * {@code @Version} it would reset {@code deleted_at} and silently reactivate the provider.
   */
  @Test
  void update_staleCopyAfterDeactivate_failsAndKeepsProviderDeactivated() {
    // Arrange
    var staff = saveStaffUser("admin");
    var token = loginForToken(staff);
    var created = createProvider(token, uniqueName());
    var tx = outerAndIndependent();

    // Act: read as update() does, let a deactivate commit, then save the stale copy
    assertThatThrownBy(
            () ->
                tx[0].executeWithoutResult(
                    outer -> {
                      var stale =
                          providerRepo.findByIdAndDeletedAtIsNull(created.id()).orElseThrow();

                      tx[1].executeWithoutResult(
                          inner ->
                              providerCatalogService.deactivate(
                                  staff.getId(), created.id(), "203.0.113.7"));

                      stale.setName(uniqueName());
                      providerRepo.saveAndFlush(stale);
                    }))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);

    // Assert: the deactivate won; the stale update changed nothing
    var provider = providerRepo.findById(created.id()).orElseThrow();
    assertThat(provider.getDeletedAt()).isNotNull();
    assertThat(provider.getName()).isEqualTo(created.name());
    assertThat(provider.getVersion()).isEqualTo(1);
  }

  // POST deactivate()

  @Test
  void deactivate_activeProvider_returns200SetsDeletedAtAndAudits() {
    // Arrange
    var staff = saveStaffUser("admin");
    var token = loginForToken(staff);
    var active = createProvider(token, uniqueName());

    // Act
    var deactivateResponse =
        exchange(
            HttpMethod.POST,
            "/api/v1/staff/providers/" + active.id() + "/deactivate",
            token,
            null,
            ProviderResponse.class);

    // Assert
    assertThat(deactivateResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
    var body = deactivateResponse.getBody();
    assertThat(body).isNotNull();
    assertThat(body.id()).isEqualTo(active.id());
    assertThat(body.deactivatedAt()).isNotNull();

    assertThat(providerRepo.findById(active.id()).orElseThrow().getDeletedAt()).isNotNull();
    assertThat(auditLogRepo.findByActorIdAndAction(staff.getId(), AuditAction.PROVIDER_DEACTIVATED))
        .filteredOn(a -> active.id().equals(a.getResourceId()))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.getActorType()).isEqualTo(ActorType.STAFF);
              assertThat(a.getResource()).isEqualTo("subscription_provider");
              assertThat(a.getDetails()).isNull();
            });
  }

  @Test
  void deactivate_alreadyDeactivated_returns409AndAuditsOnce() {
    // Arrange
    var staff = saveStaffUser("admin");
    var token = loginForToken(staff);
    var active = createProvider(token, uniqueName());
    deactivateProvider(token, active.id());
    var deletedAt = providerRepo.findById(active.id()).orElseThrow().getDeletedAt();

    // Act
    var duplicateDeactivateResponse =
        exchange(
            HttpMethod.POST,
            "/api/v1/staff/providers/" + active.id() + "/deactivate",
            token,
            null,
            ApiError.class);

    // Assert
    assertThat(duplicateDeactivateResponse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(duplicateDeactivateResponse.getBody()).isNotNull();
    assertThat(duplicateDeactivateResponse.getBody().code()).isEqualTo("INVALID_STATE_TRANSITION");

    assertThat(providerRepo.findById(active.id()).orElseThrow().getDeletedAt())
        .isEqualTo(deletedAt);

    assertThat(auditLogRepo.findByActorIdAndAction(staff.getId(), AuditAction.PROVIDER_DEACTIVATED))
        .filteredOn(a -> active.id().equals(a.getResourceId()))
        .hasSize(1);
  }

  /**
   * Two deactivates that both pass the "already deactivated" check. The outer call to the real
   * service reuses the copy already loaded in its transaction ({@code findById} returns the cached
   * entity), so it sees the provider as active; {@code @Version} then rejects its save, and only
   * one PROVIDER_DEACTIVATED is audited.
   */
  @Test
  void deactivate_concurrent_failsSecondAndAuditsOnce() {
    // Arrange
    var staff = saveStaffUser("admin");
    var token = loginForToken(staff);
    var created = createProvider(token, uniqueName());
    var tx = outerAndIndependent();

    // Act
    assertThatThrownBy(
            () ->
                tx[0].executeWithoutResult(
                    outer -> {
                      providerRepo.findById(created.id()).orElseThrow();

                      tx[1].executeWithoutResult(
                          inner ->
                              providerCatalogService.deactivate(
                                  staff.getId(), created.id(), "203.0.113.7"));

                      providerCatalogService.deactivate(staff.getId(), created.id(), "203.0.113.7");
                    }))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);

    // Assert
    var provider = providerRepo.findById(created.id()).orElseThrow();
    assertThat(provider.getDeletedAt()).isNotNull();
    assertThat(provider.getVersion()).isEqualTo(1);
    assertThat(auditLogRepo.findByActorIdAndAction(staff.getId(), AuditAction.PROVIDER_DEACTIVATED))
        .filteredOn(a -> created.id().equals(a.getResourceId()))
        .hasSize(1);
  }

  @Test
  void deactivate_withoutDeactivateProviders_returns403() {
    var created = createProvider(loginForToken(saveStaffUser("admin")), uniqueName());
    var token = tokenWithoutPermission("deactivate_providers");

    var response =
        exchange(
            HttpMethod.POST,
            PROVIDERS + "/" + created.id() + "/deactivate",
            token,
            null,
            ApiError.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(providerRepo.findById(created.id()).orElseThrow().getDeletedAt()).isNull();
  }

  // Spring MVC client errors (#179)

  @Test
  void providerPath_deleteMethod_returns405WithAllowHeader() {
    var token = loginForToken(saveStaffUser("admin"));

    var response =
        exchange(
            HttpMethod.DELETE, PROVIDERS + "/" + UUID.randomUUID(), token, null, ApiError.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.METHOD_NOT_ALLOWED.name());
    assertThat(response.getHeaders().getAllow()).contains(HttpMethod.PUT);
  }

  @Test
  void create_textPlainBody_returns415() {
    var token = loginForToken(saveStaffUser("admin"));
    // Built by hand: the exchange helper always sends application/json when there's a body.
    var headers = new HttpHeaders();
    headers.setBearerAuth(token);
    headers.setContentType(MediaType.TEXT_PLAIN);

    var response =
        restTemplate.exchange(
            PROVIDERS, HttpMethod.POST, new HttpEntity<>("Netflix", headers), ApiError.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE.name());
  }
}
