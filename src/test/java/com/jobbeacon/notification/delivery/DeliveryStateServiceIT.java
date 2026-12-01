package com.jobbeacon.notification.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.jobbeacon.notification.AbstractIntegrationTest;
import com.jobbeacon.notification.notification.NewNotification;
import com.jobbeacon.notification.notification.NotificationService;
import com.jobbeacon.notification.notification.NotificationType;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Result updates only apply to a PENDING row on the claimed attempt. The row is due far in the future, so the
 * running worker never claims it; attempts stay 0.
 */
class DeliveryStateServiceIT extends AbstractIntegrationTest {

    @Autowired private DeliveryStateService state;
    @Autowired private NotificationService notifications;
    @Autowired private NotificationDeliveryRepository deliveries;

    private UUID deliveryId;

    @BeforeEach
    void createDelivery() {
        UUID userId = UUID.randomUUID();
        deliveryId = transactionTemplate.execute(status -> {
            UUID notificationId = notifications.create(new NewNotification(userId, NotificationType.JOB_MATCH_DIGEST,
                "title", null, Map.of(), "TEST:" + userId, null, Set.of())).orElseThrow().getId();
            NotificationDelivery delivery = NotificationDelivery.pending(notificationId, DeliveryChannel.EMAIL,
                Instant.now());
            delivery.setNextRetryAt(Instant.now().plus(Duration.ofDays(1)));
            return deliveries.save(delivery).getId();
        });
    }

    @Test
    void resultForAnotherAttemptIsIgnored() {
        assertThat(state.markSent(deliveryId, 1)).isFalse();
        assertThat(state.markFailed(deliveryId, 1, "late")).isFalse();
        assertThat(state.reschedule(deliveryId, 1, Instant.now(), "late")).isFalse();

        NotificationDelivery delivery = deliveries.findById(deliveryId).orElseThrow();
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(delivery.getLastError()).isNull();
    }

    @Test
    void finishedRowIsNotChangedByALateResult() {
        assertThat(state.markSent(deliveryId, 0)).isTrue();

        assertThat(state.markFailed(deliveryId, 0, "late")).isFalse();
        assertThat(state.reschedule(deliveryId, 0, Instant.now(), "late")).isFalse();

        NotificationDelivery delivery = deliveries.findById(deliveryId).orElseThrow();
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.SENT);
        assertThat(delivery.getSentAt()).isNotNull();
        assertThat(delivery.getLastError()).isNull();
    }

    @Test
    void lockDueReturnsIdAndAttempts() {
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(deliveries.lockDue(Instant.now().plus(Duration.ofDays(2)), 10_000))
                .filteredOn(row -> row.getId().equals(deliveryId))
                .singleElement()
                .satisfies(row -> assertThat(row.getAttempts()).isZero());
            status.setRollbackOnly();
        });
    }

    @Test
    void longErrorIsTruncated() {
        assertThat(state.markFailed(deliveryId, 0, "x".repeat(DeliveryStateService.MAX_ERROR_LENGTH + 100))).isTrue();

        NotificationDelivery delivery = deliveries.findById(deliveryId).orElseThrow();
        assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(delivery.getLastError()).hasSize(DeliveryStateService.MAX_ERROR_LENGTH);
    }
}
