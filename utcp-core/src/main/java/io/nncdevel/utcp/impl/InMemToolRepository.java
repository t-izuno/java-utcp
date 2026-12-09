package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.annotation.SharedMutableState;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.spi.ConcurrentToolRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * Keeps manuals and tools in memory. Registered as the {@code in_memory} tool repository type, which takes no options.
 *
 * <p>
 * Safe for concurrent use: readers run in parallel, and every write leaves the manuals, their call templates and their
 * tools consistent with each other. Listings keep registration order and are snapshots that later writes do not change.
 */
public final class InMemToolRepository implements ConcurrentToolRepository {

    /** The value of {@code tool_repository_type}. */
    public static final String TYPE = "in_memory";

    // A read-write lock rather than synchronized: reads dominate (every tool call and search), and synchronized would pin
    // the virtual threads the client registers manuals on.
    @SharedMutableState(reason = "Guards the three tables of this repository; readers share it and writers hold it "
            + "exclusively.")
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    @SharedMutableState(reason = "The repository is the store of one client; all access to the tables goes through the read-"
            + "write lock.")
    private final Map<String, CallTemplate> callTemplates = new LinkedHashMap<>();
    @SharedMutableState(reason = "The repository is the store of one client; all access to the tables goes through the read-"
            + "write lock.")
    private final Map<String, UtcpManual> manuals = new LinkedHashMap<>();
    @SharedMutableState(reason = "The repository is the store of one client; all access to the tables goes through the read-"
            + "write lock.")
    private final Map<String, Tool> tools = new LinkedHashMap<>();

    /** Creates an empty repository. */
    public InMemToolRepository() {
        // No state beyond the empty tables.
    }

    /**
     * Saves a manual. The tools of a previously saved manual with the same name are removed first, so tools that the
     * new version no longer contains do not linger.
     */
    @Override
    public void saveManual(CallTemplate manualCallTemplate, UtcpManual manual) {
        String manualName = manualCallTemplate.name();
        Lock writeLock = lock.writeLock();
        writeLock.lock();
        try {
            removeManualLocked(manualName);
            callTemplates.put(manualName, manualCallTemplate);
            manuals.put(manualName, manual);
            manual.tools().forEach(tool -> tools.put(tool.name(), tool));
        } finally {
            writeLock.unlock();
        }
    }

    @Override
    public boolean removeManual(String manualName) {
        return write(() -> removeManualLocked(manualName));
    }

    /** Removes a tool from the tool table and from the manual that contains it. */
    @Override
    public boolean removeTool(String toolName) {
        return write(() -> {
            if (tools.remove(toolName) == null) {
                return false;
            }
            manuals.replaceAll((name, manual) -> withoutTool(manual, toolName));
            return true;
        });
    }

    @Override
    public Optional<Tool> getTool(String toolName) {
        return read(() -> Optional.ofNullable(tools.get(toolName)));
    }

    @Override
    public List<Tool> getTools() {
        return read(() -> List.copyOf(tools.values()));
    }

    @Override
    public Optional<List<Tool>> getToolsByManual(String manualName) {
        return read(() -> Optional.ofNullable(manuals.get(manualName)).map(UtcpManual::tools));
    }

    @Override
    public Optional<UtcpManual> getManual(String manualName) {
        return read(() -> Optional.ofNullable(manuals.get(manualName)));
    }

    @Override
    public List<UtcpManual> getManuals() {
        return read(() -> List.copyOf(manuals.values()));
    }

    @Override
    public Optional<CallTemplate> getManualCallTemplate(String manualName) {
        return read(() -> Optional.ofNullable(callTemplates.get(manualName)));
    }

    @Override
    public List<CallTemplate> getManualCallTemplates() {
        return read(() -> List.copyOf(callTemplates.values()));
    }

    private static UtcpManual withoutTool(UtcpManual manual, String toolName) {
        if (manual.tools().stream().noneMatch(t -> t.name().equals(toolName))) {
            return manual;
        }
        return manual.withTools(manual.tools().stream().filter(t -> !t.name().equals(toolName)).toList());
    }

    private boolean removeManualLocked(String manualName) {
        UtcpManual removed = manuals.remove(manualName);
        callTemplates.remove(manualName);
        if (removed == null) {
            return false;
        }
        removed.tools().forEach(tool -> tools.remove(tool.name()));
        return true;
    }

    private <T> T read(Supplier<T> action) {
        return locked(lock.readLock(), action);
    }

    private <T> T write(Supplier<T> action) {
        return locked(lock.writeLock(), action);
    }

    private static <T> T locked(Lock held, Supplier<T> action) {
        held.lock();
        try {
            return action.get();
        } finally {
            held.unlock();
        }
    }
}
