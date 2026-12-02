package com.jobbeacon.notification.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * System alerts from Grafana. {@code webhookToken} is the bearer token Grafana's contact point sends; when it is blank
 * the webhook rejects every call, so alerts never arrive unauthenticated by accident.
 *
 * <p>{@code lokiUrl} (base URL, e.g. {@code http://loki:3100}) lets each alert carry the alerting service's log lines
 * captured when it arrives (see {@code AlertLogFetcher}); blank = no capture. {@code logLines} caps the lines kept,
 * {@code logLineMaxLength} the length of one line (a stack trace is one line), {@code logLookback} how long before the
 * alert started to look.
 *
 * <p>{@code emailEnabled} also emails each alert to the admins; off (or unset) = in-app/SSE only.
 */
@ConfigurationProperties(prefix = "app.alerts")
public record AlertProperties(
    String webhookToken,
    String lokiUrl,
    Integer logLines,
    Integer logLineMaxLength,
    Duration logLookback,
    Boolean emailEnabled
) {

    public boolean emailEnabledOrDefault() {
        return Boolean.TRUE.equals(emailEnabled);
    }

    public int logLinesOrDefault() {
        return logLines == null || logLines <= 0 ? 30 : logLines;
    }

    public int logLineMaxLengthOrDefault() {
        return logLineMaxLength == null || logLineMaxLength <= 0 ? 4000 : logLineMaxLength;
    }

    public Duration logLookbackOrDefault() {
        return logLookback == null || logLookback.isNegative() ? Duration.ofMinutes(15) : logLookback;
    }
}
