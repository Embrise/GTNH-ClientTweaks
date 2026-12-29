package gtnhclienttweaks.migration.discovery;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Session view and serialized persistence of paths confirmed before a disk scan stopped. */
final class StoppedScanSaves {
    private static final long SHUTDOWN_WAIT_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final Object LOCK = new Object();
    private static final Map<Path, Game> GAMES = new LinkedHashMap<>();
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(write -> {
        Thread thread = new Thread(write, "GTNH-Remember-Clients");
        thread.setDaemon(true);
        return thread;
    });
    private static boolean writing;
    private static boolean closing;

    static {
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(StoppedScanSaves::awaitAtShutdown, "GTNH-Flush-Clients"));
        } catch (IllegalStateException | SecurityException ignored) {
            // The daemon still makes a best effort if this JVM cannot register a hook.
        }
    }

    private StoppedScanSaves() {}

    static void submit(Path game, Collection<Path> paths, Consumer<Boolean> completed) {
        if (paths.isEmpty()) return;
        synchronized (LOCK) {
            if (!closing) {
                Game state = GAMES.computeIfAbsent(game, ignored -> new Game());
                state.queued.addAll(paths);
                if (completed != null) state.callbacks.add(completed);
                if (!writing) {
                    writing = true;
                    WRITER.execute(StoppedScanSaves::drain);
                }
                return;
            }
        }
        if (completed != null) completed.accept(false);
    }

    static List<Path> pending(Path game) {
        synchronized (LOCK) {
            Game state = GAMES.get(game);
            if (state == null) return Collections.emptyList();
            Set<Path> paths = new LinkedHashSet<>(state.failed);
            paths.addAll(state.inFlight);
            paths.addAll(state.queued);
            return new ArrayList<>(paths);
        }
    }

    private static void drain() {
        while (true) {
            Path game = null;
            Game state = null;
            List<Consumer<Boolean>> callbacks;
            synchronized (LOCK) {
                for (Map.Entry<Path, Game> entry : GAMES.entrySet()) {
                    if (!entry.getValue().queued.isEmpty()) {
                        game = entry.getKey();
                        state = entry.getValue();
                        break;
                    }
                }
                if (state == null) {
                    writing = false;
                    LOCK.notifyAll();
                    return;
                }
                state.inFlight.addAll(state.failed);
                state.inFlight.addAll(state.queued);
                state.queued.clear();
                state.failed.clear();
                callbacks = new ArrayList<>(state.callbacks);
                state.callbacks.clear();
            }
            boolean saved = false;
            try {
                KnownClients.merge(game, state.inFlight, Collections.emptyList());
                saved = true;
            } catch (IOException | RuntimeException ignored) {
                // Failed paths still appear when the page is reopened in this session.
            }
            synchronized (LOCK) {
                if (!saved) state.failed.addAll(state.inFlight);
                state.inFlight.clear();
                // A new stop during I/O owns its own queue, even if it contains the same path.
                if (state.failed.isEmpty() && state.queued.isEmpty()) GAMES.remove(game);
            }
            for (Consumer<Boolean> callback : callbacks) {
                try { callback.accept(saved); }
                catch (RuntimeException ignored) { /* One listener must not strand later saves. */ }
            }
        }
    }

    private static void awaitAtShutdown() {
        long began = System.nanoTime();
        synchronized (LOCK) {
            closing = true;
            while (writing) {
                long remaining = SHUTDOWN_WAIT_NANOS - (System.nanoTime() - began);
                if (remaining <= 0) return;
                try { TimeUnit.NANOSECONDS.timedWait(LOCK, remaining); }
                catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static final class Game {
        final Set<Path> queued = new LinkedHashSet<>();
        final Set<Path> inFlight = new LinkedHashSet<>();
        final Set<Path> failed = new LinkedHashSet<>();
        final List<Consumer<Boolean>> callbacks = new ArrayList<>();
    }
}
