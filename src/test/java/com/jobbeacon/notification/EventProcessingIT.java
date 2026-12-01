package com.jobbeacon.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.jobbeacon.notification.contact.UserContactRepository;
import com.jobbeacon.notification.event.EventEnvelope;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatcher;
import org.springframework.amqp.core.Message;
import org.springframework.beans.factory.annotation.Autowired;

/** Listener retry, dead-lettering and the processed_event claim, seen from the broker. */
class EventProcessingIT extends AbstractIntegrationTest {

    @Autowired private UserContactRepository contacts;

    @Test
    void unreadablePayloadGoesToDlqAfterOneAttempt() throws Exception {
        UUID eventId = UUID.randomUUID();

        publish("user.upserted", envelope(eventId, "USER_UPSERTED", UUID.randomUUID(), null));

        assertThat(awaitDeadLetter(eventId)).isNotNull();
        verify(userUpsertedHandler, times(1)).handle(argThat(hasEventId(eventId)));
        assertThat(processedEvents.existsById(eventId)).isFalse();
    }

    @Test
    void retryableFailureIsTriedThreeTimesThenDeadLetteredWithoutClaim() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        doThrow(new IllegalStateException("database down"))
            .when(userUpsertedHandler).handle(argThat(hasEventId(eventId)));

        publish("user.upserted", envelope(eventId, "USER_UPSERTED", userId, Map.of(
            "user_id", userId, "firebase_uid", "fb-" + userId, "email", "retry@example.com", "status", "ACTIVE")));

        assertThat(awaitDeadLetter(eventId)).isNotNull();
        verify(userUpsertedHandler, times(3)).handle(argThat(hasEventId(eventId)));
        // The claim rolled back with the failed handler, so a replay from the DLQ would be processed.
        assertThat(processedEvents.existsById(eventId)).isFalse();
        assertThat(contacts.existsById(userId)).isFalse();
    }

    @Test
    void eventWithoutHandlerIsDroppedAndNotRecorded() throws Exception {
        UUID eventId = UUID.randomUUID();

        publish("user.upserted", envelope(eventId, "SOMETHING_NEW", UUID.randomUUID(), Map.of()));
        // Queue order is kept (one consumer, in-thread retry): once this is processed, the unknown event was too.
        upsertUser(UUID.randomUUID(), "marker@example.com", "Marker", "ACTIVE");

        assertThat(processedEvents.existsById(eventId)).isFalse();
        verify(userUpsertedHandler, never()).handle(argThat(hasEventId(eventId)));
    }

    private static ArgumentMatcher<EventEnvelope> hasEventId(UUID eventId) {
        return envelope -> envelope != null && eventId.equals(envelope.eventId());
    }

    /** Reads the DLQ until the message of this event shows up; others (none expected) are discarded. */
    private Message awaitDeadLetter(UUID eventId) {
        AtomicReference<Message> found = new AtomicReference<>();
        await().atMost(WAIT).until(() -> {
            Message message = rabbit.receive(DEAD_LETTER_QUEUE, 200);
            if (message != null && new String(message.getBody(), StandardCharsets.UTF_8).contains(eventId.toString())) {
                found.set(message);
            }
            return found.get() != null;
        });
        return found.get();
    }
}
