package com.jobbeacon.notification.alert;

import com.jobbeacon.notification.config.AlertProperties;
import com.jobbeacon.notification.web.ApiException;
import com.jobbeacon.notification.web.ResponseGeneral;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Webhook for Grafana's contact point. Under {@code /internal}, which the gateway does not route, and guarded by a
 * shared bearer token because anyone on the internal network could otherwise post fake alerts to every admin.
 */
@Slf4j
@RestController
@RequestMapping("/internal/v1/alerts")
@RequiredArgsConstructor
public class AlertWebhookController {

    private static final String BEARER = "Bearer ";

    private final AlertProperties properties;
    private final AdminAlertService alerts;
    private final AlertLogFetcher logFetcher;

    @PostMapping("/grafana")
    public ResponseGeneral<AdminAlertService.Result> grafana(
        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
        @RequestBody GrafanaWebhook webhook
    ) {
        authorize(authorization);
        // Read the logs from Loki before AdminAlertService's transaction: no HTTP call while holding a DB connection.
        return ResponseGeneral.ofSuccess("Alerts received", alerts.handle(webhook, logFetcher.capture(webhook)));
    }

    private void authorize(String authorization) {
        String expected = properties.webhookToken();
        if (!StringUtils.hasText(expected)) {
            log.warn("Alert webhook called but ALERT_WEBHOOK_TOKEN is not set; rejecting");
            throw ApiException.unauthorized();
        }
        String given = authorization != null && authorization.startsWith(BEARER) ? authorization.substring(BEARER.length()) : "";
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
            throw ApiException.unauthorized();
        }
    }
}
