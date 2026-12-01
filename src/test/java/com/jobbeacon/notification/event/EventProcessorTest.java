package com.jobbeacon.notification.event;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventProcessorTest {

    private final ProcessedEventRepository processedEvents = mock(ProcessedEventRepository.class);
    private final EventHandler handler = handlerFor("KNOWN");
    private final EventProcessor processor = new EventProcessor(List.of(handler), processedEvents);

    @Test
    void newEventIsClaimedThenHandled() {
        EventEnvelope envelope = envelope("KNOWN");
        when(processedEvents.insertIfAbsent(eq(envelope.eventId()), eq("KNOWN"), any())).thenReturn(1);

        processor.process(envelope);

        verify(handler).handle(envelope);
    }

    @Test
    void alreadyClaimedEventIsSkipped() {
        EventEnvelope envelope = envelope("KNOWN");
        when(processedEvents.insertIfAbsent(eq(envelope.eventId()), eq("KNOWN"), any())).thenReturn(0);

        processor.process(envelope);

        verify(handler, never()).handle(any());
    }

    @Test
    void eventWithoutHandlerIsNotRecorded() {
        processor.process(envelope("UNKNOWN"));

        verifyNoInteractions(processedEvents);
    }

    @Test
    void twoHandlersForOneTypeAreRejected() {
        assertThatThrownBy(() -> new EventProcessor(List.of(handlerFor("X"), handlerFor("X")), processedEvents))
            .isInstanceOf(IllegalStateException.class);
    }

    private static EventHandler handlerFor(String eventType) {
        EventHandler handler = mock(EventHandler.class);
        when(handler.eventType()).thenReturn(eventType);
        return handler;
    }

    private static EventEnvelope envelope(String eventType) {
        return new EventEnvelope(UUID.randomUUID(), eventType, Instant.now(), "test", UUID.randomUUID(), null);
    }
}
