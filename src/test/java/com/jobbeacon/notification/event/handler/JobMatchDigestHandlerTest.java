package com.jobbeacon.notification.event.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.jobbeacon.notification.event.EventEnvelope;
import com.jobbeacon.notification.event.EventTypes;
import com.jobbeacon.notification.notification.NewNotification;
import com.jobbeacon.notification.notification.NotificationService;
import com.jobbeacon.notification.preference.NotificationPreferenceService;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

class JobMatchDigestHandlerTest {

    private final UUID userId = UUID.randomUUID();
    private final ObjectMapper objectMapper = new ObjectMapper()
        .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    private final NotificationService notifications = mock(NotificationService.class);
    private final NotificationPreferenceService preferences = mock(NotificationPreferenceService.class);
    private final JobMatchDigestHandler handler = new JobMatchDigestHandler(objectMapper, notifications, preferences);

    @Test
    void missingUserIdIsRejected() throws Exception {
        assertThatThrownBy(() -> handler.handle(envelope(null, objectMapper.readTree("{\"jobs\":[]}"))))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(notifications);
    }

    @Test
    void missingOrUnreadablePayloadIsRejected() throws Exception {
        assertThatThrownBy(() -> handler.handle(envelope(userId, null)))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> handler.handle(envelope(userId, objectMapper.readTree("null"))))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> handler.handle(envelope(userId, objectMapper.readTree("[1,2]"))))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> handler.handle(envelope(userId, objectMapper.readTree("{\"jobs\":\"x\"}"))))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(notifications);
    }

    @Test
    void emptyOrAllNullJobsAreSkipped() throws Exception {
        handler.handle(envelope(userId, objectMapper.readTree("{\"digest_key\":\"d\"}")));
        handler.handle(envelope(userId, objectMapper.readTree("{\"digest_key\":\"d\",\"jobs\":[null,null]}")));
        verifyNoInteractions(notifications);
    }

    @Test
    void nullJobEntriesAreFilteredOut() throws Exception {
        when(preferences.isJobMatchEnabled(userId)).thenReturn(true);
        when(notifications.create(any())).thenReturn(Optional.empty());
        JsonNode payload = objectMapper.readTree(
            "{\"digest_key\":\"2026-11-22\",\"jobs\":[null,{\"title\":\"Dev\",\"company\":\"Acme\"},null]}");

        handler.handle(envelope(userId, payload));

        ArgumentCaptor<NewNotification> captor = ArgumentCaptor.forClass(NewNotification.class);
        verify(notifications).create(captor.capture());
        assertThat(captor.getValue().title()).isEqualTo("Có 1 việc làm phù hợp với bạn");
        assertThat(captor.getValue().body()).isEqualTo("Dev - Acme");
        assertThat((List<?>) captor.getValue().payload().get("jobs")).hasSize(1).doesNotContainNull();
        assertThat(captor.getValue().dedupeKey()).isEqualTo("JOB_MATCH:2026-11-22:" + userId);
    }

    @Test
    void summaryIgnoresNullEntries() {
        assertThat(JobMatchDigestHandler.summary(Arrays.asList(null, job("Dev", "Acme")))).startsWith("Dev - Acme");
    }

    private static EventEnvelope envelope(UUID userId, JsonNode payload) {
        return new EventEnvelope(UUID.randomUUID(), EventTypes.JOB_MATCH_DIGEST, Instant.now(), "recommendation",
            userId, payload);
    }

    @Test
    void shortDigestKeyIsKeptAsIs() {
        assertThat(JobMatchDigestHandler.dedupeKey("2026-11-21", userId)).isEqualTo("JOB_MATCH:2026-11-21:" + userId);
    }

    @Test
    void longDigestKeyIsHashedToFitTheColumnAndStaysStable() {
        String longKey = "k".repeat(500);

        String key = JobMatchDigestHandler.dedupeKey(longKey, userId);

        assertThat(key).hasSizeLessThanOrEqualTo(JobMatchDigestHandler.DEDUPE_KEY_MAX_LENGTH)
            .startsWith("JOB_MATCH:").endsWith(":" + userId).doesNotContain("kkk");
        assertThat(JobMatchDigestHandler.dedupeKey(longKey, userId)).isEqualTo(key);
        assertThat(JobMatchDigestHandler.dedupeKey(longKey + "x", userId)).isNotEqualTo(key);
    }

    @Test
    void keyRightAtTheLimitIsNotHashed() {
        String prefixAndUser = "JOB_MATCH::" + userId;
        String digestKey = "d".repeat(JobMatchDigestHandler.DEDUPE_KEY_MAX_LENGTH - prefixAndUser.length());

        assertThat(JobMatchDigestHandler.dedupeKey(digestKey, userId))
            .hasSize(JobMatchDigestHandler.DEDUPE_KEY_MAX_LENGTH).contains(digestKey);
        assertThat(JobMatchDigestHandler.dedupeKey(digestKey + "d", userId)).doesNotContain(digestKey);
    }

    @Test
    void summaryLeavesOutMissingTitleOrCompany() {
        assertThat(JobMatchDigestHandler.summary(List.of(job("Dev", "Acme")))).isEqualTo("Dev - Acme");
        assertThat(JobMatchDigestHandler.summary(List.of(job(null, "Acme")))).isEqualTo("Acme");
        assertThat(JobMatchDigestHandler.summary(List.of(job(" Dev ", " ")))).isEqualTo("Dev");
        assertThat(JobMatchDigestHandler.summary(List.of(job(null, null)))).isEqualTo("Việc làm mới");
    }

    @Test
    void summaryCountsTheOtherJobs() {
        assertThat(JobMatchDigestHandler.summary(List.of(job("Dev", null), job("QA", "Beta"), job("PM", "Gamma"))))
            .isEqualTo("Dev và 2 việc làm khác");
    }

    private static JobMatchDigestPayload.Job job(String title, String company) {
        return new JobMatchDigestPayload.Job(UUID.randomUUID(), title, company, null, null, null, null, List.of(), null);
    }
}
