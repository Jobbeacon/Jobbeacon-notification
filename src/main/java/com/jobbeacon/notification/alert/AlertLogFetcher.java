package com.jobbeacon.notification.alert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobbeacon.notification.config.AlertProperties;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Captures the log lines of the alerting service from Loki when an alert arrives, so the admin sees them with the alert
 * (stored in the notification payload) instead of having to dig through Grafana, and still sees them after Loki's
 * retention dropped them.
 *
 * <p>ERROR lines from {@code lookback} before the alert started until now (or until it resolved); when there are none
 * (a service that died without logging an error, say) the last lines of any level instead. Never throws: a Loki
 * outage must not lose the alert itself.
 */
@Slf4j
@Component
public class AlertLogFetcher {

    /** Loki label values are service names; anything else is refused so it cannot change the LogQL query. */
    private static final Pattern SAFE_LABEL = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    /** Matches the logback pattern "%d %-5level [%thread] ..." of every service. */
    private static final String ERROR_FILTER = " |~ \" ERROR +\\\\[\"";
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final AlertProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    public AlertLogFetcher(AlertProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /** One capture per alert, in the webhook's order. */
    public List<Map<String, Object>> capture(GrafanaWebhook webhook) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (webhook.alerts() != null) {
            for (GrafanaWebhook.Alert alert : webhook.alerts()) {
                result.add(capture(alert));
            }
        }
        return result;
    }

    Map<String, Object> capture(GrafanaWebhook.Alert alert) {
        Map<String, String> labels = alert.labels() == null ? Map.of() : alert.labels();
        String service = StringUtils.hasText(labels.get("service")) ? labels.get("service") : labels.get("job");
        Map<String, Object> capture = new LinkedHashMap<>();
        if (!StringUtils.hasText(properties.lokiUrl())) {
            capture.put("status", "disabled");
            return capture;
        }
        if (!StringUtils.hasText(service) || !SAFE_LABEL.matcher(service.trim()).matches()) {
            capture.put("status", "no_service");
            return capture;
        }
        service = service.trim();
        Instant now = Instant.now();
        Instant start = parse(alert.startsAt(), now);
        Instant end = "resolved".equalsIgnoreCase(alert.status()) ? parse(alert.endsAt(), now) : now;
        Instant from = start.minus(properties.logLookbackOrDefault());
        Instant to = end.isBefore(from) ? now : end.plusSeconds(60);
        capture.put("service", service);
        capture.put("from", from.toString());
        capture.put("to", to.toString());
        try {
            String selector = "{service=\"" + service + "\"}";
            List<Map<String, String>> lines = query(selector + ERROR_FILTER, from, to);
            String kind = "error";
            if (lines.isEmpty()) {
                lines = query(selector, from, to);
                kind = "recent";
            }
            capture.put("status", lines.isEmpty() ? "empty" : "ok");
            capture.put("kind", kind);
            capture.put("lines", lines);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            capture.put("status", "unavailable");
        } catch (Exception e) {
            log.warn("Cannot read logs of {} from Loki for an alert: {}", service, e.toString());
            capture.put("status", "unavailable");
        }
        return capture;
    }

    /** Newest {@code limit} lines in the window, returned oldest first so they read like a log file. */
    private List<Map<String, String>> query(String logql, Instant from, Instant to) throws Exception {
        String url = properties.lokiUrl().replaceAll("/+$", "") + "/loki/api/v1/query_range"
            + "?query=" + encode(logql)
            + "&start=" + from.toEpochMilli() + "000000"
            + "&end=" + to.toEpochMilli() + "000000"
            + "&limit=" + properties.logLinesOrDefault()
            + "&direction=backward";
        HttpResponse<String> response = http.send(
            HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build(),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Loki answered " + response.statusCode());
        }
        List<long[]> order = new ArrayList<>();
        List<Map<String, String>> lines = new ArrayList<>();
        for (JsonNode stream : objectMapper.readTree(response.body()).path("data").path("result")) {
            for (JsonNode value : stream.path("values")) {
                long nanos = Long.parseLong(value.path(0).asText("0"));
                Map<String, String> line = new LinkedHashMap<>();
                line.put("ts", Instant.ofEpochSecond(0, nanos).toString());
                line.put("line", truncate(value.path(1).asText("")));
                order.add(new long[] {nanos, lines.size()});
                lines.add(line);
            }
        }
        order.sort(Comparator.comparingLong(entry -> entry[0]));
        List<Map<String, String>> sorted = new ArrayList<>(lines.size());
        for (long[] entry : order) {
            sorted.add(lines.get((int) entry[1]));
        }
        int limit = properties.logLinesOrDefault();
        return sorted.size() <= limit ? sorted : sorted.subList(sorted.size() - limit, sorted.size());
    }

    private String truncate(String line) {
        String trimmed = line.stripTrailing();
        int max = properties.logLineMaxLengthOrDefault();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max) + "…";
    }

    private static Instant parse(String value, Instant fallback) {
        if (!StringUtils.hasText(value)) {
            return fallback;
        }
        try {
            Instant time = Instant.parse(value.trim());
            // Grafana sends 0001-01-01T00:00:00Z for "no time".
            return time.getEpochSecond() <= 0 ? fallback : time;
        } catch (DateTimeParseException e) {
            return fallback;
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
