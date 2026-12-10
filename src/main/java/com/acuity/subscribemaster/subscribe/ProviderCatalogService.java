package com.acuity.subscribemaster.subscribe;

import com.acuity.subscribemaster.auditlog.ActorType;
import com.acuity.subscribemaster.auditlog.AuditAction;
import com.acuity.subscribemaster.auditlog.AuditLogService;
import com.acuity.subscribemaster.subscribe.dto.ProviderRequest;
import com.acuity.subscribemaster.subscribe.dto.ProviderResponse;
import com.acuity.subscribemaster.support.EntityNotFoundException;
import com.acuity.subscribemaster.support.InvalidStateTransitionException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff management of the subscription provider catalog (FR-35): list, create, update and
 * deactivate. Permission checks happen in {@link StaffProviderController}; this service enforces
 * the catalog's own rules.
 *
 * <ul>
 *   <li><b>Unique active names.</b> No two active providers share a name. The check up front gives
 *       the usual 409; the V14 partial unique index ({@code WHERE deleted_at IS NULL}) catches a
 *       concurrent request that passes the same check, and its violation becomes the same 409.
 *   <li><b>One way to store "no value".</b> Names are stripped; blank or whitespace-only optional
 *       fields are stored as {@code null}, never {@code ""}.
 *   <li><b>Soft delete only.</b> Deactivating sets {@code deleted_at}; rows are never removed, so a
 *       subscription that references a provider is never orphaned. Deactivation is one-way.
 *   <li><b>Every change is audited</b> in the same transaction, attributed to the staff user.
 *       Updates record only the fields that changed, each as a {@code {from, to}} pair (NFR-41).
 *   <li><b>Optimistic locking.</b> {@code @Version} on {@link SubscriptionProvider} (NFR-04) turns
 *       a race between an update and a deactivate into a 409 {@code CONCURRENT_MODIFICATION},
 *       rather than letting a stale update reactivate a deactivated provider.
 * </ul>
 */
@Service
public class ProviderCatalogService {
  private final SubscriptionProviderRepository providerRepo;
  private final AuditLogService auditLogService;

  private static final Logger logger = LoggerFactory.getLogger(ProviderCatalogService.class);

  public ProviderCatalogService(
      SubscriptionProviderRepository providerRepo, AuditLogService auditLogService) {
    this.providerRepo = providerRepo;
    this.auditLogService = auditLogService;
  }

  /**
   * Returns every provider, active and deactivated. Staff see the whole catalog; a deactivated
   * provider is marked by its {@code deactivatedAt}.
   *
   * @return all providers, or an empty list if the catalog is empty
   */
  @Transactional(readOnly = true)
  public List<ProviderResponse> list() {
    return providerRepo.findAll().stream().map(this::toResponse).toList();
  }

  /**
   * Adds an active provider and audits it as {@code PROVIDER_CREATED} with {@code {name}}.
   *
   * @param staffId the staff user making the change, recorded as the audit actor
   * @param request the new provider; the name is stripped and blank optional fields become null
   * @param ipAddress the caller's address, recorded on the audit entry
   * @return the saved provider
   * @throws ProviderNameTakenException if an active provider already has the name, including one
   *     created by a concurrent request
   */
  @Transactional
  public ProviderResponse create(UUID staffId, ProviderRequest request, String ipAddress) {
    var newProviderName = request.name().strip();
    if (providerRepo.existsByNameAndDeletedAtIsNull(newProviderName)) {
      throw new ProviderNameTakenException(newProviderName);
    }

    var newCatalogProvider =
        new SubscriptionProvider(
            newProviderName,
            blankToNull(request.category()),
            blankToNull(request.logoUrl()),
            blankToNull(request.websiteUrl()));

    SubscriptionProvider savedProvider;
    try {
      savedProvider = providerRepo.saveAndFlush(newCatalogProvider);
    } catch (DataIntegrityViolationException e) {
      throw new ProviderNameTakenException(newProviderName);
    }

    logger.info("Provider {} created by staff {}", savedProvider.getId(), staffId);

    auditLogService.recordEvent(
        ActorType.STAFF,
        staffId,
        AuditAction.PROVIDER_CREATED,
        "subscription_provider",
        savedProvider.getId(),
        Map.of("name", savedProvider.getName()),
        ipAddress);

    return toResponse(savedProvider);
  }

  /**
   * Replaces an active provider's fields with the request's (a full replace, so a {@code null} or
   * blank optional field clears it). Audits {@code PROVIDER_UPDATED} with only the changed fields;
   * if nothing changed, returns the provider as is, with no save and no audit entry.
   *
   * @param staffId the staff user making the change, recorded as the audit actor
   * @param id the provider to update
   * @param request the provider's new values
   * @param ipAddress the caller's address, recorded on the audit entry
   * @return the provider after the update
   * @throws EntityNotFoundException if no active provider has this id; a deactivated provider can't
   *     be updated
   * @throws ProviderNameTakenException if another active provider already has the new name
   */
  @Transactional
  public ProviderResponse update(UUID staffId, UUID id, ProviderRequest request, String ipAddress) {
    var newName = request.name().strip();
    var newCategory = blankToNull(request.category());
    var newLogoUrl = blankToNull(request.logoUrl());
    var newWebsiteUrl = blankToNull(request.websiteUrl());

    var provider =
        providerRepo
            .findByIdAndDeletedAtIsNull(id)
            .orElseThrow(() -> new EntityNotFoundException("Provider not found: " + id));

    if (!newName.equals(provider.getName())
        && providerRepo.existsByNameAndDeletedAtIsNull(newName)) {
      throw new ProviderNameTakenException(newName);
    }

    // Determine what, if anything, to update
    var changes = new LinkedHashMap<String, Object>();
    addIfChanged(changes, "name", provider.getName(), newName);
    addIfChanged(changes, "category", provider.getCategory(), newCategory);
    addIfChanged(changes, "logoUrl", provider.getLogoUrl(), newLogoUrl);
    addIfChanged(changes, "websiteUrl", provider.getWebsiteUrl(), newWebsiteUrl);

    if (changes.isEmpty()) {
      return toResponse(provider);
    }

    provider.setName(changes.containsKey("name") ? newName : provider.getName());
    provider.setCategory(changes.containsKey("category") ? newCategory : provider.getCategory());
    provider.setLogoUrl(changes.containsKey("logoUrl") ? newLogoUrl : provider.getLogoUrl());
    provider.setWebsiteUrl(
        changes.containsKey("websiteUrl") ? newWebsiteUrl : provider.getWebsiteUrl());

    // A stale @Version throws ObjectOptimisticLockingFailureException, which isn't a
    // DataIntegrityViolationException, so it passes through to GlobalExceptionHandler as
    // 409 CONCURRENT_MODIFICATION.
    SubscriptionProvider savedProvider;
    try {
      savedProvider = providerRepo.saveAndFlush(provider);
    } catch (DataIntegrityViolationException e) {
      throw new ProviderNameTakenException(provider.getName());
    }

    logger.info("Provider {} updated by staff {}", provider.getId(), staffId);

    auditLogService.recordEvent(
        ActorType.STAFF,
        staffId,
        AuditAction.PROVIDER_UPDATED,
        "subscription_provider",
        provider.getId(),
        changes,
        ipAddress);

    return toResponse(savedProvider);
  }

  /**
   * Deactivates a provider by setting {@code deleted_at}, and audits {@code PROVIDER_DEACTIVATED}
   * with no details. Its name becomes free for a new provider. There is no reactivation.
   *
   * @param staffId the staff user making the change, recorded as the audit actor
   * @param id the provider to deactivate
   * @param ipAddress the caller's address, recorded on the audit entry
   * @return the deactivated provider
   * @throws EntityNotFoundException if no provider has this id
   * @throws InvalidStateTransitionException if the provider is already deactivated
   */
  @Transactional
  public ProviderResponse deactivate(UUID staffId, UUID id, String ipAddress) {
    var provider =
        providerRepo
            .findById(id)
            .orElseThrow(() -> new EntityNotFoundException("Provider not found: " + id));

    if (provider.getDeletedAt() != null) {
      throw new InvalidStateTransitionException("Provider " + id + " is already deactivated");
    }

    provider.setDeletedAt(Instant.now());

    // The check above reads a snapshot: if another request deactivated or updated the provider
    // since, @Version fails this write with 409 CONCURRENT_MODIFICATION.
    var savedProvider = providerRepo.saveAndFlush(provider);

    logger.info("Provider {} deactivated by staff {}", savedProvider.getId(), staffId);

    auditLogService.recordEvent(
        ActorType.STAFF,
        staffId,
        AuditAction.PROVIDER_DEACTIVATED,
        "subscription_provider",
        savedProvider.getId(),
        null,
        ipAddress);

    return toResponse(savedProvider);
  }

  /**
   * Strips {@code value}; returns {@code null} if it is null or blank, so "no value" is stored one
   * way.
   */
  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }

  private static void addIfChanged(
      Map<String, Object> changes, String field, Object from, Object to) {
    if (!Objects.equals(from, to)) {
      var change = new LinkedHashMap<String, Object>(); // values can be null, so not Map.of
      change.put("from", from);
      change.put("to", to);
      changes.put(field, change);
    }
  }

  /** Maps the entity to its API shape; {@code deleted_at} is exposed as {@code deactivatedAt}. */
  ProviderResponse toResponse(SubscriptionProvider p) {
    return new ProviderResponse(
        p.getId(),
        p.getName(),
        p.getCategory(),
        p.getLogoUrl(),
        p.getWebsiteUrl(),
        p.getDeletedAt(),
        p.getCreatedAt(),
        p.getUpdatedAt());
  }
}
