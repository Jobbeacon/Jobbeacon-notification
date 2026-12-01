package com.jobbeacon.notification.event.handler;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.node.NullNode;
import com.jobbeacon.notification.contact.UserContactService;
import com.jobbeacon.notification.contact.UserUpsertedPayload;
import com.jobbeacon.notification.event.EventEnvelope;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

class UserUpsertedHandlerTest {

    private final ObjectMapper objectMapper = new ObjectMapper()
        .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    private final UserContactService contacts = mock(UserContactService.class);
    private final UserUpsertedHandler handler = new UserUpsertedHandler(objectMapper, contacts);

    @Test
    void passesThePayloadOn() throws Exception {
        UUID userId = UUID.randomUUID();

        handler.handle(envelope(objectMapper.readTree("""
            {"user_id": "%s", "firebase_uid": "uid", "email": "a@example.com", "display_name": "A", "status": "ACTIVE"}
            """.formatted(userId))));

        verify(contacts).upsert(new UserUpsertedPayload(userId, "uid", "a@example.com", "A", "ACTIVE", null));
    }

    @Test
    void missingOrNullPayloadIsRejectedWithoutRetry() {
        assertThatThrownBy(() -> handler.handle(envelope(null))).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> handler.handle(envelope(NullNode.getInstance())))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(contacts);
    }

    @Test
    void unreadablePayloadIsRejectedWithoutRetry() throws Exception {
        JsonNode badUserId = objectMapper.readTree("{\"user_id\": \"not-a-uuid\"}");

        assertThatThrownBy(() -> handler.handle(envelope(badUserId)))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(contacts);
    }

    private static EventEnvelope envelope(JsonNode payload) {
        return new EventEnvelope(UUID.randomUUID(), "USER_UPSERTED", Instant.now(), "test", UUID.randomUUID(), payload);
    }
}
