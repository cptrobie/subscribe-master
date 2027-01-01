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
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for {@link SubscriptionService#pause}, {@link SubscriptionService#cancel} and {@link
 * SubscriptionService#resume} (FR-09), including the {@code next_payment_date} recalculation on
 * resume (FR-08). A rejected transition must neither save nor audit anything.
 */
class SubscriptionServiceStatusTransitionTest extends AbstractSubscriptionServiceTest {

  @Test
  void successfulPauseFromActiveSubscription_setsPausedStatusAndRecordsAuditEvent() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerName = "AppleTv";
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("1.99");
    var currency = Currency.GBP;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now();
    var status = SubscriptionStatus.ACTIVE;
    var startedAt = Instant.parse("2026-06-01T00:00:00Z");
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validProvider = new SubscriptionProvider(providerName, "streaming service", null, null);
    ReflectionTestUtils.setField(validProvider, "id", UUID.randomUUID());

    var validSubscription =
        new CustomerSubscription(
            customerId,
            validProvider.getId(),
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate,
            status,
            startedAt);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));
    when(providerRepo.findById(validProvider.getId())).thenReturn(Optional.of(validProvider));
    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    // Act
    var response = subscriptionSvc.pause(customerId, subscriptionId, ipAddress);

    // Assert Starts here...
    assertThat(response.providerName()).isEqualTo("AppleTv");
    assertThat(response.category()).isNull();
    assertThat(response.customerId()).isEqualTo(customerId);

    // Assert/verify save results -- pause() only ever touches status, and per its documented
    // contract must leave nextPaymentDate untouched; the other fields are unrelated to pause's
    // own behavior and were already proven correct by the create() tests.
    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getStatus()).isEqualTo(SubscriptionStatus.PAUSED);
    assertThat(saved.getNextPaymentDate()).isEqualTo(nextPayBillDate);

    // then, that several service calls occurred
    verify(subscriptionRepo).findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId);
    verify(providerRepo).findById(validProvider.getId());
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_PAUSED,
            "subscription",
            subscriptionId,
            ipAddress);
  }

  @Test
  void successfulCancelFromPauseSubscription_setsCancelledStatusAndRecordsAuditEvent() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerName = "AppleTv";
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("1.99");
    var currency = Currency.GBP;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now();
    var status = SubscriptionStatus.PAUSED;
    var startedAt = Instant.parse("2026-06-01T00:00:00Z");
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validProvider = new SubscriptionProvider(providerName, "streaming service", null, null);
    ReflectionTestUtils.setField(validProvider, "id", UUID.randomUUID());

    var validSubscription =
        new CustomerSubscription(
            customerId,
            validProvider.getId(),
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate,
            status,
            startedAt);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));
    when(providerRepo.findById(validProvider.getId())).thenReturn(Optional.of(validProvider));
    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    // Act
    var response = subscriptionSvc.cancel(customerId, subscriptionId, ipAddress);

    // Assert Starts here...
    assertThat(response.providerName()).isEqualTo("AppleTv");
    assertThat(response.category()).isNull();
    assertThat(response.customerId()).isEqualTo(customerId);

    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getStatus()).isEqualTo(SubscriptionStatus.CANCELLED);
    assertThat(saved.getNextPaymentDate()).isNull();
    assertThat(saved.getCancellationReason()).isEqualTo(CancellationReason.CUSTOMER_REQUESTED);

    // then, that several service calls occurred
    verify(subscriptionRepo).findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId);
    verify(providerRepo).findById(validProvider.getId());
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_CANCELLED,
            "subscription",
            subscriptionId,
            ipAddress);
  }

  @Test
  void successfulResumeFromPauseSubscription_setsActiveStatusAndRecordsAuditEvent() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerName = "AppleTv";
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("1.99");
    var currency = Currency.GBP;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now();
    var status = SubscriptionStatus.PAUSED;
    var startedAt = Instant.parse("2026-06-01T00:00:00Z");
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validProvider = new SubscriptionProvider(providerName, "streaming service", null, null);
    ReflectionTestUtils.setField(validProvider, "id", UUID.randomUUID());

    var validSubscription =
        new CustomerSubscription(
            customerId,
            validProvider.getId(),
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate,
            status,
            startedAt);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));
    when(providerRepo.findById(validProvider.getId())).thenReturn(Optional.of(validProvider));
    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    // Act
    var response = subscriptionSvc.resume(customerId, subscriptionId, ipAddress);

    // Assert Starts here...
    assertThat(response.providerName()).isEqualTo("AppleTv");
    assertThat(response.category()).isNull();
    assertThat(response.customerId()).isEqualTo(customerId);

    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(saved.getNextPaymentDate()).isEqualTo(nextPayBillDate);
    assertThat(saved.getCancellationReason()).isNull();

    // then, that several service calls occurred
    verify(subscriptionRepo).findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId);
    verify(providerRepo).findById(validProvider.getId());
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_RESUMED,
            "subscription",
            subscriptionId,
            ipAddress);
  }

  @Test
  void successfulResumeFromPauseSubscription_withMissedCycle_advancesNextPaymentDate() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerName = "AppleTv";
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("1.99");
    var currency = Currency.GBP;
    var billFreq = BillingFrequency.MONTHLY;
    // nine missed monthly cycles: resume() must step past all of them, not just one
    var nextPayBillDate = LocalDate.now().minusMonths(9);
    var status = SubscriptionStatus.PAUSED;
    var startedAt = Instant.parse("2026-06-01T00:00:00Z");
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validProvider = new SubscriptionProvider(providerName, "streaming service", null, null);
    ReflectionTestUtils.setField(validProvider, "id", UUID.randomUUID());

    var validSubscription =
        new CustomerSubscription(
            customerId,
            validProvider.getId(),
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate,
            status,
            startedAt);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));
    when(providerRepo.findById(validProvider.getId())).thenReturn(Optional.of(validProvider));
    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    // Act
    var response = subscriptionSvc.resume(customerId, subscriptionId, ipAddress);

    // Assert Starts here...
    assertThat(response.providerName()).isEqualTo("AppleTv");
    assertThat(response.category()).isNull();
    assertThat(response.customerId()).isEqualTo(customerId);

    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(saved.getNextPaymentDate()).isAfterOrEqualTo(LocalDate.now());
    assertThat(saved.getCancellationReason()).isNull();

    // then, that several service calls occurred
    verify(subscriptionRepo).findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId);
    verify(providerRepo).findById(validProvider.getId());
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_RESUMED,
            "subscription",
            subscriptionId,
            ipAddress);
  }

  @Test
  void rejected_pauseAlreadyPausedSubscription_returnsInvalidStateTransitionException() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("1.99");
    var currency = Currency.GBP;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now();
    var status = SubscriptionStatus.PAUSED;
    var startedAt = Instant.parse("2026-06-01T00:00:00Z");
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validSubscription =
        new CustomerSubscription(
            customerId,
            providerId,
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate,
            status,
            startedAt);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));

    // Act & Assert
    assertThatThrownBy(() -> subscriptionSvc.pause(customerId, subscriptionId, ipAddress))
        .isInstanceOf(InvalidStateTransitionException.class)
        .hasMessage("Only an Active Status can change to pause");

    // then verify that these service calls didn't happen
    verify(providerRepo, never()).findById(any());
    verify(subscriptionRepo, never()).save(any());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void rejected_cancelAlreadyCancelledSubscription_returnsInvalidStateTransitionException() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("1.99");
    var currency = Currency.GBP;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now();
    var status = SubscriptionStatus.CANCELLED;
    var startedAt = Instant.parse("2026-06-01T00:00:00Z");
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validSubscription =
        new CustomerSubscription(
            customerId,
            providerId,
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate,
            status,
            startedAt);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));

    // Act & Assert
    assertThatThrownBy(() -> subscriptionSvc.cancel(customerId, subscriptionId, ipAddress))
        .isInstanceOf(InvalidStateTransitionException.class)
        .hasMessage("Subscription " + subscriptionId + " is already cancelled");

    // then verify that these service calls didn't happen
    verify(providerRepo, never()).findById(any());
    verify(subscriptionRepo, never()).save(any());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void rejected_resumeAlreadyActiveSubscription_returnsInvalidStateTransitionException() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("1.99");
    var currency = Currency.GBP;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now();
    var status = SubscriptionStatus.ACTIVE;
    var startedAt = Instant.parse("2026-06-01T00:00:00Z");
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validSubscription =
        new CustomerSubscription(
            customerId,
            providerId,
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate,
            status,
            startedAt);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));

    // Act & Assert
    assertThatThrownBy(() -> subscriptionSvc.resume(customerId, subscriptionId, ipAddress))
        .isInstanceOf(InvalidStateTransitionException.class)
        .hasMessage("Subscription " + subscriptionId + " can only be resumed from a paused state");

    // then verify that these service calls didn't happen
    verify(providerRepo, never()).findById(any());
    verify(subscriptionRepo, never()).save(any());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void rejected_pauseInvalidSubscriptionId_returnsEntityNotFoundException() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID(); // invalid for this test case
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.empty());

    // Act & Assert
    assertThatThrownBy(() -> subscriptionSvc.pause(customerId, subscriptionId, ipAddress))
        .isInstanceOf(EntityNotFoundException.class)
        .hasMessage("Subscription not found: " + subscriptionId);

    // then verify that these service calls didn't happen
    verify(providerRepo, never()).findById(any());
    verify(subscriptionRepo, never()).save(any());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void rejected_cancelInvalidSubscriptionId_returnsEntityNotFoundException() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID(); // invalid for this test case
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.empty());

    // Act & Assert
    assertThatThrownBy(() -> subscriptionSvc.cancel(customerId, subscriptionId, ipAddress))
        .isInstanceOf(EntityNotFoundException.class)
        .hasMessage("Subscription not found: " + subscriptionId);

    // then verify that these service calls didn't happen
    verify(providerRepo, never()).findById(any());
    verify(subscriptionRepo, never()).save(any());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void rejected_resumeInvalidSubscriptionId_returnsEntityNotFoundException() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID(); // invalid for this test case
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.empty());

    // Act & Assert
    assertThatThrownBy(() -> subscriptionSvc.resume(customerId, subscriptionId, ipAddress))
        .isInstanceOf(EntityNotFoundException.class)
        .hasMessage("Subscription not found: " + subscriptionId);

    // then verify that these service calls didn't happen
    verify(providerRepo, never()).findById(any());
    verify(subscriptionRepo, never()).save(any());
    verifyNoInteractions(auditLogSvc);
  }
}
