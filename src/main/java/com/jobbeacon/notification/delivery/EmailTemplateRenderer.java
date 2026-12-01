package com.jobbeacon.notification.delivery;

import com.jobbeacon.notification.config.FrontendProperties;
import com.jobbeacon.notification.contact.UserContact;
import com.jobbeacon.notification.delivery.email.EmailVariables;
import com.jobbeacon.notification.notification.Notification;
import com.jobbeacon.notification.notification.NotificationType;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Renders {@code templates/email/<type>.html}, e.g. {@code job-match-digest.html} for JOB_MATCH_DIGEST. Variables every
 * email shares are set here; a type's own come from its {@link EmailVariables}.
 */
@Component
public class EmailTemplateRenderer {

    /** Served by the frontend from {@code public/email/}, so it is reachable wherever the frontend is. */
    static final String LOGO_PATH = "/email/jobbeacon-logo.png";
    /** The notifications page, whose settings section holds the job match switch. */
    static final String PREFERENCES_PATH = "/notifications";

    private final TemplateEngine templateEngine;
    private final FrontendProperties frontend;
    private final Map<NotificationType, EmailVariables> variablesByType;

    public EmailTemplateRenderer(TemplateEngine templateEngine, FrontendProperties frontend, List<EmailVariables> variables) {
        this.templateEngine = templateEngine;
        this.frontend = frontend;
        this.variablesByType = variables.stream().collect(Collectors.toMap(EmailVariables::type, Function.identity()));
    }

    public String render(Notification notification, UserContact contact) {
        String frontendUrl = trimTrailingSlash(frontend.baseUrl());
        Context context = new Context(Locale.of("vi"));
        context.setVariable("notification", notification);
        context.setVariable("payload", notification.getPayload());
        context.setVariable("displayName", StringUtils.hasText(contact.getDisplayName()) ? contact.getDisplayName().trim() : null);
        context.setVariable("frontendUrl", frontendUrl);
        context.setVariable("adminUrl", trimTrailingSlash(frontend.adminBaseUrl()));
        context.setVariable("logoUrl", frontendUrl + LOGO_PATH);
        context.setVariable("preferencesUrl", frontendUrl + PREFERENCES_PATH);
        EmailVariables typeVariables = variablesByType.get(notification.getType());
        if (typeVariables != null) {
            context.setVariables(typeVariables.variables(notification, frontendUrl));
        }
        return templateEngine.process(templateName(notification), context);
    }

    static String templateName(Notification notification) {
        return "email/" + notification.getType().name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static String trimTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
