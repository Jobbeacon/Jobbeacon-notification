package com.jobbeacon.notification.delivery.email;

import com.jobbeacon.notification.notification.Notification;
import com.jobbeacon.notification.notification.NotificationType;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriUtils;

/**
 * Turns the digest payload (as stored in {@code notification.payload}, snake_case keys) into {@link DigestJobCard}s.
 * Every field may be missing: payloads written before a field existed are rendered too.
 */
@Component
public class JobMatchDigestEmailVariables implements EmailVariables {

    /** Locations beyond this are summed up as "+N". */
    static final int MAX_LOCATIONS = 2;
    static final String RECOMMENDATIONS_PATH = "/recommendations";

    @Override
    public NotificationType type() {
        return NotificationType.JOB_MATCH_DIGEST;
    }

    @Override
    public Map<String, Object> variables(Notification notification, String frontendUrl) {
        Map<String, Object> payload = notification.getPayload() == null ? Map.of() : notification.getPayload();
        List<DigestJobCard> jobs = payload.get("jobs") instanceof Collection<?> items
            ? items.stream()
                .filter(Map.class::isInstance)
                .map(item -> card((Map<?, ?>) item, frontendUrl))
                .toList()
            : List.of();
        return Map.of("jobs", jobs, "moreJobsUrl", frontendUrl + RECOMMENDATIONS_PATH);
    }

    private static DigestJobCard card(Map<?, ?> job, String frontendUrl) {
        String title = text(job.get("title"));
        String company = text(job.get("company"));
        return new DigestJobCard(
            title == null ? "Việc làm" : title,
            company,
            link(text(job.get("url")), text(job.get("job_id")), frontendUrl),
            httpUrl(text(job.get("company_logo_url"))),
            initial(company != null ? company : title),
            SalaryFormatter.format(number(job.get("min_salary")), number(job.get("max_salary")), text(job.get("currency"))),
            locations(job.get("locations")));
    }

    /** The payload's url first, then the job's page on the frontend; null when there is neither. */
    static String link(String url, String jobId, String frontendUrl) {
        if (url != null) {
            return url;
        }
        return jobId == null ? null : frontendUrl + "/jobs/" + UriUtils.encodePathSegment(jobId, "UTF-8");
    }

    /** Only absolute http(s) logos: anything else would render as a broken image in the mail client. */
    private static String httpUrl(String value) {
        if (value == null) {
            return null;
        }
        try {
            String scheme = new URI(value).getScheme();
            return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) ? value : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static String initial(String name) {
        return name == null ? "J" : name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
    }

    private static String locations(Object value) {
        if (!(value instanceof Collection<?> items)) {
            return null;
        }
        List<String> names = items.stream().map(JobMatchDigestEmailVariables::text).filter(Objects::nonNull).toList();
        if (names.isEmpty()) {
            return null;
        }
        String shown = names.stream().limit(MAX_LOCATIONS).collect(Collectors.joining(", "));
        return names.size() > MAX_LOCATIONS ? shown + " +" + (names.size() - MAX_LOCATIONS) : shown;
    }

    private static Long number(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private static String text(Object value) {
        return value == null || !StringUtils.hasText(value.toString()) ? null : value.toString().trim();
    }
}
