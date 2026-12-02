package com.jobbeacon.notification.alert;

import com.jobbeacon.notification.config.AlertProperties;
import com.jobbeacon.notification.contact.UserContact;
import com.jobbeacon.notification.contact.UserContactService;
import com.jobbeacon.notification.delivery.DeliveryChannel;
import com.jobbeacon.notification.notification.NewNotification;
import com.jobbeacon.notification.notification.NotificationService;
import com.jobbeacon.notification.notification.NotificationType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Turns a Grafana alert notification into one {@code ADMIN_ALERT} per alert per active admin: an in-app notification
 * (pushed over SSE after commit) plus, when {@code app.alerts.email-enabled} is on, an email (sent by the delivery
 * worker). Not subject to a preference.
 *
 * <p>Grafana re-sends a still-firing alert every repeat interval; the dedupe key (alert fingerprint + status + start
 * time + admin) makes those repeats no-ops, so an admin hears once when it fires and once when it resolves.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAlertService {

    static final String FIRING = "firing";
    static final String RESOLVED = "resolved";
    /** Column sizes from {@code 002_notification.sql}. */
    static final int TITLE_MAX_LENGTH = 255;
    static final int DEDUPE_KEY_MAX_LENGTH = 200;
    /** Keeps the inbox and the email readable if an annotation is huge. */
    static final int BODY_MAX_LENGTH = 2000;
    /** Times in the email are shown in Vietnam time; the payload keeps ISO instants for the web. */
    static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("HH:mm:ss dd/MM/yyyy")
        .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final UserContactService contacts;
    private final NotificationService notifications;
    private final AlertProperties properties;

    public record Result(int alerts, int admins, int created) {
    }

    @Transactional
    public Result handle(GrafanaWebhook webhook) {
        return handle(webhook, List.of());
    }

    /**
     * @param logs the log capture of each alert, in the webhook's order (see {@link AlertLogFetcher}); missing entries
     *             mean no logs. Stored in the payload under {@code logs}; the email does not show them.
     */
    @Transactional
    public Result handle(GrafanaWebhook webhook, List<Map<String, Object>> logs) {
        List<GrafanaWebhook.Alert> alerts = webhook.alerts() == null ? List.of() : webhook.alerts();
        List<UserContact> admins = contacts.findActiveAdmins();
        if (admins.isEmpty()) {
            // Nobody to tell yet (no admin synced); returning 200 stops Grafana from retrying a call that cannot help.
            log.warn("Received {} alert(s) but no active admin is synced; nothing sent", alerts.size());
            return new Result(alerts.size(), 0, 0);
        }
        Set<DeliveryChannel> channels = properties.emailEnabledOrDefault() ? Set.of(DeliveryChannel.EMAIL) : Set.of();
        int created = 0;
        for (int i = 0; i < alerts.size(); i++) {
            GrafanaWebhook.Alert alert = alerts.get(i);
            Map<String, Object> alertLogs = logs != null && i < logs.size() ? logs.get(i) : null;
            for (UserContact admin : admins) {
                if (notifications.create(toNotification(alert, webhook.externalUrl(), admin, alertLogs, channels)).isPresent()) {
                    created++;
                }
            }
        }
        log.info("Alert webhook: {} alert(s), {} admin(s), {} notification(s) created", alerts.size(), admins.size(),
            created);
        return new Result(alerts.size(), admins.size(), created);
    }

    static NewNotification toNotification(GrafanaWebhook.Alert alert, String grafanaUrl, UserContact admin) {
        return toNotification(alert, grafanaUrl, admin, null, Set.of(DeliveryChannel.EMAIL));
    }

    static NewNotification toNotification(GrafanaWebhook.Alert alert, String grafanaUrl, UserContact admin,
                                          Map<String, Object> logs, Set<DeliveryChannel> channels) {
        Map<String, String> labels = alert.labels() == null ? Map.of() : alert.labels();
        Map<String, String> annotations = alert.annotations() == null ? Map.of() : alert.annotations();
        boolean resolved = RESOLVED.equalsIgnoreCase(alert.status());
        String alertName = firstText(labels.get("alertname"), "Cảnh báo hệ thống");
        String summary = firstText(annotations.get("summary"), alertName);
        String service = firstText(labels.get("service"), labels.get("job"));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("alert_status", resolved ? RESOLVED : FIRING);
        payload.put("alert_name", alertName);
        payload.put("severity", firstText(labels.get("severity"), "warning"));
        payload.put("service", service);
        payload.put("summary", summary);
        payload.put("description", annotations.get("description"));
        String startsAt = normalizeTime(alert.startsAt());
        String endsAt = resolved ? normalizeTime(alert.endsAt()) : null;
        payload.put("starts_at", startsAt);
        payload.put("ends_at", endsAt);
        payload.put("starts_at_text", startsAt == null ? null : DISPLAY_TIME.format(Instant.parse(startsAt)));
        payload.put("ends_at_text", endsAt == null ? null : DISPLAY_TIME.format(Instant.parse(endsAt)));
        payload.put("source_url", firstText(alert.panelUrl(), alert.dashboardUrl(), alert.generatorUrl(), grafanaUrl));
        payload.put("labels", new TreeMap<>(labels));
        payload.put("logs", logs);

        return new NewNotification(
            admin.getUserId(),
            NotificationType.ADMIN_ALERT,
            truncate((resolved ? "[Đã khôi phục] " : "[Cảnh báo] ") + summary, TITLE_MAX_LENGTH),
            truncate(body(annotations.get("description"), service, resolved), BODY_MAX_LENGTH),
            payload,
            dedupeKey(alert, labels, resolved, admin),
            null,
            channels);
    }

    static String body(String description, String service, boolean resolved) {
        if (StringUtils.hasText(description)) {
            return description.trim();
        }
        String where = StringUtils.hasText(service) ? " ở service " + service : "";
        return resolved ? "Sự cố" + where + " đã được khắc phục." : "Phát hiện sự cố" + where + ". Kiểm tra Grafana để xem chi tiết.";
    }

    /** One notification per alert occurrence, state and admin. Grafana's fingerprint identifies the alert's labels. */
    static String dedupeKey(GrafanaWebhook.Alert alert, Map<String, String> labels, boolean resolved, UserContact admin) {
        String fingerprint = StringUtils.hasText(alert.fingerprint()) ? alert.fingerprint().trim() : sha256(new TreeMap<>(labels).toString());
        String key = "ADMIN_ALERT:" + fingerprint + ":" + (resolved ? RESOLVED : FIRING) + ":"
            + startEpoch(alert.startsAt()) + ":" + admin.getUserId();
        return key.length() <= DEDUPE_KEY_MAX_LENGTH ? key : "ADMIN_ALERT:" + sha256(key);
    }

    private static long startEpoch(String startsAt) {
        Instant start = parse(startsAt);
        return start == null ? 0 : start.getEpochSecond();
    }

    private static String normalizeTime(String value) {
        Instant time = parse(value);
        // Grafana sends 0001-01-01T00:00:00Z as "no time" (e.g. endsAt of a firing alert).
        return time == null || time.getEpochSecond() <= 0 ? null : time.toString();
    }

    private static Instant parse(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String firstText(String... values) {
        for (String value : values) {
            if (StringUtils.hasText(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        int end = max - 1;
        if (Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end) + "…";
    }

    private static String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).toLowerCase(Locale.ROOT);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
