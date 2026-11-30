package com.jobbeacon.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Base URLs of the web apps, for links in emails: the user site and the admin site (system alerts). */
@ConfigurationProperties(prefix = "app.frontend")
public record FrontendProperties(String baseUrl, String adminBaseUrl) {
}
