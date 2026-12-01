package com.jobbeacon.notification.realtime;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Records what would be written to the client instead of writing it. Keeps the lifecycle callbacks the registry
 * installs, so a test can fire them as the servlet container would; {@link #fail()} makes every later send throw.
 */
public class CapturingEmitter extends SseEmitter {

    private final List<String> events = new CopyOnWriteArrayList<>();
    private volatile boolean failing;
    private volatile Throwable completedWithError;
    private Runnable completionCallback;
    private Runnable timeoutCallback;
    private Consumer<Throwable> errorCallback;

    @Override
    public void send(SseEventBuilder builder) throws IOException {
        if (failing) {
            throw new IOException("Broken pipe");
        }
        StringBuilder text = new StringBuilder();
        builder.build().forEach(part -> text.append(part.getData()));
        events.add(text.toString());
    }

    @Override
    public synchronized void onCompletion(Runnable callback) {
        completionCallback = callback;
        super.onCompletion(callback);
    }

    @Override
    public synchronized void onTimeout(Runnable callback) {
        timeoutCallback = callback;
        super.onTimeout(callback);
    }

    @Override
    public synchronized void onError(Consumer<Throwable> callback) {
        errorCallback = callback;
        super.onError(callback);
    }

    @Override
    public void completeWithError(Throwable ex) {
        completedWithError = ex;
        super.completeWithError(ex);
    }

    public List<String> events() {
        return events;
    }

    public Throwable completedWithError() {
        return completedWithError;
    }

    public void fail() {
        failing = true;
    }

    public void fireCompletion() {
        completionCallback.run();
    }

    public void fireTimeout() {
        timeoutCallback.run();
    }

    public void fireError(Throwable error) {
        errorCallback.accept(error);
    }
}
