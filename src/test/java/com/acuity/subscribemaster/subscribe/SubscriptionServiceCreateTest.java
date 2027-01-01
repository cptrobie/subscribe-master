package com.acuity.subscribemaster.subscribe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.acuity.subscribemaster.auditlog.ActorType;
import com.acuity.subscribemaster.auditlog.AuditAction;
import com.acuity.subscribemaster.subscribe.dto.SubscriptionRequest;
import com.acuity.subscribemaster.support.EntityNotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Unit tests for {@link SubscriptionService#create}: subscribing through a catalog provider or with
 * a custom name, and rejecting a provider that isn't found.
 */
class SubscriptionServiceCreateTest extends AbstractSubscriptionServiceTest {

  @Test
  void successfulCreateSubscriptionViaValidProviderLookup_savesSubscriptionAndRecordsAuditEvent() {
    // Arrange
    var customerId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("0.01");
    var currency = Currency.EUR;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now().plusDays(7);
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validRequest =
        new SubscriptionRequest(
            providerId,
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate);
    var validProvider = new SubscriptionProvider("Netflix", "streaming service", null, null);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId))
        .thenReturn(Optional.of(validProvider));
    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    // Act
    var response = subscriptionSvc.create(customerId, validRequest, ipAddress);

    // Assert Starts here...
    assertThat(response.providerName()).isEqualTo("Netflix");
    assertThat(response.category()).isEqualTo("streaming service");
    assertThat(response.customerId()).isEqualTo(customerId);

    // Assert/verify save results
    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getCustomerId()).isEqualTo(customerId);
    assertThat(saved.getProviderId()).isEqualTo(providerId);
    assertThat(saved.getCustomName()).isNull();
    assertThat(saved.getCategory()).isEqualTo("streaming service");
    assertThat(saved.getAccountIdentifier()).isEqualTo(accountIdentifier);
    assertThat(saved.getAmount()).isEqualTo(amount);
    assertThat(saved.getCurrency()).isEqualTo(currency);
    assertThat(saved.getBillingFrequency()).isEqualTo(billFreq);
    assertThat(saved.getNextPaymentDate()).isEqualTo(nextPayBillDate);
    assertThat(saved.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);

    // then, that several service calls occurred
    verify(providerRepo).findByIdAndDeletedAtIsNull(providerId);
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_CREATED,
            "subscription",
            saved.getId(),
            ipAddress);
  }

  @Test
  void successfulCreateSubscriptionViaCustomName_savesSubscriptionAndRecordsAuditEvent() {
    // Arrange
    var customerId = UUID.randomUUID();
    var customName = "a new provider";
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("0.01");
    var currency = Currency.EUR;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now().plusDays(7);
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var validRequest =
        new SubscriptionRequest(
            null,
            customName,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate);

    when(subscriptionRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

    // Act
    var response = subscriptionSvc.create(customerId, validRequest, ipAddress);

    // Assert starts here...
    assertThat(response.providerName()).isNull();
    assertThat(response.customName()).isEqualTo(customName);
    assertThat(response.customerId()).isEqualTo(customerId);

    // Assert/verify save results
    var captor = ArgumentCaptor.forClass(CustomerSubscription.class);
    verify(subscriptionRepo).save(captor.capture());
    var saved = captor.getValue();

    assertThat(saved.getCustomerId()).isEqualTo(customerId);
    assertThat(saved.getProviderId()).isNull();
    assertThat(saved.getCustomName()).isEqualTo(customName);
    assertThat(saved.getAmount()).isEqualTo(amount);
    assertThat(saved.getCurrency()).isEqualTo(currency);
    assertThat(saved.getBillingFrequency()).isEqualTo(billFreq);
    assertThat(saved.getNextPaymentDate()).isEqualTo(nextPayBillDate);
    assertThat(saved.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);

    // then, that several service calls occurred
    verifyNoInteractions(providerRepo);
    verify(auditLogSvc)
        .recordEvent(
            ActorType.CUSTOMER,
            customerId,
            AuditAction.SUBSCRIPTION_CREATED,
            "subscription",
            saved.getId(),
            ipAddress);
  }

  @Test
  void rejected_createProviderIdPresentButNotFound_respondsWithEntityNotFoundException() {
    // Arrange
    var customerId = UUID.randomUUID();
    var providerId = UUID.randomUUID();
    var accountIdentifier = "accountIdentifier";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("0.01");
    var currency = Currency.EUR;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now().plusDays(7);
    var ipAddress = "127.0.0.1"; // this is MockHttpServletRequest's default value

    var invalidRequest =
        new SubscriptionRequest(
            providerId,
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount,
            billFreq,
            null,
            nextPayBillDate);

    when(providerRepo.findByIdAndDeletedAtIsNull(providerId)).thenReturn(Optional.empty());

    // Act & Assert
    assertThatThrownBy(() -> subscriptionSvc.create(customerId, invalidRequest, ipAddress))
        .isInstanceOf(EntityNotFoundException.class)
        .hasMessage("Provider not found: " + providerId);

    // then verify that these service calls didn't happen
    verify(subscriptionRepo, never()).save(any());
    verifyNoInteractions(auditLogSvc);
  }
}
