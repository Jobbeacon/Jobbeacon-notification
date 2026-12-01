package com.jobbeacon.notification.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class SseEmitterRegistryTest {

    private final SseEmitterRegistry registry = new SseEmitterRegistry();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @Test
    void everyConnectionOfTheUserGetsTheEventOnce() {
        CapturingEmitter tab1 = registered(alice);
        CapturingEmitter tab2 = registered(alice);
        CapturingEmitter other = registered(bob);
        AtomicInteger built = new AtomicInteger();

        registry.send(alice, () -> {
            built.incrementAndGet();
            return SseEmitter.event().name("notification.created").data("hello");
        });

        // A fresh builder per connection: a shared one would repeat the data on the second tab.
        assertThat(built).hasValue(2);
        assertThat(tab1.events()).singleElement().satisfies(event -> assertThat(occurrences(event, "hello")).isOne());
        assertThat(tab2.events()).singleElement().satisfies(event -> assertThat(occurrences(event, "hello")).isOne());
        assertThat(other.events()).isEmpty();
    }

    @Test
    void sendToAllReachesEveryUser() {
        CapturingEmitter a = registered(alice);
        CapturingEmitter b = registered(bob);

        registry.sendToAll(ping());

        assertThat(a.events()).hasSize(1);
        assertThat(b.events()).hasSize(1);
    }

    @Test
    void sendingToAUserWithoutConnectionsDoesNothing() {
        registry.send(alice, ping());

        assertThat(registry.connectionCount()).isZero();
    }

    @Test
    void failedConnectionIsDroppedAndTheOthersStillReceive() {
        CapturingEmitter broken = registered(alice);
        CapturingEmitter healthy = registered(alice);
        broken.fail();

        registry.send(alice, ping());

        assertThat(healthy.events()).hasSize(1);
        assertThat(broken.completedWithError()).isInstanceOf(IOException.class);
        assertThat(registry.connectionCount()).isEqualTo(1);

        registry.send(alice, ping());
        assertThat(healthy.events()).hasSize(2);
    }

    /** Tomcat throws when the async context is used after its own error handling ran (client gone). */
    @Test
    void closedByContainerDoesNotStopTheOthers() {
        CapturingEmitter broken = new CapturingEmitter() {
            @Override
            public void completeWithError(Throwable ex) {
                throw new IllegalStateException("AsyncContext used after an error");
            }
        };
        registry.register(alice, broken);
        CapturingEmitter healthy = registered(bob);
        broken.fail();

        registry.sendToAll(ping());

        assertThat(healthy.events()).hasSize(1);
        assertThat(registry.connectionCount()).isEqualTo(1);
    }

    @Test
    void completionTimeoutAndErrorRemoveTheConnection() {
        CapturingEmitter completed = registered(alice);
        CapturingEmitter timedOut = registered(alice);
        CapturingEmitter errored = registered(bob);
        assertThat(registry.connectionCount()).isEqualTo(3);

        completed.fireCompletion();
        timedOut.fireTimeout();
        errored.fireError(new IOException("reset"));

        assertThat(registry.connectionCount()).isZero();
        registry.sendToAll(ping());
        assertThat(completed.events()).isEmpty();
        assertThat(timedOut.events()).isEmpty();
        assertThat(errored.events()).isEmpty();
    }

    @Test
    void userCanReconnectAfterTheLastConnectionWasRemoved() {
        registered(alice).fireCompletion();
        CapturingEmitter again = registered(alice);

        registry.send(alice, ping());

        assertThat(again.events()).hasSize(1);
    }

    private CapturingEmitter registered(UUID userId) {
        CapturingEmitter emitter = new CapturingEmitter();
        registry.register(userId, emitter);
        return emitter;
    }

    private static Supplier<SseEmitter.SseEventBuilder> ping() {
        return () -> SseEmitter.event().comment("ping");
    }

    private static int occurrences(String text, String part) {
        return text.split(part, -1).length - 1;
    }
}
