package net.minestom.server.thread;

import net.minestom.server.Tickable;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnvTest
class TickThreadIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    @Test
    void tickOverrideCanRecoverAfterAnError(Env env) {
        var error = new AssertionError("tick failed");
        var handled = new AtomicReference<Throwable>();
        env.process().exception().setExceptionHandler(handled::set);
        var failFirstTick = new AtomicBoolean(true);
        var dispatcher = new ThreadDispatcherImpl<Object, Tickable>(ThreadProvider.counter(), 1,
                _ -> new TickThread("test-tick-thread") {
                    @Override
                    protected void tick() {
                        if (failFirstTick.getAndSet(false)) throw error;
                    }
                });
        dispatcher.createPartition(new Object());

        dispatcher.start();
        try {
            assertTimeoutPreemptively(TIMEOUT, () -> dispatcher.updateAndAwait(0));
            assertSame(error, handled.get());
            assertTimeoutPreemptively(TIMEOUT, () -> dispatcher.updateAndAwait(1));
            assertTrue(dispatcher.isAlive());
        } finally {
            dispatcher.shutdown();
        }
    }

    @Test
    void exceptionHandlerFailureReleasesCurrentTickAndRejectsNextTick(Env env) {
        var handlerFailure = new IllegalStateException("handler failed");
        var elementFailure = new AssertionError("element failed");
        env.process().exception().setExceptionHandler(_ -> {
            throw handlerFailure;
        });
        ThreadDispatcher<Object, Tickable> dispatcher = ThreadDispatcher.singleThread();
        var partition = new Object();
        dispatcher.createPartition(partition);
        dispatcher.updateElement(_ -> { throw elementFailure; }, partition);

        dispatcher.start();
        try {
            assertTimeoutPreemptively(TIMEOUT, () -> dispatcher.updateAndAwait(0));
            var failure = assertTimeoutPreemptively(TIMEOUT,
                    () -> assertThrows(IllegalStateException.class, () -> dispatcher.updateAndAwait(1)));
            assertSame(handlerFailure, failure.getCause());
            assertEquals(1, handlerFailure.getSuppressed().length);
            assertSame(elementFailure, handlerFailure.getSuppressed()[0]);
        } finally {
            dispatcher.shutdown();
        }
    }

    @Test
    void unstartedDispatcherMayBeEmptyButCannotTickWork() {
        ThreadDispatcher<Object, Tickable> dispatcher = ThreadDispatcher.singleThread();
        assertDoesNotThrow(() -> dispatcher.updateAndAwait(0));
        assertEquals(Thread.State.NEW, dispatcher.threads().getFirst().getState());
        dispatcher.createPartition(new Object());
        assertTimeoutPreemptively(TIMEOUT,
                () -> assertThrows(IllegalStateException.class, () -> dispatcher.updateAndAwait(1)));
    }
}
