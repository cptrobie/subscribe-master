package com.acuity.subscribemaster.subscribe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.acuity.subscribemaster.auditlog.ActorType;
import com.acuity.subscribemaster.auditlog.AuditAction;
import com.acuity.subscribemaster.subscribe.dto.SubscriptionUpdateRequest;
import com.acuity.subscribemaster.support.EntityNotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for {@link SubscriptionService#update}, including the rule that a subscription with no
 * provider can't have its custom name cleared, since that name is its only identity.
 */
class SubscriptionServiceUpdateTest extends AbstractSubscriptionServiceTest {

  @Test
  void successfulUpdate_appliesFieldsAndRecordsAuditEvent() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var customName = "a new custom subscription name";
    var updateCustomName = "The updated custom subscription name";
    var accountIdentifier = "accountIdentifier";
    var updatedAccountIdentifier = "updated accountIdentifier";
    var amount = new BigDecimal("0.01");
    var updatedAmount = new BigDecimal("9.99");
    var currency = Currency.EUR;
    var updatedCurrency = Currency.USD;
    var billFreq = BillingFrequency.MONTHLY;
    var updatedBillFreq = BillingFrequency.WEEKLY;
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validProvider = new SubscriptionProvider("Hulu", "streaming service", null, null);
    ReflectionTestUtils.setField(validProvider, "id", UUID.randomUUID());

    var validSubscription =
        new CustomerSubscription(
            customerId,
            validProvider.getId(),
            customName,
            accountIdentifier,
            UUID.randomUUID(),
            currency,
            amount,
            billFreq,
            null,
            LocalDate.now().plusDays(7),
            SubscriptionStatus.PAUSED,
            Instant.parse("2026-01-01T00:00:00Z"));
    var subscriptionUpdateRequest =
        new SubscriptionUpdateRequest(
            updateCustomName,
            updatedAccountIdentifier,
            updatedCurrency,
            updatedAmount,
            updatedBillFreq,
            null);

    ReflectionTestUtils.setField(validSubscription, "id", subscriptionId);
    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));
    when(providerRepo.findById(validProvider.getId())).thenReturn(Optional.of(validProvider));
    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    var response =
        subscriptionSvc.update(customerId, subscriptionId, subscriptionUpdateRequest, ipAddress);

    // Assert Starts here...
    assertThat(response.providerName()).isEqualTo("Hulu");
    assertThat(response.customerId()).isEqualTo(customerId);

    // Assert/verify save results
    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getCustomName()).isEqualTo(updateCustomName);
    assertThat(saved.getAccountIdentifier()).isEqualTo(updatedAccountIdentifier);
    assertThat(saved.getAmount()).isEqualTo(updatedAmount);
    assertThat(saved.getCurrency()).isEqualTo(updatedCurrency);
    assertThat(saved.getBillingFrequency()).isEqualTo(updatedBillFreq);

    // then, that several service calls occurred
    verify(providerRepo).findById(validProvider.getId());
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_UPDATED,
            "subscription",
            saved.getId(),
            ipAddress);
  }

  @Test
  void successfulUpdate_customFrequencyAppliesBillingIntervalFieldAndRecordsAuditEvent() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "accountIdentifier";
    var amount = new BigDecimal("0.01");
    var currency = Currency.CNY;
    var billFreq = BillingFrequency.CUSTOM;
    var billIntervalDays = 7;
    var updatedBillIntervalDays = 14;
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validProvider = new SubscriptionProvider("Hulu", "streaming service", null, null);
    ReflectionTestUtils.setField(validProvider, "id", providerId);

    var validSubscription =
        new CustomerSubscription(
            customerId,
            validProvider.getId(),
            null,
            accountIdentifier,
            UUID.randomUUID(),
            currency,
            amount,
            billFreq,
            billIntervalDays,
            LocalDate.now().plusDays(7),
            SubscriptionStatus.ACTIVE,
            Instant.parse("2026-01-01T00:00:00Z"));

    var subscriptionUpdateRequest =
        new SubscriptionUpdateRequest(
            null, accountIdentifier, currency, amount, billFreq, updatedBillIntervalDays);

    ReflectionTestUtils.setField(validSubscription, "id", subscriptionId);
    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));
    when(providerRepo.findById(providerId)).thenReturn(Optional.of(validProvider));
    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    var response =
        subscriptionSvc.update(customerId, subscriptionId, subscriptionUpdateRequest, ipAddress);

    // Assert Starts here...
    assertThat(response.providerName()).isEqualTo("Hulu");
    assertThat(response.customerId()).isEqualTo(customerId);

    // Assert/verify save results
    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getBillingFrequency()).isEqualTo(BillingFrequency.CUSTOM);
    assertThat(saved.getBillingIntervalDays()).isEqualTo(updatedBillIntervalDays);

    // then, that several service calls occurred
    verify(providerRepo).findById(providerId);
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_UPDATED,
            "subscription",
            saved.getId(),
            ipAddress);
  }

  @Test
  void successfulUpdate_clearingCustomNameWithProviderOnFile_clearsNameAndRecordsAuditEvent() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "account id field";
    var amount = new BigDecimal("9.99");
    var currency = Currency.USD;
    var billFreq = BillingFrequency.ANNUAL;
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validProvider = new SubscriptionProvider("Hulu", "streaming service", null, null);
    ReflectionTestUtils.setField(validProvider, "id", providerId);

    // provider-based subscription with a custom label
    var validSubscription =
        new CustomerSubscription(
            customerId,
            providerId,
            "my custom subscription",
            accountIdentifier,
            UUID.randomUUID(),
            currency,
            amount,
            billFreq,
            null,
            LocalDate.now().plusDays(7),
            SubscriptionStatus.ACTIVE,
            Instant.parse("2026-01-01T00:00:00Z"));
    ReflectionTestUtils.setField(validSubscription, "id", subscriptionId);

    var clearingRequest =
        new SubscriptionUpdateRequest(
            null, // This is the updated field
            accountIdentifier, // Unchanged
            currency, // Unchanged
            amount, // Unchanged
            billFreq, // Unchanged
            null);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));
    when(providerRepo.findById(providerId)).thenReturn(Optional.of(validProvider));
    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    // Act
    var response = subscriptionSvc.update(customerId, subscriptionId, clearingRequest, ipAddress);

    // Assert Starts here...
    assertThat(response.providerName()).isEqualTo("Hulu");
    assertThat(response.customerId()).isEqualTo(customerId);

    // Assert/verify save results
    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getCustomName()).isNull();

    verify(providerRepo).findById(providerId);
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_UPDATED,
            "subscription",
            saved.getId(),
            ipAddress);
  }

  @Test
  void
      successfulUpdate_renamingCustomNameWithNullProviderAppliesCustomNameChangeAndRecordsAuditEvent() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var customName = "initial Custom Name";
    var updatedCustomName = "a new custom name";
    var accountIdentifier = "account id field";
    var amount = new BigDecimal("9.99");
    var currency = Currency.USD;
    var billFreq = BillingFrequency.ANNUAL;
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    //  No provider but has custom name
    var validSubscription =
        new CustomerSubscription(
            customerId,
            null,
            customName,
            accountIdentifier,
            UUID.randomUUID(),
            currency,
            amount,
            billFreq,
            null,
            LocalDate.now().plusDays(7),
            SubscriptionStatus.ACTIVE,
            Instant.parse("2026-01-01T00:00:00Z"));
    ReflectionTestUtils.setField(validSubscription, "id", subscriptionId);

    var validUpdateRequest =
        new SubscriptionUpdateRequest(
            updatedCustomName, // This is the updated field
            accountIdentifier, // Unchanged
            currency, // Unchanged
            amount, // Unchanged
            billFreq, // Unchanged
            null);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(validSubscription));
    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    // Act
    var response =
        subscriptionSvc.update(customerId, subscriptionId, validUpdateRequest, ipAddress);

    // Assert Starts here...
    assertThat(response.providerName()).isNull();
    assertThat(response.customerId()).isEqualTo(customerId);

    // Assert/verify save results
    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getCustomName()).isEqualTo(updatedCustomName);

    verify(subscriptionRepo).findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId);
    verifyNoInteractions(providerRepo);
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_UPDATED,
            "subscription",
            saved.getId(),
            ipAddress);
  }

  @Test
  void rejected_updateInvalidSubscriptionId_returnsEntityNotFoundException() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID(); // invalid for this test case
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var updateRequest =
        new SubscriptionUpdateRequest(
            "a custom name",
            "accountIdentifier",
            Currency.USD,
            new BigDecimal("9.99"),
            BillingFrequency.MONTHLY,
            null);

    // Optional.empty() exercises the service's own orElseThrow, not a stubbed exception
    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.empty());

    // Act & Assert
    assertThatThrownBy(
            () -> subscriptionSvc.update(customerId, subscriptionId, updateRequest, ipAddress))
        .isInstanceOf(EntityNotFoundException.class)
        .hasMessage("Subscription not found: " + subscriptionId);

    // then verify that these service calls didn't happen
    verify(subscriptionRepo, never()).save(any());
    verifyNoInteractions(providerRepo);
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void
      rejected_updateClearingCustomNameWithNoProvider_returnsInvalidSubscriptionIdentityException() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    // custom-name-only subscription: no provider on file, so customName is its only identity
    var customOnlySubscription =
        new CustomerSubscription(
            customerId,
            null,
            "my custom subscription",
            "accountIdentifier",
            UUID.randomUUID(),
            Currency.USD,
            new BigDecimal("9.99"),
            BillingFrequency.MONTHLY,
            null,
            LocalDate.now().plusDays(7),
            SubscriptionStatus.ACTIVE,
            Instant.parse("2026-01-01T00:00:00Z"));
    ReflectionTestUtils.setField(customOnlySubscription, "id", subscriptionId);

    // the update would wipe the only identity the subscription has
    var clearingRequest =
        new SubscriptionUpdateRequest(
            null,
            "accountIdentifier",
            Currency.USD,
            new BigDecimal("9.99"),
            BillingFrequency.MONTHLY,
            null);

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.of(customOnlySubscription));

    // Act & Assert
    assertThatThrownBy(
            () -> subscriptionSvc.update(customerId, subscriptionId, clearingRequest, ipAddress))
        .isInstanceOf(InvalidSubscriptionIdentityException.class)
        .hasMessage(
            "Subscription "
                + subscriptionId
                + " has no provider on file — customName cannot be cleared");

    // the guard must fire before any mutation is persisted or audited
    assertThat(customOnlySubscription.getCustomName()).isEqualTo("my custom subscription");
    verify(subscriptionRepo, never()).save(any());
    verifyNoInteractions(providerRepo);
    verifyNoInteractions(auditLogSvc);
  }
}
