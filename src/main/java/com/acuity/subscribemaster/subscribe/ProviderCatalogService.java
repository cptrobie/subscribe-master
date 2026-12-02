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

  @Transactional(readOnly = true)
  public List<ProviderResponse> list() {
    return providerRepo.findAll().stream().map(this::toResponse).toList();
  }

  @Transactional
  public ProviderResponse create(UUID staffId, ProviderRequest request, String ipAddress) {
    var newProviderName = request.name().strip();
    if (providerRepo.existsByNameAndDeletedAtIsNull(newProviderName)) {
      throw new ProviderNameTakenException(newProviderName);
    }

    var newCatalogProvider =
        new SubscriptionProvider(
            newProviderName,
            request.category() == null ? "" : request.category().strip(),
            request.logoUrl(),
            request.websiteUrl());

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

  @Transactional
  public ProviderResponse update(UUID staffId, UUID id, ProviderRequest request, String ipAddress) {
    var newName = request.name().strip();
    var newCategory = request.category() == null ? null : request.category().strip();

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
    addIfChanged(changes, "logoUrl", provider.getLogoUrl(), request.logoUrl());
    addIfChanged(changes, "websiteUrl", provider.getWebsiteUrl(), request.websiteUrl());

    if (changes.isEmpty()) {
      return toResponse(provider);
    }

    provider.setName(changes.containsKey("name") ? newName : provider.getName());
    provider.setCategory(changes.containsKey("category") ? newCategory : provider.getCategory());
    provider.setLogoUrl(changes.containsKey("logoUrl") ? request.logoUrl() : provider.getLogoUrl());
    provider.setWebsiteUrl(
        changes.containsKey("websiteUrl") ? request.websiteUrl() : provider.getWebsiteUrl());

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

  private static void addIfChanged(
      Map<String, Object> changes, String field, Object from, Object to) {
    if (!Objects.equals(from, to)) {
      var change = new LinkedHashMap<String, Object>(); // values can be null, so not Map.of
      change.put("from", from);
      change.put("to", to);
      changes.put(field, change);
    }
  }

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
