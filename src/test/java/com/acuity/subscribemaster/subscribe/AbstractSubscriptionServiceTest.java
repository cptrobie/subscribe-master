package com.acuity.subscribemaster.subscribe;

import com.acuity.subscribemaster.auditlog.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Shared mocks and wiring for {@link SubscriptionService} unit tests, split across one file per
 * group of operations rather than one large class.
 *
 * <p>Pure unit tests: no Spring context, no infrastructure. Every {@link SubscriptionService}
 * dependency is mocked to isolate its own logic, so these tests can't prove that the repository
 * queries really hide deleted or other customers' subscriptions; that needs a real database (see
 * {@link SubscriptionApiIT}).
 *
 * <p>JUnit skips abstract classes during test discovery, so this carries the {@code Test} suffix
 * safely -- it's never itself instantiated or run, only extended.
 */
@ExtendWith(MockitoExtension.class)
abstract class AbstractSubscriptionServiceTest {

  @Mock protected CustomerSubscriptionRepository subscriptionRepo;
  @Mock protected SubscriptionProviderRepository providerRepo;
  @Mock protected AuditLogService auditLogSvc;

  protected SubscriptionService subscriptionSvc;

  @BeforeEach
  void setUp() {
    subscriptionSvc = new SubscriptionService(subscriptionRepo, providerRepo, auditLogSvc);
  }
}
