package com.acuity.subscribemaster.subscribe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.acuity.subscribemaster.auditlog.ActorType;
import com.acuity.subscribemaster.auditlog.AuditAction;
import com.acuity.subscribemaster.support.EntityNotFoundException;
import com.acuity.subscribemaster.support.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for {@link SubscriptionService#delete} (FR-11): only a cancelled subscription can be
 * deleted, and deleting sets {@code deletedAt} without changing the status.
 *
 * <p>A delete that fails, whether rejected or lost to a concurrent change, must not be audited. The
 * audit row commits in its own transaction, so it would outlive the rolled-back delete.
 */
class SubscriptionServiceDeleteTest extends AbstractSubscriptionServiceTest {

  @Test
  void successfulDeleteSubscription_setsDeletedAtStatusRemainsCancelledAndRecordsAuditEvent() {
    // Arrange
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "accountIdentifier";
    var amount = new BigDecimal("0.01");
    var currency = Currency.USD;
    var billFreq = BillingFrequency.MONTHLY;
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value
    var validSubscription =
        new CustomerSubscription(
            customerId,
            providerId,
            null,
            accountIdentifier,
            UUID.randomUUID(),
            currency,
            amount,
            billFreq,
            null,
            null,
            SubscriptionStatus.CANCELLED,
            Instant.parse("2026-01-01T00:00:00Z"));
    ReflectionTestUtils.setField(validSubscription, "id", subscriptionId);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));
    when(subscriptionRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

    // Act
    subscriptionSvc.delete(customerId, subscriptionId, ipAddress);

    // Assert/verify save results
    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).saveAndFlush(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getStatus()).isEqualTo(SubscriptionStatus.CANCELLED);
    assertThat(saved.getDeletedAt()).isNotNull();

    verify(subscriptionRepo).findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId);
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_DELETED,
            "subscription",
            saved.getId(),
            ipAddress);
  }

  @ParameterizedTest
  @EnumSource(value = SubscriptionStatus.class, names = "CANCELLED", mode = EnumSource.Mode.EXCLUDE)
  void rejected_deleteNotCancelledSubscription_returnsInvalidStateTransitionException(
      SubscriptionStatus status) {
    // Arrange
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "accountIdentifier";
    var amount = new BigDecimal("0.01");
    var currency = Currency.USD;
    var billFreq = BillingFrequency.MONTHLY;
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value
    var validSubscription =
        new CustomerSubscription(
            customerId,
            providerId,
            null,
            accountIdentifier,
            UUID.randomUUID(),
            currency,
            amount,
            billFreq,
            null,
            null,
            status, // passed in param
            Instant.parse("2026-01-01T00:00:00Z"));
    ReflectionTestUtils.setField(validSubscription, "id", subscriptionId);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));

    // Act
    assertThatThrownBy(() -> subscriptionSvc.delete(customerId, subscriptionId, ipAddress))
        .isInstanceOf(InvalidStateTransitionException.class)
        .hasMessage("Only a cancelled subscription can be deleted; cancel it first");

    // Assert
    assertThat(validSubscription.getDeletedAt()).isNull();
    assertThat(validSubscription.getStatus()).isEqualTo(status);
    verify(subscriptionRepo, never()).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void rejected_invalidSubscriptionToDelete_returnsEntityNotFoundException() {
    // Arrange
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.empty());

    // Act
    assertThatThrownBy(() -> subscriptionSvc.delete(customerId, subscriptionId, ipAddress))
        .isInstanceOf(EntityNotFoundException.class)
        .hasMessage("Subscription not found: " + subscriptionId);

    // Assert
    verify(subscriptionRepo, never()).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void
      rejected_deleteLosesRaceToConcurrentChange_throwsOptimisticLockingFailureAndRecordsNoAuditEvent() {
    // Arrange
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "accountIdentifier";
    var amount = new BigDecimal("0.01");
    var currency = Currency.USD;
    var billFreq = BillingFrequency.MONTHLY;
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value
    var validSubscription =
        new CustomerSubscription(
            customerId,
            providerId,
            null,
            accountIdentifier,
            UUID.randomUUID(),
            currency,
            amount,
            billFreq,
            null,
            null,
            SubscriptionStatus.CANCELLED,
            Instant.parse("2026-01-01T00:00:00Z"));
    ReflectionTestUtils.setField(validSubscription, "id", subscriptionId);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));

    when(subscriptionRepo.saveAndFlush(any()))
        .thenThrow(
            new ObjectOptimisticLockingFailureException(
                CustomerSubscription.class, subscriptionId));

    // Act
    assertThatThrownBy(() -> subscriptionSvc.delete(customerId, subscriptionId, ipAddress))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);

    // Assert
    verify(subscriptionRepo).saveAndFlush(any());
    verifyNoInteractions(auditLogSvc);
  }
}
