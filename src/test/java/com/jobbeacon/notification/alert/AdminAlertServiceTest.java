package com.jobbeacon.notification.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.jobbeacon.notification.config.AlertProperties;
import com.jobbeacon.notification.config.FrontendProperties;
import com.jobbeacon.notification.contact.UserContact;
import com.jobbeacon.notification.contact.UserContactService;
import com.jobbeacon.notification.contact.UserRole;
import com.jobbeacon.notification.contact.UserStatus;
import com.jobbeacon.notification.delivery.DeliveryChannel;
import com.jobbeacon.notification.delivery.EmailTemplateRenderer;
import com.jobbeacon.notification.notification.NewNotification;
import com.jobbeacon.notification.notification.Notification;
import com.jobbeacon.notification.notification.NotificationService;
import com.jobbeacon.notification.notification.NotificationType;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

class AdminAlertServiceTest {

    /** Trimmed from a real Grafana 12 webhook body. */
    private static final String FIRING = """
        {
          "receiver": "jobbeacon-admins",
          "status": "firing",
          "externalURL": "http://localhost:3001/",
          "alerts": [{
            "status": "firing",
            "labels": {"alertname": "Service down", "service": "backend", "severity": "critical"},
            "annotations": {"summary": "backend không phản hồi", "description": "Prometheus không scrape được backend."},
            "startsAt": "2026-11-30T04:00:00Z",
            "endsAt": "0001-01-01T00:00:00Z",
            "generatorURL": "http://localhost:3001/alerting/grafana/abc/view",
            "fingerprint": "a1b2c3d4e5f60718"
          }]
        }
        """;

    /** Same mapper settings as the app: snake_case everywhere, which the webhook record must override. */
    private final ObjectMapper mapper = new ObjectMapper()
        .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        .findAndRegisterModules();

    private final UserContactService contacts = mock(UserContactService.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final AdminAlertService service = new AdminAlertService(contacts, notifications, alertProperties(true));

    private static AlertProperties alertProperties(boolean emailEnabled) {
        return new AlertProperties("token", null, null, null, null, emailEnabled);
    }

    @Test
    void emailDisabledCreatesInAppOnly() throws Exception {
        when(contacts.findActiveAdmins()).thenReturn(List.of(admin()));
        when(notifications.create(any())).thenReturn(Optional.of(new Notification()));
        AdminAlertService inAppOnly = new AdminAlertService(contacts, notifications, alertProperties(false));

        inAppOnly.handle(mapper.readValue(FIRING, GrafanaWebhook.class));

        ArgumentCaptor<NewNotification> captor = ArgumentCaptor.forClass(NewNotification.class);
        verify(notifications).create(captor.capture());
        assertThat(captor.getValue().channels()).isEmpty();
        assertThat(captor.getValue().type()).isEqualTo(NotificationType.ADMIN_ALERT);
    }

    @Test
    void parsesGrafanaCamelCaseBody() throws Exception {
        GrafanaWebhook webhook = mapper.readValue(FIRING, GrafanaWebhook.class);

        assertThat(webhook.externalUrl()).isEqualTo("http://localhost:3001/");
        GrafanaWebhook.Alert alert = webhook.alerts().get(0);
        assertThat(alert.startsAt()).isEqualTo("2026-11-30T04:00:00Z");
        assertThat(alert.generatorUrl()).endsWith("/view");
        assertThat(alert.fingerprint()).isEqualTo("a1b2c3d4e5f60718");
        assertThat(alert.labels()).containsEntry("service", "backend");
    }

    @Test
    void createsOneEmailNotificationPerAdmin() throws Exception {
        UserContact first = admin();
        UserContact second = admin();
        when(contacts.findActiveAdmins()).thenReturn(List.of(first, second));
        when(notifications.create(any())).thenReturn(Optional.of(new Notification()));

        AdminAlertService.Result result = service.handle(mapper.readValue(FIRING, GrafanaWebhook.class));

        assertThat(result).isEqualTo(new AdminAlertService.Result(1, 2, 2));
        ArgumentCaptor<NewNotification> captor = ArgumentCaptor.forClass(NewNotification.class);
        verify(notifications, times(2)).create(captor.capture());
        NewNotification sent = captor.getAllValues().get(0);
        assertThat(sent.userId()).isEqualTo(first.getUserId());
        assertThat(sent.type()).isEqualTo(NotificationType.ADMIN_ALERT);
        assertThat(sent.channels()).containsExactly(DeliveryChannel.EMAIL);
        assertThat(sent.title()).isEqualTo("[Cảnh báo] backend không phản hồi");
        assertThat(sent.body()).isEqualTo("Prometheus không scrape được backend.");
        assertThat(sent.payload())
            .containsEntry("alert_status", "firing")
            .containsEntry("severity", "critical")
            .containsEntry("service", "backend")
            .containsEntry("starts_at", "2026-11-30T04:00:00Z")
            .containsEntry("starts_at_text", "11:00:00 30/11/2026")
            .containsEntry("ends_at", null)
            .containsEntry("source_url", "http://localhost:3001/alerting/grafana/abc/view");
        assertThat(captor.getAllValues().get(1).dedupeKey()).isNotEqualTo(sent.dedupeKey());
    }

    @Test
    void repeatOfTheSameFiringAlertHasTheSameKeyButResolvedDoesNot() throws Exception {
        GrafanaWebhook.Alert firing = mapper.readValue(FIRING, GrafanaWebhook.class).alerts().get(0);
        GrafanaWebhook.Alert resolved = new GrafanaWebhook.Alert("resolved", firing.labels(), firing.annotations(),
            firing.startsAt(), "2026-11-30T04:10:00Z", null, null, null, firing.fingerprint());
        UserContact admin = admin();

        NewNotification first = AdminAlertService.toNotification(firing, null, admin);
        NewNotification repeat = AdminAlertService.toNotification(firing, null, admin);
        NewNotification recovery = AdminAlertService.toNotification(resolved, null, admin);

        assertThat(repeat.dedupeKey()).isEqualTo(first.dedupeKey());
        assertThat(recovery.dedupeKey()).isNotEqualTo(first.dedupeKey());
        assertThat(recovery.title()).startsWith("[Đã khôi phục]");
        assertThat(recovery.payload()).containsEntry("ends_at", "2026-11-30T04:10:00Z");
        assertThat(first.dedupeKey().length()).isLessThanOrEqualTo(AdminAlertService.DEDUPE_KEY_MAX_LENGTH);
    }

    @Test
    void noAdminMeansNothingCreated() throws Exception {
        when(contacts.findActiveAdmins()).thenReturn(List.of());

        AdminAlertService.Result result = service.handle(mapper.readValue(FIRING, GrafanaWebhook.class));

        assertThat(result.created()).isZero();
        verify(notifications, never()).create(any());
    }

    @Test
    void emailTemplateRenders() throws Exception {
        UserContact admin = admin();
        NewNotification request = AdminAlertService.toNotification(
            mapper.readValue(FIRING, GrafanaWebhook.class).alerts().get(0), null, admin);
        Notification notification = new Notification();
        notification.setType(request.type());
        notification.setTitle(request.title());
        notification.setBody(request.body());
        notification.setPayload(request.payload());

        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        String html = new EmailTemplateRenderer(engine, new FrontendProperties("http://user", "http://admin/"), List.of())
            .render(notification, admin);

        assertThat(html)
            .contains("CẢNH BÁO NGHIÊM TRỌNG")
            .contains("backend không phản hồi")
            .contains("11:00:00 30/11/2026")
            .contains("href=\"http://admin/monitoring\"")
            .contains("Xem trên Grafana")
            .doesNotContain("Kết thúc");
    }

    @Test
    void storesTheCapturedLogsInEveryAdminsPayload() throws Exception {
        when(contacts.findActiveAdmins()).thenReturn(List.of(admin(), admin()));
        when(notifications.create(any())).thenReturn(Optional.of(new Notification()));
        Map<String, Object> logs = Map.of("status", "ok", "kind", "error",
            "lines", List.of(Map.of("ts", "2026-11-30T03:59:00Z", "line", "ERROR [main] boom")));

        service.handle(mapper.readValue(FIRING, GrafanaWebhook.class), List.of(logs));

        ArgumentCaptor<NewNotification> captor = ArgumentCaptor.forClass(NewNotification.class);
        verify(notifications, times(2)).create(captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(sent -> assertThat(sent.payload()).containsEntry("logs", logs));
    }

    private static UserContact admin() {
        UserContact contact = new UserContact();
        contact.setUserId(UUID.randomUUID());
        contact.setFirebaseUid("uid-" + contact.getUserId());
        contact.setEmail("admin@jobbeacon.vn");
        contact.setStatus(UserStatus.ACTIVE);
        contact.setRole(UserRole.ADMIN);
        return contact;
    }

}
