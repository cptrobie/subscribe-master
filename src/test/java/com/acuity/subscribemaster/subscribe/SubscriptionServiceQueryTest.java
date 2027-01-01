package com.acuity.subscribemaster.subscribe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.acuity.subscribemaster.support.EntityNotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for the read operations, {@link SubscriptionService#getOne} and {@link
 * SubscriptionService#getAll}: how the provider name is resolved, and that reads are never audited.
 */
class SubscriptionServiceQueryTest extends AbstractSubscriptionServiceTest {

  @Test
  void successfulGetOneUsingProvider_resolvesProviderName() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var providerName = "AmazonPrime";
    var accountIdentifier = "some random acct Id";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("1.99");
    var currency = Currency.GBP;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now();
    var status = SubscriptionStatus.ACTIVE;
    var startedAt = Instant.parse("2026-06-01T00:00:00Z");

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

    // Act
    var response = subscriptionSvc.getOne(customerId, subscriptionId);

    // Assert Starts here...
    assertThat(response.providerName()).isEqualTo(providerName);
    assertThat(response.category()).isNull();
    assertThat(response.customName()).isNull();
    assertThat(response.customerId()).isEqualTo(customerId);

    // then, that several service calls occurred
    verify(subscriptionRepo).findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId);
    verify(providerRepo).findById(validProvider.getId());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void successfulGetOneUsingCustomName_skipsProviderLookup() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();
    var customName = "local paper delivery subscription";
    var accountIdentifier = "some random acct Id";
    var paymentMethodId = UUID.randomUUID();
    var amount = new BigDecimal("1.99");
    var currency = Currency.GBP;
    var billFreq = BillingFrequency.MONTHLY;
    var nextPayBillDate = LocalDate.now();
    var status = SubscriptionStatus.ACTIVE;
    var startedAt = Instant.parse("2026-06-01T00:00:00Z");

    var validSubscription =
        new CustomerSubscription(
            customerId,
            null,
            customName,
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

    // Act
    var response = subscriptionSvc.getOne(customerId, subscriptionId);

    // Assert Starts here...
    assertThat(response.providerName()).isNull();
    assertThat(response.category()).isNull();
    assertThat(response.customName()).isEqualTo(customName);
    assertThat(response.customerId()).isEqualTo(customerId);

    // then, that several service calls occurred
    verify(subscriptionRepo).findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId);
    verifyNoInteractions(providerRepo);
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void successfulGetAll_returnsEmptySubscriptionList() {
    var customerId = UUID.randomUUID();

    when(subscriptionRepo.findByCustomerIdAndDeletedAtIsNull(customerId)).thenReturn(List.of());

    // Act
    var responses = subscriptionSvc.getAll(customerId);

    // Assert Starts here...
    assertThat(responses.size()).isEqualTo(0);

    verifyNoInteractions(providerRepo);
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void successfulGetAll_returnsProviderAndCustomNameSubscriptions() {
    var customerId = UUID.randomUUID();
    var providerName1 = "hulu";
    var customName2 = "Other Test Name";
    var accountIdentifier = "some random acct Id";
    var paymentMethodId = UUID.randomUUID();
    var nextPayBillDate = LocalDate.now();
    var startedAt = Instant.parse("2026-01-01T00:00:00Z");
    var currency = Currency.GBP;
    var amount1 = new BigDecimal("1.99");
    var amount2 = new BigDecimal("10.99");
    var billFreq = BillingFrequency.MONTHLY;
    var status1 = SubscriptionStatus.ACTIVE;
    var status2 = SubscriptionStatus.PAUSED;

    var validProvider = new SubscriptionProvider(providerName1, "streaming service", null, null);
    ReflectionTestUtils.setField(validProvider, "id", UUID.randomUUID());

    var subscription1 =
        new CustomerSubscription(
            customerId,
            validProvider.getId(),
            null,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount1,
            billFreq,
            null,
            nextPayBillDate,
            status1,
            startedAt);
    var subscription2 =
        new CustomerSubscription(
            customerId,
            null,
            customName2,
            accountIdentifier,
            paymentMethodId,
            currency,
            amount2,
            billFreq,
            null,
            nextPayBillDate,
            status2,
            startedAt);

    when(subscriptionRepo.findByCustomerIdAndDeletedAtIsNull(customerId))
        .thenReturn(List.of(subscription1, subscription2));
    when(providerRepo.findById(validProvider.getId())).thenReturn(Optional.of(validProvider));

    // Act
    var responses = subscriptionSvc.getAll(customerId);

    // Assert
    assertThat(responses).hasSize(2);

    assertThat(responses.get(0).providerName()).isEqualTo("hulu");
    assertThat(responses.get(0).customName()).isNull();
    assertThat(responses.get(0).amount()).isEqualTo(amount1);
    assertThat(responses.get(0).status()).isEqualTo(SubscriptionStatus.ACTIVE);

    assertThat(responses.get(1).providerName()).isNull();
    assertThat(responses.get(1).customName()).isEqualTo(customName2);
    assertThat(responses.get(1).amount()).isEqualTo(amount2);
    assertThat(responses.get(1).status()).isEqualTo(SubscriptionStatus.PAUSED);

    verify(providerRepo).findById(validProvider.getId());
    verifyNoInteractions(auditLogSvc);
  }

  @Test
  void rejected_getOneUsingInvalidSubscriptionId_returnsEntityNotFoundException() {
    var customerId = UUID.randomUUID();
    var subscriptionId = UUID.randomUUID();

    when(subscriptionRepo.findByIdAndCustomerIdAndDeletedAtIsNull(subscriptionId, customerId))
        .thenReturn(Optional.empty());

    // Act & Assert
    assertThatThrownBy(() -> subscriptionSvc.getOne(customerId, subscriptionId))
        .isInstanceOf(EntityNotFoundException.class)
        .hasMessage("Subscription not found: " + subscriptionId);

    // then verify that these service calls didn't happen
    verifyNoInteractions(providerRepo);
    verifyNoInteractions(auditLogSvc);
  }
}
