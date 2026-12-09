package io.nncdevel.utcp.mcp;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpError;
import io.nncdevel.utcp.annotation.SharedMutableState;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps one persistent MCP session per manual and server, reopens sessions that failed, and closes them.
 *
 * <p>
 * The specification asks for persistent sessions with automatic recovery, isolated "per server configuration and
 * credentials" ({@code docs/protocols/mcp.md}, "Security Features"). A session belongs to one manual and server name,
 * and remembers the configuration and credentials it was opened with; a call with a different configuration (for
 * example after a variable changed) closes it and opens a new one, so sessions are never shared across configurations
 * or manuals.
 *
 * <p>
 * Instances are thread-safe. Sessions of different servers open concurrently; calls on one session run concurrently, as
 * the SDK client allows.
 */
final class McpSessions implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(McpSessions.class);

    private final McpConnector connector;

    @SharedMutableState(reason = "Sessions of the owning client, keyed by manual and server name, so manuals never see"
            + " each other's sessions. Each slot guards its session with its own lock; slots are never removed, so a"
            + " lock holder never works on a slot that close() cannot reach.")
    private final ConcurrentHashMap<SessionKey, Slot> slots = new ConcurrentHashMap<>();

    @SharedMutableState(reason = "Set once by close(); checked under each slot lock so that no session opens after"
            + " close() has visited the slot.")
    private volatile boolean closed;

    /**
     * Creates an empty session store.
     *
     * @param connector opens sessions
     */
    McpSessions(McpConnector connector) {
        this.connector = Objects.requireNonNull(connector, "connector");
    }

    /**
     * Runs an operation on the session of a server, opening the session when needed.
     *
     * <p>
     * An {@link McpError} is the server's answer and leaves the session open. Any other failure means the session is
     * broken: it is closed, and the cached OAuth2 token is dropped in case the server rejected it. An idempotent
     * operation, such as listing tools or reading a resource, is then retried once on a new session. A tool call is not
     * retried, because the server may already have run it; the next call opens a new session.
     *
     * @param <T> the result type
     * @param target the manual, server, and connection
     * @param idempotent whether the operation may be repeated on a new session
     * @param operation the operation
     * @return the result of the operation
     * @throws McpError if the server answers with an error
     * @throws UtcpException if the session cannot be opened or fails, or its OAuth2 token cannot be fetched
     * @throws IllegalStateException if the store is closed
     */
    <T> T call(Target target, boolean idempotent, Function<McpSyncClient, T> operation) {
        return runOnSession(target, operation, failure -> {
            if (!idempotent) {
                throw new UtcpException("The session of MCP server '" + target.serverName() + "' failed; it was"
                        + " closed and will be reopened by the next call", failure);
            }
            LOG.debug("The session of MCP server '{}' failed; retrying on a new session", target.serverName(), failure);
            return runOnSession(target, operation, again -> {
                UtcpException retryFailure = new UtcpException("The session of MCP server '" + target.serverName()
                        + "' failed again after it was reopened", again);
                retryFailure.addSuppressed(failure);
                throw retryFailure;
            });
        });
    }

    /**
     * Runs an operation on the session of a server. A failure other than the server's answer discards the session and
     * is handed to {@code onBroken}, whose result or exception the call then returns or throws.
     */
    private <T> T runOnSession(Target target, Function<McpSyncClient, T> operation,
            Function<RuntimeException, T> onBroken) {
        Session session = open(target);
        refreshCredentials(target, session);
        try {
            return operation.apply(session.client());
        } catch (McpError e) {
            throw e;
        } catch (RuntimeException e) {
            discard(target, session);
            return onBroken.apply(e);
        }
    }

    /**
     * Refreshes the bearer token of a session. A token that cannot be fetched does not break the session, so the
     * session stays open and the next call tries again.
     */
    private static void refreshCredentials(Target target, Session session) {
        try {
            session.connected().refreshCredentials().run();
        } catch (UtcpException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new UtcpException("Could not get an OAuth2 token for MCP server '" + target.serverName() + "'", e);
        }
    }

    /**
     * Closes the sessions of a manual.
     *
     * @param manualName the manual name
     */
    void release(String manualName) {
        for (Map.Entry<SessionKey, Slot> entry : slots.entrySet()) {
            if (entry.getKey().manualName().equals(manualName)) {
                closeSlot(entry.getKey(), entry.getValue());
            }
        }
    }

    /** Closes every session; later calls fail. Failures to close are logged. */
    @Override
    public void close() {
        closed = true;
        slots.forEach(McpSessions::closeSlot);
    }

    private Session open(Target target) {
        SessionKey key = new SessionKey(target.manualName(), target.serverName());
        Slot slot = slots.computeIfAbsent(key, k -> new Slot());
        slot.lock.lock();
        try {
            if (closed) {
                throw new IllegalStateException("The MCP protocol is closed");
            }
            Session current = slot.session;
            if (current != null && current.connection().equals(target.connection())) {
                return current;
            }
            if (current != null) {
                slot.session = null;
                McpConnector.close(key.serverName(), current.client());
            }
            Session created = new Session(target.connection(), connect(target));
            slot.session = created;
            return created;
        } finally {
            slot.lock.unlock();
        }
    }

    private McpConnector.Connected connect(Target target) {
        Connection connection = target.connection();
        try {
            return connector.connect(target.serverName(), connection.server(), connection.auth(), target.rootDir());
        } catch (UtcpException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new UtcpException("Could not open a session with MCP server '" + target.serverName() + "'", e);
        }
    }

    /** Empties a slot if it still holds the given session, without closing the session. */
    private static void clearIfCurrent(Slot slot, Session session) {
        slot.lock.lock();
        try {
            if (session.equals(slot.session)) {
                slot.session = null;
            }
        } finally {
            slot.lock.unlock();
        }
    }

    private void discard(Target target, Session session) {
        clearIfCurrent(Objects.requireNonNull(slots.get(new SessionKey(target.manualName(), target.serverName())),
                "open() created the slot, and slots are never removed"), session);
        McpConnector.close(target.serverName(), session.client());
        OAuth2Auth auth = session.connection().auth();
        if (auth != null) {
            connector.invalidate(auth);
        }
    }

    private static void closeSlot(SessionKey key, Slot slot) {
        slot.lock.lock();
        try {
            Session session = slot.session;
            slot.session = null;
            if (session != null) {
                McpConnector.close(key.serverName(), session.client());
            }
        } finally {
            slot.lock.unlock();
        }
    }

    /**
     * What a session is opened with. Two connections are equal only when the server entry and the credentials are, so a
     * session is never reused for another configuration.
     *
     * @param server the server entry, with variables substituted
     * @param auth the OAuth2 credentials sent as the bearer token, or {@code null} when none apply
     */
    record Connection(McpServerConfig server, @Nullable OAuth2Auth auth) {
    }

    /**
     * The session an operation runs on.
     *
     * @param manualName the manual the session belongs to
     * @param serverName the server name within the manual
     * @param connection the configuration and credentials
     * @param rootDir the directory that relative working directories are resolved against
     */
    record Target(String manualName, String serverName, Connection connection, Path rootDir) {
    }

    /** Identifies a slot. */
    private record SessionKey(String manualName, String serverName) {
    }

    /** An open session and what it was opened with. */
    private record Session(Connection connection, McpConnector.Connected connected) {

        /**
         * Returns the SDK client of the session.
         *
         * @return the client
         */
        McpSyncClient client() {
            return connected.client();
        }
    }

    /** The session of one manual and server; the lock makes concurrent first calls share one session. */
    private static final class Slot {

        private final ReentrantLock lock = new ReentrantLock();

        private @Nullable Session session;
    }
}
