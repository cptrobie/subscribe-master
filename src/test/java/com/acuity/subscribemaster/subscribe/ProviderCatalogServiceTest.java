package com.acuity.subscribemaster.subscribe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.acuity.subscribemaster.auditlog.ActorType;
import com.acuity.subscribemaster.auditlog.AuditAction;
import com.acuity.subscribemaster.auditlog.AuditLogService;
import com.acuity.subscribemaster.subscribe.dto.ProviderRequest;
import com.acuity.subscribemaster.support.EntityNotFoundException;
import com.acuity.subscribemaster.support.InvalidStateTransitionException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for {@link ProviderCatalogService} (FR-35): the repository and {@link AuditLogService}
 * are mocks, so these cover the service's own rules -- name stripping, the active-name check and
 * its race fallback, blank optional fields stored as {@code null}, the changed-fields-only audit
 * {@code details} (NFR-41), the deactivate state guard, and a stale {@code @Version} passing
 * through unaudited (NFR-04).
 *
 * <p>Permissions, the V14 partial unique index, timestamps and persisted audit rows need the real
 * stack and are covered by {@code StaffProviderApiIT}.
 */
@ExtendWith(MockitoExtension.class)
class ProviderCatalogServiceTest {
  private static final String IP_ADDRESS = "203.0.113.7";

  @Mock private SubscriptionProviderRepository providerRepo;
  @Mock private AuditLogService auditLogSvc;
  @Captor private ArgumentCaptor<Map<String, Object>> detailsCaptor;

  private ProviderCatalogService providerCatalogSvc;
  private UUID staffId;

  @BeforeEach
  void setUp() {
    providerCatalogSvc = new ProviderCatalogService(providerRepo, auditLogSvc);
    staffId = UUID.randomUUID();
  }

  // GET list()

  @Test
  void list_returnsActiveAndDeactivatedProviders() {
    var providerId1 = UUID.randomUUID();
    var providerName1 = "Netflix";
    var activeProvider = provider(providerId1, providerName1, null, null, null);

    var providerId2 = UUID.randomUUID();
    var providerName2 = "AppleTv";
    var deactivatedAt = Instant.parse("2026-11-01T00:00:00Z");
    var deactivatedProvider = provider(providerId2, providerName2, null, null, null);
    deactivatedProvider.setDeletedAt(deactivatedAt);

    when(providerRepo.findAll()).thenReturn(List.of(activeProvider, deactivatedProvider));

    var response = providerCatalogSvc.list();

    assertThat(response).hasSize(2);
    assertThat(response.get(0).id()).isEqualTo(providerId1);
    assertThat(response.get(0).name()).isEqualTo(providerName1);
    assertThat(response.get(0).deactivatedAt()).isNull();
    assertThat(response.get(1).id()).isEqualTo(providerId2);
    assertThat(response.get(1).name()).isEqualTo(providerName2);
    assertThat(response.get(1).deactivatedAt()).isEqualTo(deactivatedAt);

    verify(providerRepo).findAll();
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void list_emptyCatalog_returnsEmptyList() {
    when(providerRepo.findAll()).thenReturn(List.of());

    var response = providerCatalogSvc.list();

    assertThat(response).isEmpty();

    verify(providerRepo).findAll();
    verifyNoInteractions(auditLogSvc);
  }

  // POST create()

  @Test
  void acceptsNewName_savesProviderAndAuditsCreation() {
    var providerId = UUID.randomUUID();
    var providerName = "Netflix";
    var providerCategory = "streaming service";
    var providerLogoUrl = "http://www.netflix.com/logo.png";
    var providerWebsiteUrl = "http://www.netflix.com";
    var validRequest =
        new ProviderRequest(providerName, providerCategory, providerLogoUrl, providerWebsiteUrl);

    when(providerRepo.existsByNameAndDeletedAtIsNull(providerName)).thenReturn(false);
    stubSaveAssigningId(providerId);

    var response = providerCatalogSvc.create(staffId, validRequest, IP_ADDRESS);

    assertThat(response.id()).isEqualTo(providerId);
    assertThat(response.name()).isEqualTo(providerName);
    assertThat(response.category()).isEqualTo(providerCategory);
    assertThat(response.logoUrl()).isEqualTo(providerLogoUrl);
    assertThat(response.websiteUrl()).isEqualTo(providerWebsiteUrl);
    assertThat(response.deactivatedAt()).isNull();

    verify(providerRepo).existsByNameAndDeletedAtIsNull(providerName);
    verify(providerRepo).saveAndFlush(any(SubscriptionProvider.class));
    verifyCreateAudited(providerId, providerName);
  }

  @Test
  void acceptsNameWithSurroundingSpaces_stripsBeforeCheckAndSave() {
    var providerId = UUID.randomUUID();
    var providerName = "  Spotify  ";
    var providerCategory = "  music  ";
    var providerLogoUrl = "http://www.spotify.com/logo.png";
    var providerWebsiteUrl = "http://www.spotify.com";
    var validRequest =
        new ProviderRequest(providerName, providerCategory, providerLogoUrl, providerWebsiteUrl);

    when(providerRepo.existsByNameAndDeletedAtIsNull(providerName.strip())).thenReturn(false);
    stubSaveAssigningId(providerId);

    var response = providerCatalogSvc.create(staffId, validRequest, IP_ADDRESS);

    assertThat(response.id()).isEqualTo(providerId);
    assertThat(response.name()).isEqualTo(providerName.strip());
    assertThat(response.category()).isEqualTo(providerCategory.strip());
    assertThat(response.logoUrl()).isEqualTo(providerLogoUrl);
    assertThat(response.websiteUrl()).isEqualTo(providerWebsiteUrl);

    verify(providerRepo).existsByNameAndDeletedAtIsNull(providerName.strip());
    verify(providerRepo).saveAndFlush(any(SubscriptionProvider.class));
    verifyCreateAudited(providerId, providerName.strip());
  }

  @Test
  void acceptsNullCategory_savesNullCategory() {
    var providerId = UUID.randomUUID();
    var providerName = "Netflix";
    var providerLogoUrl = "http://www.netflix.com/logo.png";
    var providerWebsiteUrl = "http://www.netflix.com";
    var validRequest = new ProviderRequest(providerName, null, providerLogoUrl, providerWebsiteUrl);

    when(providerRepo.existsByNameAndDeletedAtIsNull(providerName)).thenReturn(false);
    stubSaveAssigningId(providerId);

    var response = providerCatalogSvc.create(staffId, validRequest, IP_ADDRESS);

    assertThat(response.id()).isEqualTo(providerId);
    assertThat(response.name()).isEqualTo(providerName);
    assertThat(response.category()).isNull();
    assertThat(response.logoUrl()).isEqualTo(providerLogoUrl);
    assertThat(response.websiteUrl()).isEqualTo(providerWebsiteUrl);

    verify(providerRepo).existsByNameAndDeletedAtIsNull(providerName);
    verify(providerRepo).saveAndFlush(any(SubscriptionProvider.class));
    verifyCreateAudited(providerId, providerName);
  }

  /** Blank (empty or whitespace-only) optional fields are stored as {@code null}, never "". */
  @Test
  void acceptsBlankOptionalFields_savesNulls() {
    var providerId = UUID.randomUUID();
    var providerName = "Netflix";
    var validRequest = new ProviderRequest(providerName, "    ", "", "\t");

    when(providerRepo.existsByNameAndDeletedAtIsNull(providerName)).thenReturn(false);
    stubSaveAssigningId(providerId);

    var response = providerCatalogSvc.create(staffId, validRequest, IP_ADDRESS);

    assertThat(response.id()).isEqualTo(providerId);
    assertThat(response.name()).isEqualTo(providerName);
    assertThat(response.category()).isNull();
    assertThat(response.logoUrl()).isNull();
    assertThat(response.websiteUrl()).isNull();

    verify(providerRepo).existsByNameAndDeletedAtIsNull(providerName);
    verify(providerRepo).saveAndFlush(any(SubscriptionProvider.class));
    verifyCreateAudited(providerId, providerName);
  }

  @Test
  void rejected_activeNameTaken_throwsProviderNameTaken() {
    var providerName = "Netflix";
    var validRequest = new ProviderRequest(providerName, null, null, null);

    when(providerRepo.existsByNameAndDeletedAtIsNull(providerName)).thenReturn(true);

    assertThatThrownBy(() -> providerCatalogSvc.create(staffId, validRequest, IP_ADDRESS))
        .isInstanceOf(ProviderNameTakenException.class)
        .hasMessage("An active provider named '" + providerName + "' already exists.");

    verify(providerRepo).existsByNameAndDeletedAtIsNull(providerName);
    verify(providerRepo, never()).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }

  /**
   * Two creates with the same name both pass the {@code exists} pre-check; the loser's insert hits
   * the V14 partial unique index, and the service maps that to the same 409 as the pre-check.
   */
  @Test
  void rejected_concurrentCreateSameName_throwsProviderNameTaken() {
    var providerName = "Netflix";
    var validRequest = new ProviderRequest(providerName, null, null, null);

    when(providerRepo.existsByNameAndDeletedAtIsNull(providerName)).thenReturn(false);
    when(providerRepo.saveAndFlush(any(SubscriptionProvider.class)))
        .thenThrow(new DataIntegrityViolationException("duplicate"));

    assertThatThrownBy(() -> providerCatalogSvc.create(staffId, validRequest, IP_ADDRESS))
        .isInstanceOf(ProviderNameTakenException.class)
        .hasMessage("An active provider named '" + providerName + "' already exists.");

    verify(providerRepo).existsByNameAndDeletedAtIsNull(providerName);
    verify(providerRepo).saveAndFlush(any(SubscriptionProvider.class));
    verifyNoInteractions(auditLogSvc);
  }

  // PUT update()

  /** {@code findByIdAndDeletedAtIsNull} hides deactivated rows, so both cases come back empty. */
  @Test
  void rejected_unknownOrDeactivatedProvider_throwsNotFound() {
    var providerId = UUID.randomUUID();
    var request = new ProviderRequest("Netflix", null, null, null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS))
        .isInstanceOf(EntityNotFoundException.class)
        .hasMessage("Provider not found: " + providerId);

    verify(providerRepo).findByIdAndDeletedAtIsNull(providerId);
    verify(providerRepo, never()).existsByNameAndDeletedAtIsNull(anyString());
    verify(providerRepo, never()).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void rejected_renameOntoActiveName_throwsProviderNameTaken() {
    var providerId = UUID.randomUUID();
    var providerNewName = "Netflix";
    var request = new ProviderRequest(providerNewName, null, null, null);
    var existing = provider(providerId, "Hulu", null, null, null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));
    when(providerRepo.existsByNameAndDeletedAtIsNull(providerNewName)).thenReturn(true);

    assertThatThrownBy(() -> providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS))
        .isInstanceOf(ProviderNameTakenException.class)
        .hasMessage("An active provider named '" + providerNewName + "' already exists.");

    assertThat(existing.getName()).isEqualTo("Hulu");
    verify(providerRepo).findByIdAndDeletedAtIsNull(providerId);
    verify(providerRepo).existsByNameAndDeletedAtIsNull(providerNewName);
    verify(providerRepo, never()).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }

  /** The update-side twin of {@link #rejected_concurrentCreateSameName_throwsProviderNameTaken}. */
  @Test
  void rejected_concurrentRenameSameName_throwsProviderNameTaken() {
    var providerId = UUID.randomUUID();
    var providerName = "Netflix";
    var request = new ProviderRequest(providerName, null, null, null);
    var existing = provider(providerId, "Hulu", null, null, null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));
    when(providerRepo.existsByNameAndDeletedAtIsNull(providerName)).thenReturn(false);
    when(providerRepo.saveAndFlush(any(SubscriptionProvider.class)))
        .thenThrow(new DataIntegrityViolationException("duplicate"));

    assertThatThrownBy(() -> providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS))
        .isInstanceOf(ProviderNameTakenException.class)
        .hasMessage("An active provider named '" + providerName + "' already exists.");

    verify(providerRepo).findByIdAndDeletedAtIsNull(providerId);
    verify(providerRepo).existsByNameAndDeletedAtIsNull(providerName);
    verify(providerRepo).saveAndFlush(any(SubscriptionProvider.class));
    verifyNoInteractions(auditLogSvc);
  }

  /**
   * A stale {@code @Version} (another request changed or deactivated the provider since it was
   * read) must pass through untouched -- not be caught as a name clash -- so GlobalExceptionHandler
   * returns 409 CONCURRENT_MODIFICATION, and nothing is audited.
   */
  @Test
  void rejected_staleVersionOnUpdate_propagatesOptimisticLockFailure() {
    var providerId = UUID.randomUUID();
    var request = new ProviderRequest("Netflix", null, null, null);
    var existing = provider(providerId, "Hulu", null, null, null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));
    when(providerRepo.existsByNameAndDeletedAtIsNull("Netflix")).thenReturn(false);
    when(providerRepo.saveAndFlush(any(SubscriptionProvider.class)))
        .thenThrow(
            new ObjectOptimisticLockingFailureException(SubscriptionProvider.class, providerId));

    assertThatThrownBy(() -> providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);

    verify(providerRepo).saveAndFlush(any(SubscriptionProvider.class));
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void acceptsRename_auditsOnlyTheNameChange() {
    var providerId = UUID.randomUUID();
    var providerName = "Netflix";
    var request = new ProviderRequest(providerName, null, null, null);
    var existing = provider(providerId, "Hulu", null, null, null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));
    when(providerRepo.existsByNameAndDeletedAtIsNull(providerName)).thenReturn(false);
    stubSaveReturnsArgument();

    var response = providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS);

    assertThat(response.id()).isEqualTo(providerId);
    assertThat(response.name()).isEqualTo(providerName);
    assertThat(response.category()).isNull();
    assertThat(response.logoUrl()).isNull();
    assertThat(response.websiteUrl()).isNull();
    assertThat(existing.getName()).isEqualTo(providerName);

    verify(providerRepo).findByIdAndDeletedAtIsNull(providerId);
    verify(providerRepo).existsByNameAndDeletedAtIsNull(providerName);
    verify(providerRepo).saveAndFlush(existing);
    assertThat(verifyUpdateAudited(providerId))
        .isEqualTo(Map.of("name", fromTo("Hulu", providerName)));
  }

  /** {@code details} must carry a real {@code null} as {@code from}, not the string "null". */
  @Test
  void acceptsCategoryFromNull_auditsNullAsFrom() {
    var providerId = UUID.randomUUID();
    var providerName = "Netflix";
    var newCategory = "streaming service";
    var request = new ProviderRequest(providerName, newCategory, null, null);
    var existing = provider(providerId, providerName, null, null, null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));
    stubSaveReturnsArgument();

    var response = providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS);

    assertThat(response.id()).isEqualTo(providerId);
    assertThat(response.category()).isEqualTo(newCategory);
    assertThat(existing.getCategory()).isEqualTo(newCategory);

    verify(providerRepo).saveAndFlush(existing);
    assertThat(verifyUpdateAudited(providerId))
        .isEqualTo(Map.of("category", fromTo(null, newCategory)));
  }

  /** {@code details} lists changed fields in a fixed order: name, category, logoUrl, websiteUrl. */
  @Test
  void acceptsAllFieldsChanged_auditsAllFourInOrder() {
    var providerId = UUID.randomUUID();
    var existing =
        provider(
            providerId, "Hulu", "video", "http://www.hulu.com/logo.png", "http://www.hulu.com");
    var request =
        new ProviderRequest(
            "Netflix",
            "streaming service",
            "http://www.netflix.com/logo.png",
            "http://www.netflix.com");

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));
    when(providerRepo.existsByNameAndDeletedAtIsNull("Netflix")).thenReturn(false);
    stubSaveReturnsArgument();

    var response = providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS);

    assertThat(response.name()).isEqualTo("Netflix");
    assertThat(response.category()).isEqualTo("streaming service");
    assertThat(response.logoUrl()).isEqualTo("http://www.netflix.com/logo.png");
    assertThat(response.websiteUrl()).isEqualTo("http://www.netflix.com");

    var details = verifyUpdateAudited(providerId);
    assertThat(details.keySet()).containsExactly("name", "category", "logoUrl", "websiteUrl");
    assertThat(details)
        .containsEntry("name", fromTo("Hulu", "Netflix"))
        .containsEntry("category", fromTo("video", "streaming service"))
        .containsEntry(
            "logoUrl", fromTo("http://www.hulu.com/logo.png", "http://www.netflix.com/logo.png"))
        .containsEntry("websiteUrl", fromTo("http://www.hulu.com", "http://www.netflix.com"));
  }

  /** Keeping the name must not trip the name-taken check against the provider itself. */
  @Test
  void acceptsUnchangedName_skipsNameTakenCheck() {
    var providerId = UUID.randomUUID();
    var existing = provider(providerId, "Netflix", "video", null, null);
    var request = new ProviderRequest("Netflix", "streaming service", null, null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));
    stubSaveReturnsArgument();

    var response = providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS);

    assertThat(response.name()).isEqualTo("Netflix");
    assertThat(response.category()).isEqualTo("streaming service");

    verify(providerRepo, never()).existsByNameAndDeletedAtIsNull(anyString());
    verify(providerRepo).saveAndFlush(existing);
    assertThat(verifyUpdateAudited(providerId))
        .isEqualTo(Map.of("category", fromTo("video", "streaming service")));
  }

  @Test
  void acceptsNoChanges_returnsCurrentWithoutSaveOrAudit() {
    var providerId = UUID.randomUUID();
    var existing =
        provider(providerId, "Netflix", "video", "http://www.netflix.com/logo.png", null);
    var request = new ProviderRequest("Netflix", "video", "http://www.netflix.com/logo.png", null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));

    var response = providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS);

    assertThat(response.id()).isEqualTo(providerId);
    assertThat(response.name()).isEqualTo("Netflix");
    assertThat(response.category()).isEqualTo("video");
    assertThat(response.logoUrl()).isEqualTo("http://www.netflix.com/logo.png");
    assertThat(response.websiteUrl()).isNull();

    verify(providerRepo, never()).existsByNameAndDeletedAtIsNull(anyString());
    verify(providerRepo, never()).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }

  /** The name is stripped before comparing, so padding alone is not a rename. */
  @Test
  void acceptsNameDifferingOnlyByWhitespace_treatedAsNoChange() {
    var providerId = UUID.randomUUID();
    var existing = provider(providerId, "Netflix", null, null, null);
    var request = new ProviderRequest("  Netflix  ", null, null, null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));

    var response = providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS);

    assertThat(response.name()).isEqualTo("Netflix");

    verify(providerRepo, never()).existsByNameAndDeletedAtIsNull(anyString());
    verify(providerRepo, never()).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }

  /**
   * One request covers both blank rules: a blank category over {@code null} is no change (so it is
   * absent from {@code details}), while a blank logoUrl over a value clears it to {@code null}.
   */
  @Test
  void acceptsBlankOptionalFields_storesNullAndAuditsOnlyRealChanges() {
    var providerId = UUID.randomUUID();
    var existingLogoUrl = "http://www.hulu.com/logo.png";
    var existing = provider(providerId, "Hulu", null, existingLogoUrl, "http://www.hulu.com");
    var request = new ProviderRequest("Hulu", "   ", "", "http://www.hulu.com");

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.of(existing));
    stubSaveReturnsArgument();

    var response = providerCatalogSvc.update(staffId, providerId, request, IP_ADDRESS);

    assertThat(response.category()).isNull();
    assertThat(response.logoUrl()).isNull();
    assertThat(response.websiteUrl()).isEqualTo("http://www.hulu.com");
    assertThat(existing.getCategory()).isNull();
    assertThat(existing.getLogoUrl()).isNull();

    verify(providerRepo).saveAndFlush(existing);
    assertThat(verifyUpdateAudited(providerId))
        .isEqualTo(Map.of("logoUrl", fromTo(existingLogoUrl, null)));
  }

  // POST deactivate()

  @Test
  void acceptsActiveProvider_setsDeletedAtAndAudits() {
    var providerId = UUID.randomUUID();
    var providerName = "Netflix";
    var category = "streaming service";
    var providerToDeactivate = provider(providerId, providerName, category, null, null);

    when(providerRepo.findById(providerId)).thenReturn(Optional.of(providerToDeactivate));
    stubSaveReturnsArgument();

    var before = Instant.now();
    var response = providerCatalogSvc.deactivate(staffId, providerId, IP_ADDRESS);
    var after = Instant.now();

    assertThat(response.id()).isEqualTo(providerId);
    assertThat(response.name()).isEqualTo(providerName);
    assertThat(response.category()).isEqualTo(category);
    assertThat(response.deactivatedAt()).isBetween(before, after);
    assertThat(providerToDeactivate.getDeletedAt()).isEqualTo(response.deactivatedAt());

    verify(providerRepo).findById(providerId);
    verify(providerRepo).saveAndFlush(providerToDeactivate);
    verify(auditLogSvc)
        .recordEvent(
            ActorType.STAFF,
            staffId,
            AuditAction.PROVIDER_DEACTIVATED,
            "subscription_provider",
            providerId,
            null,
            IP_ADDRESS);
  }

  @Test
  void rejected_unknownProvider_throwsNotFound() {
    var providerId = UUID.randomUUID();

    when(providerRepo.findById(providerId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> providerCatalogSvc.deactivate(staffId, providerId, IP_ADDRESS))
        .isInstanceOf(EntityNotFoundException.class)
        .hasMessage("Provider not found: " + providerId);

    verify(providerRepo).findById(providerId);
    verify(providerRepo, never()).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }

  /**
   * deactivate() loads with {@code findById} (not the active-only finder) so it can tell "already
   * deactivated" (409) apart from "never existed" (404); the original timestamp must survive.
   */
  @Test
  void rejected_alreadyDeactivated_throwsInvalidStateTransition() {
    var providerId = UUID.randomUUID();
    var originalDeactivatedAt = Instant.parse("2026-11-01T00:00:00Z");
    var deactivatedProvider = provider(providerId, "Netflix", null, null, null);
    deactivatedProvider.setDeletedAt(originalDeactivatedAt);

    when(providerRepo.findById(providerId)).thenReturn(Optional.of(deactivatedProvider));

    assertThatThrownBy(() -> providerCatalogSvc.deactivate(staffId, providerId, IP_ADDRESS))
        .isInstanceOf(InvalidStateTransitionException.class)
        .hasMessage("Provider " + providerId + " is already deactivated");

    assertThat(deactivatedProvider.getDeletedAt()).isEqualTo(originalDeactivatedAt);
    verify(providerRepo).findById(providerId);
    verify(providerRepo, never()).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }

  /**
   * The already-deactivated check above reads a snapshot. If another request deactivated or updated
   * the provider since, the save fails on {@code @Version}; the failure propagates (409
   * CONCURRENT_MODIFICATION) and no second PROVIDER_DEACTIVATED is audited.
   */
  @Test
  void rejected_staleVersionOnDeactivate_propagatesOptimisticLockFailure() {
    var providerId = UUID.randomUUID();
    var activeProvider = provider(providerId, "Netflix", null, null, null);

    when(providerRepo.findById(providerId)).thenReturn(Optional.of(activeProvider));
    when(providerRepo.saveAndFlush(any(SubscriptionProvider.class)))
        .thenThrow(
            new ObjectOptimisticLockingFailureException(SubscriptionProvider.class, providerId));

    assertThatThrownBy(() -> providerCatalogSvc.deactivate(staffId, providerId, IP_ADDRESS))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);

    verify(providerRepo).saveAndFlush(activeProvider);
    verifyNoInteractions(auditLogSvc);
  }

  // --- helpers ---------------------------------------------------------

  /**
   * An active provider as if loaded from the database. The id has no setter (the database assigns
   * it), so it is set by reflection.
   */
  private static SubscriptionProvider provider(
      UUID id, String name, String category, String logoUrl, String websiteUrl) {
    var provider = new SubscriptionProvider(name, category, logoUrl, websiteUrl);
    ReflectionTestUtils.setField(provider, "id", id);
    return provider;
  }

  /**
   * For create(): the service builds its own entity, so the stub assigns the id the database would
   * and returns that same instance.
   */
  private void stubSaveAssigningId(UUID id) {
    when(providerRepo.saveAndFlush(any(SubscriptionProvider.class)))
        .thenAnswer(
            inv -> {
              SubscriptionProvider p = inv.getArgument(0);
              ReflectionTestUtils.setField(p, "id", id);
              return p;
            });
  }

  /**
   * For update() and deactivate(): the service saves the managed entity it loaded, and a real
   * repository returns that same instance.
   */
  private void stubSaveReturnsArgument() {
    when(providerRepo.saveAndFlush(any(SubscriptionProvider.class)))
        .thenAnswer(inv -> inv.getArgument(0));
  }

  private void verifyCreateAudited(UUID providerId, String name) {
    verify(auditLogSvc)
        .recordEvent(
            ActorType.STAFF,
            staffId,
            AuditAction.PROVIDER_CREATED,
            "subscription_provider",
            providerId,
            Map.of("name", name),
            IP_ADDRESS);
  }

  /**
   * Verifies one PROVIDER_UPDATED audit for {@code providerId} and returns its {@code details}.
   * Captured rather than matched with {@code Map.of}, which rejects the {@code null} from/to values
   * these tests need.
   */
  private Map<String, Object> verifyUpdateAudited(UUID providerId) {
    verify(auditLogSvc)
        .recordEvent(
            eq(ActorType.STAFF),
            eq(staffId),
            eq(AuditAction.PROVIDER_UPDATED),
            eq("subscription_provider"),
            eq(providerId),
            detailsCaptor.capture(),
            eq(IP_ADDRESS));
    return detailsCaptor.getValue();
  }

  /** One field's entry in update {@code details}, matching the service's shape; allows nulls. */
  private static Map<String, Object> fromTo(Object from, Object to) {
    var change = new LinkedHashMap<String, Object>();
    change.put("from", from);
    change.put("to", to);
    return change;
  }
}
