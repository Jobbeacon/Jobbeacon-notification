package com.jobbeacon.notification;

import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobbeacon.notification.event.ProcessedEventRepository;
import com.jobbeacon.notification.event.handler.UserUpsertedHandler;
import com.jobbeacon.notification.provider.EmailProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Base of every Spring test. All of them share one configuration, so Spring caches a single context and the Postgres
 * and RabbitMQ containers start once per run. Do not add {@code @MockBean}, {@code @SpyBean} or properties in a
 * subclass: that would start a second context and a second pair of containers. Add them here instead.
 *
 * <p>The delivery worker runs (fast poll), so tests that read deliveries must filter by their own user. The SSE
 * heartbeat is pushed far out so it does not show up in captured streams. Listener retry backoff is short, so a
 * message that fails 3 times reaches the DLQ in well under a second.
 */
@SpringBootTest(properties = {
    "eureka.client.enabled=false",
    "app.delivery.poll-interval=PT0.2S",
    "app.delivery.initial-backoff=PT0.2S",
    "app.realtime.heartbeat-interval=PT1H",
    "spring.rabbitmq.listener.simple.retry.initial-interval=100ms"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class AbstractIntegrationTest {

    protected static final String EXCHANGE = "jobbeacon.events";
    protected static final String DEAD_LETTER_QUEUE = "notification.dlq";
    protected static final Duration WAIT = Duration.ofSeconds(15);

    @Autowired protected RabbitTemplate rabbit;
    @Autowired protected ObjectMapper objectMapper;
    @Autowired protected ProcessedEventRepository processedEvents;
    @Autowired protected TransactionTemplate transactionTemplate;
    @MockBean protected EmailProvider emailProvider;
    /** A spy, so tests can count handler calls or make one event fail; it behaves like the real handler otherwise. */
    @SpyBean protected UserUpsertedHandler userUpsertedHandler;

    /** Publishes {@code user.upserted} and waits until it has been processed. */
    protected void upsertUser(UUID userId, String email, String displayName, String status) throws Exception {
        UUID eventId = UUID.randomUUID();
        publish("user.upserted", envelope(eventId, "USER_UPSERTED", userId, Map.of(
            "user_id", userId,
            "firebase_uid", "fb-" + userId,
            "email", email,
            "display_name", displayName,
            "status", status)));
        await().atMost(WAIT).until(() -> processedEvents.existsById(eventId));
    }

    /** An event envelope; {@code payload} may be null (a map literal cannot hold a null value). */
    protected static Map<String, Object> envelope(UUID eventId, String eventType, UUID userId, Object payload) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("event_id", eventId);
        envelope.put("event_type", eventType);
        envelope.put("occurred_at", Instant.now().toString());
        envelope.put("producer", "test");
        envelope.put("user_id", userId);
        envelope.put("payload", payload);
        return envelope;
    }

    protected void publish(String routingKey, Map<String, Object> envelope) throws Exception {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MediaType.APPLICATION_JSON_VALUE);
        rabbit.send(EXCHANGE, routingKey, new Message(objectMapper.writeValueAsBytes(envelope), properties));
    }

    protected void transactional(Runnable action) {
        transactionTemplate.executeWithoutResult(status -> action.run());
    }
}
