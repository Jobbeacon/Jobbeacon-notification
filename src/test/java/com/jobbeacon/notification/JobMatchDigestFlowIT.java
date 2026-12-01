package com.jobbeacon.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.jobbeacon.notification.contact.UserContact;
import com.jobbeacon.notification.contact.UserContactRepository;
import com.jobbeacon.notification.contact.UserStatus;
import com.jobbeacon.notification.delivery.DeliveryStatus;
import com.jobbeacon.notification.delivery.NotificationDelivery;
import com.jobbeacon.notification.delivery.NotificationDeliveryRepository;
import com.jobbeacon.notification.notification.Notification;
import com.jobbeacon.notification.notification.NotificationRepository;
import com.jobbeacon.notification.preference.NotificationPreferenceService;
import com.jobbeacon.notification.provider.EmailMessage;
import com.jobbeacon.notification.realtime.CapturingEmitter;
import com.jobbeacon.notification.realtime.RealtimePublisher;
import com.jobbeacon.notification.realtime.SseEmitterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

/** From RabbitMQ to the database, the (mocked) email provider and an open SSE connection. */
class JobMatchDigestFlowIT extends AbstractIntegrationTest {

    @Autowired private UserContactRepository contacts;
    @Autowired private NotificationRepository notifications;
    @Autowired private NotificationDeliveryRepository deliveries;
    @Autowired private NotificationPreferenceService preferences;
    @Autowired private SseEmitterRegistry sseRegistry;

    @Test
    void digestCreatesNotificationSendsEmailAndPushesSse() throws Exception {
        UUID userId = UUID.randomUUID();
        upsertUser(userId, "an@example.com", "An", "ACTIVE");
        CapturingEmitter emitter = new CapturingEmitter();
        sseRegistry.register(userId, emitter);

        UUID eventId = UUID.randomUUID();
        publishDigest(eventId, userId, "2026-11-21");

        await().atMost(WAIT).until(() -> deliveriesOf(userId).stream()
            .anyMatch(d -> d.getStatus() == DeliveryStatus.SENT));
        Notification notification = notificationsOf(userId).get(0);
        assertThat(notification.getTitle()).isEqualTo("Có 2 việc làm phù hợp với bạn");
        assertThat(notification.getSourceEventId()).isEqualTo(eventId);

        ArgumentCaptor<EmailMessage> email = ArgumentCaptor.forClass(EmailMessage.class);
        // Other tests' deliveries may be sent by the same worker meanwhile, so pick this user's email.
        verify(emailProvider, atLeastOnce()).send(email.capture());
        EmailMessage sent = email.getAllValues().stream()
            .filter(m -> m.to().equals("an@example.com")).findFirst().orElseThrow();
        assertThat(sent.subject()).isEqualTo("Có 2 việc làm phù hợp với bạn");
        assertThat(sent.html()).contains("Backend Developer").contains("Xin chào").contains(">An</span>");

        await().atMost(WAIT).until(() -> emitter.events().stream()
            .anyMatch(e -> e.contains(RealtimePublisher.NOTIFICATION_CREATED)));
        assertThat(emitter.events()).hasSize(1);
        assertThat(emitter.events().get(0)).contains(notification.getId().toString());
    }

    @Test
    void sameEventTwiceAndSameDigestKeyTwiceCreateOneNotification() throws Exception {
        UUID userId = UUID.randomUUID();
        upsertUser(userId, "binh@example.com", "Binh", "ACTIVE");
        UUID eventId = UUID.randomUUID();

        publishDigest(eventId, userId, "2026-11-21");
        publishDigest(eventId, userId, "2026-11-21");
        UUID secondEvent = UUID.randomUUID();
        publishDigest(secondEvent, userId, "2026-11-21");

        await().atMost(WAIT).until(() -> processedEvents.existsById(secondEvent));
        assertThat(notificationsOf(userId)).hasSize(1);
        assertThat(processedEvents.existsById(eventId)).isTrue();
    }

    /** Dedupe on event_id comes first: a redelivery is skipped even if its content would not collide on dedupe_key. */
    @Test
    void sameEventIdWithDifferentDigestKeyCreatesOneNotification() throws Exception {
        UUID userId = UUID.randomUUID();
        upsertUser(userId, "cuong@example.com", "Cuong", "ACTIVE");
        UUID eventId = UUID.randomUUID();

        publishDigest(eventId, userId, "2026-11-21");
        publishDigest(eventId, userId, "2026-11-22");
        // One consumer and in-thread retry keep queue order: once this marker is processed, both digests were too.
        upsertUser(UUID.randomUUID(), "marker@example.com", "Marker", "ACTIVE");

        List<Notification> created = notificationsOf(userId);
        assertThat(created).hasSize(1);
        assertThat(created.get(0).getPayload()).containsEntry("digest_key", "2026-11-21");
    }

    @Test
    void disabledPreferenceCreatesNothing() throws Exception {
        UUID userId = UUID.randomUUID();
        upsertUser(userId, "chi@example.com", "Chi", "ACTIVE");
        transactional(() -> preferences.setJobMatchEnabled(userId, false));
        UUID eventId = UUID.randomUUID();

        publishDigest(eventId, userId, "2026-11-21");

        await().atMost(WAIT).until(() -> processedEvents.existsById(eventId));
        assertThat(notificationsOf(userId)).isEmpty();
    }

    @Test
    void placeholderEmailFailsDeliveryWithoutSending() throws Exception {
        UUID userId = UUID.randomUUID();
        upsertUser(userId, "uid-123@firebase.local", "An", "ACTIVE");

        publishDigest(UUID.randomUUID(), userId, "2026-11-21");

        await().atMost(WAIT).until(() -> deliveriesOf(userId).stream()
            .anyMatch(d -> d.getStatus() == DeliveryStatus.FAILED));
        assertThat(deliveriesOf(userId).get(0).getLastError()).isEqualTo("no_deliverable_email");
        verify(emailProvider, never()).send(argThat(m -> m.to().endsWith("@firebase.local")));
    }

    @Test
    void inactiveUserKeepsInAppNotificationButGetsNoEmail() throws Exception {
        UUID userId = UUID.randomUUID();
        upsertUser(userId, "giang@example.com", "Giang", "INACTIVE");

        publishDigest(UUID.randomUUID(), userId, "2026-11-21");

        await().atMost(WAIT).until(() -> deliveriesOf(userId).stream()
            .anyMatch(d -> d.getStatus() == DeliveryStatus.FAILED));
        assertThat(notificationsOf(userId)).hasSize(1);
        assertThat(deliveriesOf(userId).get(0).getLastError()).isEqualTo("user_inactive");
        verify(emailProvider, never()).send(argThat(m -> m.to().equals("giang@example.com")));
    }

    @Test
    void userUpsertedOverwritesTheWholeContact() throws Exception {
        UUID userId = UUID.randomUUID();
        upsertUser(userId, "hoa@example.com", "Hoa", "ACTIVE");

        upsertUser(userId, "hoa.new@example.com", "Hoa Tran", "BANNED");

        UserContact contact = contacts.findById(userId).orElseThrow();
        assertThat(contact.getEmail()).isEqualTo("hoa.new@example.com");
        assertThat(contact.getDisplayName()).isEqualTo("Hoa Tran");
        assertThat(contact.getStatus()).isEqualTo(UserStatus.BANNED);
        assertThat(contact.getFirebaseUid()).isEqualTo("fb-" + userId);
    }

    @Test
    void deliveryWaitsForContactThatArrivesLater() throws Exception {
        UUID userId = UUID.randomUUID();
        publishDigest(UUID.randomUUID(), userId, "2026-11-21");
        await().atMost(WAIT).until(() -> !deliveriesOf(userId).isEmpty()
            && "user_contact_missing".equals(deliveriesOf(userId).get(0).getLastError()));

        upsertUser(userId, "dung@example.com", "Dung", "ACTIVE");

        await().atMost(WAIT).until(() -> deliveriesOf(userId).get(0).getStatus() == DeliveryStatus.SENT);
    }

    private void publishDigest(UUID eventId, UUID userId, String digestKey) throws Exception {
        publish("recommendation.job-match.digest", envelope(eventId, "JOB_MATCH_DIGEST", userId, Map.of(
            "digest_key", digestKey,
            "jobs", List.of(
                Map.of("job_id", UUID.randomUUID(), "title", "Backend Developer", "company", "Acme"),
                Map.of("job_id", UUID.randomUUID(), "title", "Java Engineer", "company", "Beta")))));
    }

    private List<Notification> notificationsOf(UUID userId) {
        return notifications.findAll().stream().filter(n -> n.getUserId().equals(userId)).toList();
    }

    private List<NotificationDelivery> deliveriesOf(UUID userId) {
        Set<UUID> ids = notificationsOf(userId).stream().map(Notification::getId).collect(Collectors.toSet());
        return deliveries.findAll().stream().filter(d -> ids.contains(d.getNotificationId())).toList();
    }
}
