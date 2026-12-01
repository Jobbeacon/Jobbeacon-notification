package com.jobbeacon.notification;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jobbeacon.notification.contact.UserContactRepository;
import com.jobbeacon.notification.notification.NewNotification;
import com.jobbeacon.notification.notification.NotificationService;
import com.jobbeacon.notification.notification.NotificationType;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

class NotificationApiIT extends AbstractIntegrationTest {

    private static final String USER_ID_HEADER = "X-User-Id";

    @Autowired private MockMvc mvc;
    @Autowired private UserContactRepository contacts;
    @Autowired private NotificationService notifications;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void requestWithoutGatewayHeaderIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/me/notifications"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.data.code").value("unauthorized"));
    }

    @Test
    void unsyncedUserHasEmptyInboxDefaultPreferenceAndCannotSave() throws Exception {
        String uid = "fb-" + UUID.randomUUID();
        mvc.perform(get("/api/v1/me/notifications").header(USER_ID_HEADER, uid))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total_elements").value(0));
        mvc.perform(get("/api/v1/me/notification-preferences").header(USER_ID_HEADER, uid))
            .andExpect(jsonPath("$.data.job_match_enabled").value(true));
        mvc.perform(put("/api/v1/me/notification-preferences").header(USER_ID_HEADER, uid)
                .contentType(MediaType.APPLICATION_JSON).content("{\"job_match_enabled\": false}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.data.code").value("user_not_synced"));
    }

    @Test
    void unsyncedUserCannotMarkAllRead() throws Exception {
        mvc.perform(patch("/api/v1/me/notifications/read-all").header(USER_ID_HEADER, "fb-" + UUID.randomUUID()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.data.code").value("user_not_synced"));
    }

    @Test
    void inboxListsCountsAndMarksRead() throws Exception {
        String uid = "fb-" + UUID.randomUUID();
        UUID userId = syncedUser(uid);
        UUID first = notify(userId, "a");
        notify(userId, "b");

        mvc.perform(get("/api/v1/me/notifications").header(USER_ID_HEADER, uid))
            .andExpect(jsonPath("$.data.total_elements").value(2))
            .andExpect(jsonPath("$.data.page").value(1))
            .andExpect(jsonPath("$.data.items[0].type").value("JOB_MATCH_DIGEST"))
            // The owner is the caller: the backend user id is not exposed.
            .andExpect(jsonPath("$.data.items[0].user_id").doesNotExist());
        mvc.perform(get("/api/v1/me/notifications/unread-count").header(USER_ID_HEADER, uid))
            .andExpect(jsonPath("$.data.unread_count").value(2));

        mvc.perform(patch("/api/v1/me/notifications/{id}/read", first).header(USER_ID_HEADER, uid))
            .andExpect(jsonPath("$.data.read").value(true))
            .andExpect(jsonPath("$.data.user_id").doesNotExist());
        mvc.perform(get("/api/v1/me/notifications/unread-count").header(USER_ID_HEADER, uid))
            .andExpect(jsonPath("$.data.unread_count").value(1));

        mvc.perform(patch("/api/v1/me/notifications/read-all").header(USER_ID_HEADER, uid))
            .andExpect(jsonPath("$.data.updated").value(1));

        // Another user's notification id is not found, not marked.
        mvc.perform(patch("/api/v1/me/notifications/{id}/read", first).header(USER_ID_HEADER, "fb-" + UUID.randomUUID()))
            .andExpect(status().isNotFound());
    }

    /** Rows with the same created_at are ordered by id, so paging neither repeats nor skips one. */
    @Test
    void pagingIsStableWhenCreatedAtTies() throws Exception {
        String uid = "fb-" + UUID.randomUUID();
        UUID userId = syncedUser(uid);
        List<UUID> ids = Stream.of("a", "b", "c").map(key -> notify(userId, key)).toList();
        jdbc.update("UPDATE notification SET created_at = ? WHERE user_id = ?", Timestamp.from(Instant.now()), userId);
        // Postgres compares UUIDs byte by byte, which is the order of their lower-case hex strings.
        List<String> expected = ids.stream().map(UUID::toString).sorted(Comparator.reverseOrder()).toList();

        for (int page = 1; page <= 3; page++) {
            mvc.perform(get("/api/v1/me/notifications").param("page", String.valueOf(page)).param("size", "1")
                    .header(USER_ID_HEADER, uid))
                .andExpect(jsonPath("$.data.items[0].id").value(expected.get(page - 1)));
        }
    }

    @Test
    void preferenceCanBeTurnedOff() throws Exception {
        String uid = "fb-" + UUID.randomUUID();
        syncedUser(uid);
        mvc.perform(put("/api/v1/me/notification-preferences").header(USER_ID_HEADER, uid)
                .contentType(MediaType.APPLICATION_JSON).content("{\"job_match_enabled\": false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.job_match_enabled").value(false));
        mvc.perform(get("/api/v1/me/notification-preferences").header(USER_ID_HEADER, uid))
            .andExpect(jsonPath("$.data.job_match_enabled").value(false));
        mvc.perform(put("/api/v1/me/notification-preferences").header(USER_ID_HEADER, uid)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void invalidPageSizeIsBadRequest() throws Exception {
        mvc.perform(get("/api/v1/me/notifications").param("size", "1000").header(USER_ID_HEADER, "fb-x"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void streamOpensAnEventStream() throws Exception {
        String uid = "fb-" + UUID.randomUUID();
        syncedUser(uid);
        mvc.perform(get("/api/v1/me/notifications/stream").header(USER_ID_HEADER, uid))
            .andExpect(request().asyncStarted())
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM));
    }

    /** The client accepts only text/event-stream, so the error is a bare status plus a header, not a JSON body. */
    @Test
    void streamOfUnsyncedUserIsNotFound() throws Exception {
        mvc.perform(get("/api/v1/me/notifications/stream").header(USER_ID_HEADER, "fb-" + UUID.randomUUID())
                .accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(status().isNotFound())
            .andExpect(header().string("X-Error-Code", "user_not_synced"))
            .andExpect(content().string(""));
    }

    @Test
    void streamWithoutGatewayHeaderIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/me/notifications/stream").accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("X-Error-Code", "unauthorized"));
    }

    private UUID syncedUser(String uid) {
        UUID userId = UUID.randomUUID();
        transactional(() -> contacts.upsert(userId, uid, "x@example.com", "X", "ACTIVE", "USER", Instant.now()));
        return userId;
    }

    private UUID notify(UUID userId, String key) {
        return transactionTemplate.execute(status -> notifications.create(new NewNotification(userId,
            NotificationType.JOB_MATCH_DIGEST, "title " + key, "body", Map.of("jobs", List.of()),
            "TEST:" + userId + ":" + key, null, Set.of())).orElseThrow().getId());
    }
}
