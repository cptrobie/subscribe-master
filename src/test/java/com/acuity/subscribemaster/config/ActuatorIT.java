package com.acuity.subscribemaster.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.acuity.subscribemaster.error.ErrorCode;
import com.acuity.subscribemaster.staff.RoleRepository;
import com.acuity.subscribemaster.staff.StaffUser;
import com.acuity.subscribemaster.staff.StaffUserRepository;
import com.acuity.subscribemaster.support.JwtIssuer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.info.GitProperties;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Tests for the Actuator baseline (NFR-36) and build identity (NFR-38): the separate management
 * port, its security chain, what {@code /actuator/info} shows, and what {@code /actuator/*} does on
 * the application port. They run a full application context against Postgres and Vault
 * (Testcontainers), with both ports random; {@code @SpringBootTest}'s {@code RANDOM_PORT}
 * randomizes the management port too, so the configured 8081 isn't used.
 *
 * <p><b>What these tests show.</b>
 *
 * <p><i>Management port</i> (the actuator chain, {@code @Order(0)} in {@code SecurityConfig}):
 *
 * <ul>
 *   <li>It is a separate server on its own random port.
 *   <li>{@code health} is anonymous and returns {@code UP} with no {@code components} or {@code
 *       details} ({@code show-details: never}).
 *   <li>{@code info} is anonymous and shows build identity (NFR-38): the {@code build} section
 *       (version, build time) from {@code build-info.properties}, and the {@code git} section
 *       (branch, short commit id, commit time) from {@code git.properties}. The tests compare them
 *       with Boot's own {@code BuildProperties} and {@code GitProperties} beans, so they don't
 *       change with every commit.
 *   <li>{@code git.properties} holds only those four keys ({@code includeOnlyProperties} in the
 *       pom): no committer emails and no remote URL, which would ship in the jar (NFR-23). The file
 *       is checked directly, because {@code info}'s {@code simple} git mode would hide extra keys
 *       anyway.
 *   <li>The git checks are skipped, not failed, when the project is built without a {@code .git}
 *       (such as a future Docker build): {@code git.properties} then has no keys, and NFR-38
 *       requires that build to pass. They key off {@code .git} existing rather than the git data
 *       being present, so a checkout that produces an empty {@code git.properties} still fails.
 *       {@code Files.exists}, not {@code isDirectory}: in a git worktree {@code .git} is a file.
 *   <li>Every other path is 403: each unexposed endpoint the design doc names, and a made-up path,
 *       because the chain owns the whole port, not only exposed endpoints. The 403 carries no
 *       {@code WWW-Authenticate} challenge (no JWT chain handled the request) and no {@code
 *       Set-Cookie} (the chain is stateless).
 *   <li>A customer token, a staff token for a real staff user, and a malformed token are all
 *       ignored, not rejected: they open nothing beyond the anonymous endpoints, and {@code health}
 *       still answers 200 with no challenge. The chain has no resource server.
 * </ul>
 *
 * <p><i>Application port</i> ({@code /actuator/*} is never served there):
 *
 * <ul>
 *   <li>No token: 401. The customer chain authenticates before routing, so without a token nobody
 *       can tell whether the path exists.
 *   <li>A customer token: 404 {@code ROUTE_NOT_FOUND} from {@code GlobalExceptionHandler}.
 *   <li>A staff token: 401 {@code invalid_token}, not 404. {@code /actuator/health} isn't under
 *       {@code /api/v1/staff/**}, so the customer chain handles it and refuses the {@code
 *       staff-api} audience before routing. The NFR-36 acceptance criterion's "404 with a customer
 *       or staff token" holds only for the customer token; the design doc is corrected to match.
 * </ul>
 *
 * <p><i>Secrets.</i> No exposed endpoint's body contains the test JWT private key (whole, or its
 * first base64 line, in case a leak drops the PEM header or escapes the line breaks), the
 * datasource password (also used as the idempotency HMAC secret here) or the Vault token. This
 * replaces a CI regex scan with a test, the same goal as NFR-23's no-secrets rule.
 *
 * <p>Liveness and readiness are only read here, for the secrets check; NFR-37 owns the probe groups
 * and their tests.
 */
@Testcontainers
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.config.import=vault://")
@AutoConfigureTestRestTemplate
public class ActuatorIT {
  private static final String VAULT_TOKEN = "test-root-token";
  private static final String PASSWORD = "easyPassword!#123";
  private static final String DATASOURCE_PASSWORD = "test_only_not_a_real_secret";
  private static String testPrivateKeyPem;

  @LocalManagementPort private int managementPort;

  @Container
  static final PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:16-alpine")
          .withDatabaseName("subscribe_master")
          .withUsername("subscribe_master")
          .withPassword(DATASOURCE_PASSWORD);

  @Container
  static final GenericContainer<?> vault =
      new GenericContainer<>(DockerImageName.parse("hashicorp/vault:1.17"))
          .withExposedPorts(8200)
          .withEnv("VAULT_DEV_ROOT_TOKEN_ID", VAULT_TOKEN)
          .withEnv("VAULT_DEV_LISTEN_ADDRESS", "0.0.0.0:8200")
          .waitingFor(Wait.forHttp("/v1/sys/health").forPort(8200).forStatusCode(200));

  @Autowired private TestRestTemplate restTemplate;
  @Autowired private StaffUserRepository staffRepo;
  @Autowired private RoleRepository roleRepo;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private JwtIssuer jwtIssuer;
  @Autowired private BuildProperties buildProperties;
  @Autowired private GitProperties gitProperties;

  @BeforeAll
  static void configureAndSeedVault() throws Exception {
    System.setProperty("spring.cloud.vault.host", vault.getHost());
    System.setProperty("spring.cloud.vault.port", String.valueOf(vault.getMappedPort(8200)));
    System.setProperty("spring.cloud.vault.scheme", "http");
    System.setProperty("spring.cloud.vault.authentication", "TOKEN");
    System.setProperty("spring.cloud.vault.token", VAULT_TOKEN);

    var loginResult =
        vault.execInContainer("vault", "login", "-address=http://127.0.0.1:8200", VAULT_TOKEN);
    if (loginResult.getExitCode() != 0) {
      throw new IllegalStateException("vault login failed: " + loginResult.getStderr());
    }

    testPrivateKeyPem = readTestResource("test-jwt-keys/jwt-private.pem");
    String testPublicKeyPem = readTestResource("test-jwt-keys/jwt-public.pem");

    var putResult =
        vault.execInContainer(
            "vault",
            "kv",
            "put",
            "-address=http://127.0.0.1:8200",
            "secret/subscribe-master",
            "spring.datasource.username=subscribe_master",
            "spring.datasource.password=" + DATASOURCE_PASSWORD,
            "jwt.private-key=" + testPrivateKeyPem,
            "jwt.public-key=" + testPublicKeyPem,
            "app.idempotency.hmac-secret=" + DATASOURCE_PASSWORD);
    if (putResult.getExitCode() != 0) {
      throw new IllegalStateException("vault kv put failed: " + putResult.getStderr());
    }
  }

  @AfterAll
  static void clearVaultSystemProperties() {
    System.clearProperty("spring.cloud.vault.host");
    System.clearProperty("spring.cloud.vault.port");
    System.clearProperty("spring.cloud.vault.scheme");
    System.clearProperty("spring.cloud.vault.authentication");
    System.clearProperty("spring.cloud.vault.token");
  }

  @DynamicPropertySource
  static void registerContainerProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
  }

  /** Reads a classpath resource as UTF-8 text; the same helper as {@code AuthControllerIT}'s. */
  private static String readTestResource(String classpathLocation) throws IOException {
    var resource = new ClassPathResource(classpathLocation);
    try (var inputStream = resource.getInputStream()) {
      return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  /** Saves an active staff user with a unique email and PASSWORD, using the seeded auditor role. */
  private StaffUser saveStaffUser() {
    var email = "staff-" + UUID.randomUUID() + "@example.com";
    var role = roleRepo.findByName("auditor").orElseThrow();
    return staffRepo.saveAndFlush(new StaffUser(email, passwordEncoder.encode(PASSWORD), role));
  }

  /** GETs a path on the application port, with a bearer token when one is given. */
  private ResponseEntity<String> getApp(String path, @Nullable String token) {
    var headers = new HttpHeaders();
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
  }

  /** GETs a path on the management port, with a bearer token when one is given. */
  private ResponseEntity<String> getManagement(String path, @Nullable String token) {
    var headers = new HttpHeaders();
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return restTemplate.exchange(
        "http://localhost:" + managementPort + path,
        HttpMethod.GET,
        new HttpEntity<>(headers),
        String.class);
  }

  private boolean builtFromGitCheckout() {
    return Files.exists(Path.of(".git"));
  }

  /**
   * Asserts the management chain's refusal: 403, with no {@code WWW-Authenticate} challenge (no JWT
   * chain handled the request) and no {@code Set-Cookie} (the chain is stateless).
   */
  private static void assertDeniedWithoutChallengeOrSession(ResponseEntity<String> response) {
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(response.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE)).isNull();
    assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
  }

  // Management Port Tests

  @Test
  void managementServer_runsOnItsOwnRandomPort() {
    assertThat(managementPort).isNotZero().isNotEqualTo(8081);
  }

  @Test
  void health_onManagementPort_returnsUpWithoutDetails() {
    var response = getManagement("/actuator/health", null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody())
        .isNotNull()
        .contains("\"status\":\"UP\"")
        .doesNotContain("components")
        .doesNotContain("details");
  }

  @Test
  void info_onManagementPort_showsBuildIdentity() {
    var response = getManagement("/actuator/info", null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).contains(buildProperties.getVersion());
  }

  @Test
  void info_onManagementPort_showsGitIdentity() {
    assumeTrue(builtFromGitCheckout(), "no .git: built outside a git checkout (NFR-38)");
    var response = getManagement("/actuator/info", null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody())
        .contains(gitProperties.getShortCommitId())
        .contains("\"branch\"");
  }

  @Test
  void gitProperties_containOnlyTheFourIdentityKeys() throws IOException {
    assumeTrue(builtFromGitCheckout(), "no .git: built outside a git checkout (NFR-38)");
    var resource = new ClassPathResource("git.properties");
    var props = new Properties();

    try (var in = resource.getInputStream()) {
      props.load(in);
    }

    assertThat(props.stringPropertyNames())
        .containsExactlyInAnyOrder(
            "git.branch", "git.commit.id", "git.commit.id.abbrev", "git.commit.time");
  }

  @ParameterizedTest(name = "[{index}] path={0}")
  @ValueSource(
      strings = {
        "/actuator/env",
        "/actuator/beans",
        "/actuator/configprops",
        "/actuator/loggers",
        "/actuator/heapdump",
        "/actuator/threaddump",
        "/actuator/metrics",
        "/nonsense"
      })
  void unexposedEndpoint_onManagementPort_isForbiddenWithoutCookieOrChallenge(String path) {
    assertDeniedWithoutChallengeOrSession(getManagement(path, null));
  }

  @Test
  void customerToken_onManagementPort_grantsNothingBeyondAnonymous() {
    var token = jwtIssuer.issueCustomer(UUID.randomUUID()).token();

    assertDeniedWithoutChallengeOrSession(getManagement("/actuator/env", token));

    var healthResponse = getManagement("/actuator/health", token);

    assertThat(healthResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(healthResponse.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE)).isNull();
  }

  @Test
  void staffToken_onManagementPort_grantsNothingBeyondAnonymous() {
    // A saved, active staff user, so the token would pass the staff chain's database lookup.
    // That makes the management chain, not a failed lookup, what refuses it on env.
    var staffUser = saveStaffUser();
    var token = jwtIssuer.issueStaff(staffUser.getId()).token();

    assertDeniedWithoutChallengeOrSession(getManagement("/actuator/env", token));

    var healthResponse = getManagement("/actuator/health", token);

    assertThat(healthResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(healthResponse.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE)).isNull();
  }

  @Test
  void malformedToken_onManagementHealth_isIgnored() {
    var token = "this-is-not-a-token";

    var response = getManagement("/actuator/health", token);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE)).isNull();
  }

  // App Port Tests

  @ParameterizedTest(name = "[{index}] path={0}")
  @ValueSource(strings = {"/actuator/health", "/actuator/info", "/actuator/env"})
  void noToken_onAppPortActuator_returnsUnauthorized(String path) {
    var response = getApp(path, null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(response.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE)).isNotNull();
    assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
  }

  @Test
  void customerToken_onAppPortActuator_returnsRouteNotFound() {
    var token = jwtIssuer.issueCustomer(UUID.randomUUID()).token();

    var response = getApp("/actuator/health", token);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(response.getBody()).contains(ErrorCode.ROUTE_NOT_FOUND.name());
  }

  @Test
  void staffToken_onAppPortActuator_returnsInvalidToken() {
    // 401, not 404 like the customer token: /actuator/health isn't under /api/v1/staff/**, so the
    // customer chain handles it, and its decoder accepts only the customer-api audience. The staff
    // token is refused for its audience before routing, so the request never reaches the 404.
    var token = jwtIssuer.issueStaff(saveStaffUser().getId()).token();

    var response = getApp("/actuator/health", token);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
        .contains("invalid_token");
    assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
  }

  // Secrets section

  @ParameterizedTest(name = "[{index}] path={0}")
  @ValueSource(
      strings = {
        "/actuator/health",
        "/actuator/health/liveness",
        "/actuator/health/readiness",
        "/actuator/info"
      })
  void exposedEndpoints_onManagementPort_containNoSecrets(String path) {
    var firstKeyLine =
        testPrivateKeyPem
            .lines()
            .filter(line -> !line.startsWith("-----"))
            .findFirst()
            .orElseThrow();
    var response = getManagement(path, null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).doesNotContain(testPrivateKeyPem);
    assertThat(response.getBody()).doesNotContain(firstKeyLine);
    assertThat(response.getBody()).doesNotContain(DATASOURCE_PASSWORD);
    assertThat(response.getBody()).doesNotContain(VAULT_TOKEN);
  }
}
