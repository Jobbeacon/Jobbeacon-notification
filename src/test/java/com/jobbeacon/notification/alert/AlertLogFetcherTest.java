package com.jobbeacon.notification.alert;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobbeacon.notification.config.AlertProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Against a fake Loki ({@link HttpServer}) answering like {@code /loki/api/v1/query_range}. */
class AlertLogFetcherTest {

    private static final String TWO_ERRORS = """
        {"status":"success","data":{"resultType":"streams","result":[{"stream":{"service":"backend"},"values":[
          ["1796020000000000000","2026-11-30 14:00:00.000 ERROR [main] c.j.Foo - second\\njava.lang.IllegalStateException: boom"],
          ["1796019000000000000","2026-11-30 13:43:20.000 ERROR [main] c.j.Foo - first"]
        ]}]}}
        """;
    private static final String NO_LINES = """
        {"status":"success","data":{"resultType":"streams","result":[]}}
        """;
    private static final String ONE_INFO = """
        {"status":"success","data":{"resultType":"streams","result":[{"stream":{"service":"backend"},"values":[
          ["1796020000000000000","2026-11-30 14:00:00.000 INFO  [main] c.j.Foo - shutting down"]
        ]}]}}
        """;

    private final List<String> queries = new CopyOnWriteArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer loki;
    private volatile String errorAnswer = TWO_ERRORS;
    private volatile String anyAnswer = ONE_INFO;

    @BeforeEach
    void startLoki() throws IOException {
        loki = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        loki.createContext("/loki/api/v1/query_range", exchange -> {
            String query = URLDecoder.decode(exchange.getRequestURI().getRawQuery(), StandardCharsets.UTF_8);
            queries.add(query);
            byte[] body = (query.contains("ERROR") ? errorAnswer : anyAnswer).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        loki.start();
    }

    @AfterEach
    void stopLoki() {
        loki.stop(0);
    }

    private AlertLogFetcher fetcher(String url) {
        return new AlertLogFetcher(new AlertProperties("token", url, 30, 4000, Duration.ofMinutes(15), false), mapper);
    }

    private String lokiUrl() {
        return "http://127.0.0.1:" + loki.getAddress().getPort();
    }

    private static GrafanaWebhook.Alert alert(Map<String, String> labels) {
        return new GrafanaWebhook.Alert("firing", labels, Map.of(), "2026-11-30T14:00:00Z", "0001-01-01T00:00:00Z",
            null, null, null, "fp");
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsTheServiceErrorLinesOldestFirst() {
        Map<String, Object> capture = fetcher(lokiUrl()).capture(alert(Map.of("service", "backend")));

        assertThat(capture).containsEntry("status", "ok").containsEntry("kind", "error").containsEntry("service", "backend");
        List<Map<String, String>> lines = (List<Map<String, String>>) capture.get("lines");
        assertThat(lines).extracting(line -> line.get("line"))
            .containsExactly("2026-11-30 13:43:20.000 ERROR [main] c.j.Foo - first",
                "2026-11-30 14:00:00.000 ERROR [main] c.j.Foo - second\njava.lang.IllegalStateException: boom");
        assertThat(queries).hasSize(1);
        assertThat(queries.get(0)).contains("{service=\"backend\"}").contains("ERROR");
    }

    @Test
    void fallsBackToTheLastLinesWhenThereIsNoError() {
        errorAnswer = NO_LINES;

        Map<String, Object> capture = fetcher(lokiUrl()).capture(alert(Map.of("job", "backend")));

        assertThat(capture).containsEntry("status", "ok").containsEntry("kind", "recent");
        assertThat(queries).hasSize(2);
    }

    @Test
    void reportsEmptyWhenTheServiceLoggedNothing() {
        errorAnswer = NO_LINES;
        anyAnswer = NO_LINES;

        assertThat(fetcher(lokiUrl()).capture(alert(Map.of("service", "backend")))).containsEntry("status", "empty");
    }

    @Test
    void neverThrowsWhenLokiIsDown() {
        Map<String, Object> capture = fetcher("http://127.0.0.1:1").capture(alert(Map.of("service", "backend")));

        assertThat(capture).containsEntry("status", "unavailable");
    }

    @Test
    void refusesALabelThatCouldChangeTheQuery() {
        Map<String, Object> capture = fetcher(lokiUrl()).capture(alert(Map.of("service", "x\"} |= \"")));

        assertThat(capture).containsEntry("status", "no_service");
        assertThat(queries).isEmpty();
    }

    @Test
    void isOffWithoutALokiUrl() {
        assertThat(fetcher("").capture(alert(Map.of("service", "backend")))).containsEntry("status", "disabled");
    }
}
