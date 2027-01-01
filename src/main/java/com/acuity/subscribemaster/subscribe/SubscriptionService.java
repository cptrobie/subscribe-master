package com.acuity.subscribemaster.subscribe;

import com.acuity.subscribemaster.auditlog.ActorType;
import com.acuity.subscribemaster.auditlog.AuditAction;
import com.acuity.subscribemaster.auditlog.AuditLogService;
import com.acuity.subscribemaster.subscribe.dto.SubscriptionRequest;
import com.acuity.subscribemaster.subscribe.dto.SubscriptionResponse;
import com.acuity.subscribemaster.subscribe.dto.SubscriptionUpdateRequest;
import com.acuity.subscribemaster.support.EntityNotFoundException;
import com.acuity.subscribemaster.support.InvalidStateTransitionException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer-facing subscription operations: create, update, read, the pause / resume / cancel
 * transitions (FR-07, FR-09), and soft delete (FR-11). Every lookup is scoped to the calling
 * customer and skips deleted subscriptions, and every write is recorded to {@code audit_logs} via
 * {@link AuditLogService}.
 *
 * <p>Resuming recalculates {@code next_payment_date} only if it is already before today, stepping
 * it forward one billing interval at a time so the original billing day is kept (FR-08; see {@code
 * design-docs/subscription_status_transitions.md}).
 */
@Service
public class SubscriptionService {

  private final CustomerSubscriptionRepository subscriptionRepo;
  private final SubscriptionProviderRepository providerRepo;
  private final AuditLogService auditLogService;

  private static final Logger logger = LoggerFactory.getLogger(SubscriptionService.class);

  public SubscriptionService(
      CustomerSubscriptionRepository subscriptionRepo,
      SubscriptionProviderRepository subscriptionProviderRepository,
      AuditLogService auditLogService) {
    this.subscriptionRepo = subscriptionRepo;
    this.providerRepo = subscriptionProviderRepository;
    this.auditLogService = auditLogService;
  }

  /**
   * Persists a new subscription for the given customer.
   *
   * <p><b>Catalog subscription</b> ({@code request.providerId()} present): the provider must be
   * active. A deactivated provider is treated exactly like one that doesn't exist, so a stale page
   * or a direct API call can't subscribe to a provider staff have withdrawn (FR-35). The provider's
   * {@code category} is copied onto the subscription as a one-time snapshot: changing the
   * provider's category later doesn't change this subscription ({@code ARCHITECTURE.md} &sect;3.3).
   * Its name is used for the response.
   *
   * <p><b>Custom subscription</b> ({@code providerId} absent): the subscription relies solely on
   * {@code customName} (validated as required in that case by {@link SubscriptionRequest}), no
   * provider lookup is performed, and {@code category} and the response's provider name are {@code
   * null}.
   *
   * <p>Only creation checks that the provider is active. The other methods work on subscriptions
   * that already exist and resolve the provider's name even after it has been deactivated.
   *
   * @param customerId the authenticated customer's ID, derived from the JWT — never client-supplied
   * @param request the validated subscription creation request
   * @param ipAddress the caller's IP address, recorded on the {@code SUBSCRIPTION_CREATED} audit
   *     row
   * @return the created subscription as a response DTO
   * @throws EntityNotFoundException if {@code request.providerId()} is present but doesn't match an
   *     active provider, whether it never existed or has been deactivated
   */
  @Transactional
  public SubscriptionResponse create(
      UUID customerId, SubscriptionRequest request, String ipAddress) {

    SubscriptionProvider provider = null;
    if (request.providerId() != null) {
      provider =
          providerRepo
              .findByIdAndDeletedAtIsNull(request.providerId())
              .orElseThrow(
                  () -> new EntityNotFoundException("Provider not found: " + request.providerId()));
    }
    var subscription =
        new CustomerSubscription(
            customerId,
            request.providerId(),
            request.customName(),
            provider != null ? provider.getCategory() : null,
            request.accountIdentifier(),
            request.paymentMethodId(),
            request.currency(),
            request.amount(),
            request.billingFrequency(),
            request.billingIntervalDays(),
            request.nextPaymentDate(),
            SubscriptionStatus.ACTIVE,
            Instant.now());
    CustomerSubscription saved = subscriptionRepo.save(subscription);

    logger.info("Subscription {} created for customer {}", saved.getId(), customerId);

    auditLogService.recordEvent(
        ActorType.CUSTOMER,
        customerId,
        AuditAction.SUBSCRIPTION_CREATED,
        "subscription",
        saved.getId(),
        ipAddress);

    return toResponse(saved, provider != null ? provider.getName() : null);
  }

  @Transactional
  public SubscriptionResponse pause(UUID customerId, UUID subscriptionId, String ipAddress) {
    var subscription =
        subscriptionRepo
            .findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId)
            .orElseThrow(
                () -> new EntityNotFoundException("Subscription not found: " + subscriptionId));

    if (subscription.getStatus() != SubscriptionStatus.ACTIVE) {
      throw new InvalidStateTransitionException("Only an Active Status can change to pause");
    }
    subscription.pause();

    var providerName = resolveProviderName(subscription.getProviderId());
    CustomerSubscription saved = subscriptionRepo.save(subscription);

    logger.info("Subscription {} paused", subscription.getId());

    auditLogService.recordEvent(
        ActorType.CUSTOMER,
        customerId,
        AuditAction.SUBSCRIPTION_PAUSED,
        "subscription",
        subscriptionId,
        ipAddress);

    return toResponse(saved, providerName);
  }

  @Transactional
  public SubscriptionResponse cancel(UUID customerId, UUID subscriptionId, String ipAddress) {
    var subscription =
        subscriptionRepo
            .findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId)
            .orElseThrow(
                () -> new EntityNotFoundException("Subscription not found: " + subscriptionId));

    if (subscription.getStatus() == SubscriptionStatus.CANCELLED) {
      throw new InvalidStateTransitionException(
          "Subscription " + subscriptionId + " is already cancelled");
    }
    subscription.cancel(Instant.now(), CancellationReason.CUSTOMER_REQUESTED);

    var providerName = resolveProviderName(subscription.getProviderId());
    CustomerSubscription saved = subscriptionRepo.save(subscription);

    logger.info("Subscription {} cancelled", subscription.getId());

    auditLogService.recordEvent(
        ActorType.CUSTOMER,
        customerId,
        AuditAction.SUBSCRIPTION_CANCELLED,
        "subscription",
        subscriptionId,
        ipAddress);

    return toResponse(saved, providerName);
  }

  @Transactional
  public SubscriptionResponse resume(UUID customerId, UUID subscriptionId, String ipAddress) {
    var subscription =
        subscriptionRepo
            .findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId)
            .orElseThrow(
                () -> new EntityNotFoundException("Subscription not found: " + subscriptionId));

    if (subscription.getStatus() != SubscriptionStatus.PAUSED) {
      throw new InvalidStateTransitionException(
          "Subscription " + subscriptionId + " can only be resumed from a paused state");
    }

    subscription.resume(calculateNextPaymentDate(subscription));

    var providerName = resolveProviderName(subscription.getProviderId());
    CustomerSubscription saved = subscriptionRepo.save(subscription);

    logger.info("Subscription {} resumed", subscription.getId());

    auditLogService.recordEvent(
        ActorType.CUSTOMER,
        customerId,
        AuditAction.SUBSCRIPTION_RESUMED,
        "subscription",
        subscriptionId,
        ipAddress);

    return toResponse(saved, providerName);
  }

  @Transactional
  public SubscriptionResponse update(
      UUID customerId, UUID subscriptionId, SubscriptionUpdateRequest request, String ipAddress) {
    var subscription =
        subscriptionRepo
            .findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId)
            .orElseThrow(
                () -> new EntityNotFoundException("Subscription not found: " + subscriptionId));

    if (request.customName() == null && subscription.getProviderId() == null) {
      throw new InvalidSubscriptionIdentityException(
          "Subscription "
              + subscriptionId
              + " has no provider on file — customName cannot be cleared");
    }

    subscription.setCustomName(request.customName());
    subscription.setAccountIdentifier(request.accountIdentifier());
    subscription.setAmount(request.amount());
    subscription.setCurrency(request.currency());
    subscription.setBillingFrequency(request.billingFrequency());
    subscription.setBillingIntervalDays(request.billingIntervalDays());

    CustomerSubscription updated = subscriptionRepo.save(subscription);

    logger.info("Subscription {} updated for customer {}", updated.getId(), customerId);

    auditLogService.recordEvent(
        ActorType.CUSTOMER,
        customerId,
        AuditAction.SUBSCRIPTION_UPDATED,
        "subscription",
        updated.getId(),
        ipAddress);

    return toResponse(updated, resolveProviderName(subscription.getProviderId()));
  }

  /**
   * Soft-deletes a cancelled subscription by setting {@code deleted_at}, and audits {@code
   * SUBSCRIPTION_DELETED} (FR-11).
   *
   * <p>Deleting only hides the subscription from the customer: the row, its {@code CANCELLED}
   * status and its payment history are kept. Afterwards every operation in this class treats it as
   * not found, including a second delete.
   *
   * @param customerId the authenticated customer's ID, derived from the JWT — never client-supplied
   * @param subscriptionId the subscription to delete
   * @param ipAddress the caller's IP address, recorded on the audit row
   * @throws EntityNotFoundException if the subscription doesn't exist, belongs to another customer,
   *     or is already deleted
   * @throws InvalidStateTransitionException if the subscription is not cancelled
   */
  @Transactional
  public void delete(UUID customerId, UUID subscriptionId, String ipAddress) {
    var subscription =
        subscriptionRepo
            .findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId)
            .orElseThrow(
                () -> new EntityNotFoundException("Subscription not found: " + subscriptionId));

    subscription.delete(Instant.now());

    // Flush before auditing: the audit row commits in its own transaction, so if @Version rejects
    // this write (409 CONCURRENT_MODIFICATION), it must fail before a false audit entry is saved.
    CustomerSubscription deleted = subscriptionRepo.saveAndFlush(subscription);

    logger.info("Subscription {} deleted for customer {}", deleted.getId(), customerId);

    auditLogService.recordEvent(
        ActorType.CUSTOMER,
        customerId,
        AuditAction.SUBSCRIPTION_DELETED,
        "subscription",
        deleted.getId(),
        ipAddress);
  }

  @Transactional(readOnly = true)
  public SubscriptionResponse getOne(UUID customerId, UUID subscriptionId) {
    CustomerSubscription subscription =
        subscriptionRepo
            .findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId)
            .orElseThrow(
                () -> new EntityNotFoundException("Subscription not found: " + subscriptionId));

    return toResponse(subscription, resolveProviderName(subscription.getProviderId()));
  }

  @Transactional(readOnly = true)
  public List<SubscriptionResponse> getAll(UUID customerId) {
    return subscriptionRepo.findByCustomerIdAndDeletedAtIsNull(customerId).stream()
        .map(s -> toResponse(s, resolveProviderName(s.getProviderId())))
        .toList();
  }

  private String resolveProviderName(UUID providerId) {
    if (providerId == null) {
      return null;
    }
    return providerRepo
        .findById(providerId)
        .map(SubscriptionProvider::getName)
        .orElseThrow(() -> new EntityNotFoundException("Provider not found: " + providerId));
  }

  private LocalDate calculateNextPaymentDate(CustomerSubscription subscription) {
    var nxtPayDte = subscription.getNextPaymentDate();

    while (nxtPayDte.isBefore(LocalDate.now())) {
      nxtPayDte =
          BillingFrequencyDateMapper.advanceBillingDateByFrequency(
              nxtPayDte, subscription.getBillingFrequency(), subscription.getBillingIntervalDays());
    }
    return nxtPayDte;
  }

  SubscriptionResponse toResponse(CustomerSubscription subscription, String providerName) {
    return new SubscriptionResponse(
        subscription.getId(),
        subscription.getCustomerId(),
        subscription.getProviderId(),
        providerName,
        subscription.getCustomName(),
        subscription.getCategory(),
        subscription.getCurrency(),
        subscription.getAmount(),
        subscription.getBillingFrequency(),
        subscription.getNextPaymentDate(),
        subscription.getStatus(),
        subscription.getCancellationReason(),
        subscription.getStartedAt());
  }
}
