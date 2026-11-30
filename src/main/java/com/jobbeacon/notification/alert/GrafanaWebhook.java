package com.jobbeacon.notification.alert;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.util.List;
import java.util.Map;

/**
 * Body of a Grafana Alerting webhook contact point (one notification per alert group). Grafana sends camelCase,
 * unlike the snake_case this service uses elsewhere, hence the explicit naming. Only the fields used are mapped.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
public record GrafanaWebhook(
    String status,
    List<Alert> alerts,
    @JsonProperty("externalURL") String externalUrl
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
    public record Alert(
        /** {@code firing} or {@code resolved}. */
        String status,
        Map<String, String> labels,
        Map<String, String> annotations,
        String startsAt,
        String endsAt,
        @JsonProperty("generatorURL") String generatorUrl,
        @JsonProperty("dashboardURL") String dashboardUrl,
        @JsonProperty("panelURL") String panelUrl,
        String fingerprint
    ) {
    }
}
