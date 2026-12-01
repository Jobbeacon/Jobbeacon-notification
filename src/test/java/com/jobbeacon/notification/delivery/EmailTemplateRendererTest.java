package com.jobbeacon.notification.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.jobbeacon.notification.config.FrontendProperties;
import com.jobbeacon.notification.contact.UserContact;
import com.jobbeacon.notification.delivery.email.JobMatchDigestEmailVariables;
import com.jobbeacon.notification.notification.Notification;
import com.jobbeacon.notification.notification.NotificationType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** Renders the real digest template with the same SpEL dialect Spring Boot configures. */
class EmailTemplateRendererTest {

    private final EmailTemplateRenderer renderer =
        new EmailTemplateRenderer(templateEngine(), new FrontendProperties("http://localhost:3000/", "http://localhost:3001/"),
            List.of(new JobMatchDigestEmailVariables()));

    @Test
    void jobLinksUseUrlThenJobIdAndNoLinkWithoutEither() {
        UUID jobId = UUID.randomUUID();
        String html = renderer.render(digest(
            job("With url", "https://jobs.example.com/1", (String) null),
            job("With id", null, jobId),
            job("Without link", null, (String) null)), contact("An"));

        assertThat(html).contains("href=\"https://jobs.example.com/1\"");
        assertThat(html).contains("href=\"http://localhost:3000/jobs/" + jobId + "\"");
        assertThat(html).contains(">Without link</span>");
        assertThat(html).doesNotContain("/jobs/null").doesNotContain("3000//jobs");
        assertThat(html).contains(">An</span></span>,");
    }

    @Test
    void blankUrlFallsBackToEncodedJobIdOrNoLink() {
        String html = renderer.render(digest(
            job("Blank url", "  ", "a b/c?d"),
            job("Blank both", "", " ")), contact("An"));

        assertThat(html).doesNotContain("href=\"\"").doesNotContain("href=\"  \"");
        assertThat(html).contains("href=\"http://localhost:3000/jobs/a%20b%2Fc%3Fd\"");
        assertThat(html).contains(">Blank both</span>");
    }

    @Test
    void greetingWithoutDisplayName() {
        String html = renderer.render(digest(job("Job", null, (String) null)), contact(" "));

        assertThat(html).contains("Xin chào,").doesNotContain("Xin chào  ");
    }

    @Test
    void cardShowsSalaryLocationsLogoAndSharedLinks() {
        Map<String, Object> job = job("Java Developer", null, "j-1");
        job.put("company", "Acme");
        job.put("min_salary", 10_000_000);
        job.put("max_salary", 25_000_000L);
        job.put("currency", "VND");
        job.put("locations", List.of("Hà Nội", "Đà Nẵng", "Hồ Chí Minh"));
        job.put("company_logo_url", "https://cdn.example.com/acme.png");

        String html = renderer.render(digest(job), contact("An"));

        assertThat(html).contains(">10 - 25 triệu</span>").contains(">Hà Nội, Đà Nẵng +1</span>");
        assertThat(html).contains("src=\"https://cdn.example.com/acme.png\"");
        assertThat(html).contains("src=\"http://localhost:3000/email/jobbeacon-logo.png\"");
        assertThat(html).contains("href=\"http://localhost:3000/notifications\"");
        assertThat(html).contains("href=\"http://localhost:3000/recommendations\"");
        assertThat(html).contains("tìm thấy 1 việc làm");
    }

    @Test
    void oldPayloadWithoutTheNewFieldsStillRenders() {
        Map<String, Object> job = job("Old job", null, "j-2");
        job.put("company", "beta corp");
        job.put("company_logo_url", "javascript:alert(1)");

        String html = renderer.render(digest(job), contact("An"));

        assertThat(html).contains(">Thỏa thuận</span>").doesNotContain("javascript:");
        assertThat(html).contains(">B</span>");
    }

    private static Notification digest(Map<?, ?>... jobs) {
        Notification notification = new Notification();
        notification.setType(NotificationType.JOB_MATCH_DIGEST);
        notification.setTitle("Có việc làm phù hợp");
        notification.setPayload(Map.of("jobs", List.of(jobs)));
        return notification;
    }

    /** A HashMap, as missing keys must read as null like in a payload loaded from jsonb. */
    private static Map<String, Object> job(String title, String url, UUID jobId) {
        return job(title, url, jobId == null ? null : jobId.toString());
    }

    private static Map<String, Object> job(String title, String url, String jobId) {
        Map<String, Object> job = new HashMap<>();
        job.put("title", title);
        job.put("url", url);
        job.put("job_id", jobId);
        return job;
    }

    private static UserContact contact(String displayName) {
        UserContact contact = new UserContact();
        contact.setDisplayName(displayName);
        return contact;
    }

    private static SpringTemplateEngine templateEngine() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }
}
