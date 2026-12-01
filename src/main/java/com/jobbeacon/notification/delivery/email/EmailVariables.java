package com.jobbeacon.notification.delivery.email;

import com.jobbeacon.notification.notification.Notification;
import com.jobbeacon.notification.notification.NotificationType;
import java.util.Map;

/**
 * Template variables that only one notification type's email needs, prepared in code so the template only lays them
 * out. Each implementation is a Spring bean, picked up by {@code EmailTemplateRenderer}.
 */
public interface EmailVariables {

    NotificationType type();

    /** @param frontendUrl the web app's base URL, without a trailing slash */
    Map<String, Object> variables(Notification notification, String frontendUrl);
}
