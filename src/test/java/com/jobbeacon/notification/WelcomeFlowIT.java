package com.jobbeacon.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import com.jobbeacon.notification.delivery.DeliveryStatus;
import com.jobbeacon.notification.delivery.NotificationDelivery;
import com.jobbeacon.notification.delivery.NotificationDeliveryRepository;
import com.jobbeacon.notification.notification.Notification;
import com.jobbeacon.notification.notification.NotificationRepository;
import com.jobbeacon.notification.notification.NotificationType;
import com.jobbeacon.notification.provider.EmailMessage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

/** user.registered: one welcome notification and email per user. */
class WelcomeFlowIT extends AbstractIntegrationTest {

    @Autowired private NotificationRepository notifications;
    @Autowired private NotificationDeliveryRepository deliveries;

    @Test
    void registeredUserGetsWelcomeNotificationAndEmail() throws Exception {
        UUID userId = UUID.randomUUID();
        upsertUser(userId, "lan@example.com", "Lan", "ACTIVE");
        UUID eventId = UUID.randomUUID();

        publishRegistered(eventId, userId, "Lan");

        await().atMost(WAIT).until(() -> deliveriesOf(userId).stream()
            .anyMatch(d -> d.getStatus() == DeliveryStatus.SENT));
        Notification notification = notificationsOf(userId).get(0);
        assertThat(notification.getType()).isEqualTo(NotificationType.WELCOME);
        assertThat(notification.getTitle()).isEqualTo("Chào mừng bạn đến với JobBeacon");
        assertThat(notification.getBody()).startsWith("Xin chào Lan,");
        assertThat(notification.getSourceEventId()).isEqualTo(eventId);

        ArgumentCaptor<EmailMessage> email = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailProvider, atLeastOnce()).send(email.capture());
        EmailMessage sent = email.getAllValues().stream()
            .filter(m -> m.to().equals("lan@example.com")).findFirst().orElseThrow();
        assertThat(sent.subject()).isEqualTo("Chào mừng bạn đến với JobBeacon");
        assertThat(sent.html()).contains("Xin chào Lan,").contains("Bắt đầu với JobBeacon");
    }

    @Test
    void resentRegistrationWelcomesOnce() throws Exception {
        UUID userId = UUID.randomUUID();
        upsertUser(userId, "minh@example.com", "Minh", "ACTIVE");

        publishRegistered(UUID.randomUUID(), userId, "Minh");
        UUID second = UUID.randomUUID();
        publishRegistered(second, userId, "Minh");

        await().atMost(WAIT).until(() -> processedEvents.existsById(second));
        assertThat(notificationsOf(userId)).hasSize(1);
    }

    @Test
    void welcomeBeforeContactIsEmailedOnceContactArrives() throws Exception {
        UUID userId = UUID.randomUUID();
        publishRegistered(UUID.randomUUID(), userId, null);
        await().atMost(WAIT).until(() -> !deliveriesOf(userId).isEmpty()
            && "user_contact_missing".equals(deliveriesOf(userId).get(0).getLastError()));
        assertThat(notificationsOf(userId).get(0).getBody()).startsWith("Xin chào, ");

        upsertUser(userId, "nga@example.com", "Nga", "ACTIVE");

        await().atMost(WAIT).until(() -> deliveriesOf(userId).get(0).getStatus() == DeliveryStatus.SENT);
    }

    @Test
    void invalidPayloadCreatesNothing() throws Exception {
        UUID userId = UUID.randomUUID();
        publish("user.registered", envelope(UUID.randomUUID(), "USER_REGISTERED", userId, "not-an-object"));
        // One consumer keeps queue order: once this marker is processed, the bad event was handled too.
        upsertUser(UUID.randomUUID(), "marker@example.com", "Marker", "ACTIVE");

        assertThat(notificationsOf(userId)).isEmpty();
    }

    private void publishRegistered(UUID eventId, UUID userId, String displayName) throws Exception {
        Map<String, Object> payload = displayName == null
            ? Map.of("user_id", userId)
            : Map.of("user_id", userId, "display_name", displayName);
        publish("user.registered", envelope(eventId, "USER_REGISTERED", userId, payload));
    }

    private List<Notification> notificationsOf(UUID userId) {
        return notifications.findAll().stream().filter(n -> n.getUserId().equals(userId)).toList();
    }

    private List<NotificationDelivery> deliveriesOf(UUID userId) {
        Set<UUID> ids = notificationsOf(userId).stream().map(Notification::getId).collect(Collectors.toSet());
        return deliveries.findAll().stream().filter(d -> ids.contains(d.getNotificationId())).toList();
    }
}
