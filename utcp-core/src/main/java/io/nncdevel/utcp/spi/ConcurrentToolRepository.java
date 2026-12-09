package io.nncdevel.utcp.spi;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import java.util.List;
import java.util.Optional;

/** Stores registered manuals and their tools. Implementations must be safe for concurrent use. */
public interface ConcurrentToolRepository {

    /**
     * Saves a manual and its tools, replacing a manual with the same name.
     *
     * @param manualCallTemplate the call template of the manual; its name is the manual name
     * @param manual the manual
     */
    void saveManual(CallTemplate manualCallTemplate, UtcpManual manual);

    /**
     * Removes a manual and its tools.
     *
     * @param manualName the manual name
     * @return {@code true} if the manual existed
     */
    boolean removeManual(String manualName);

    /**
     * Removes a tool.
     *
     * @param toolName the tool name
     * @return {@code true} if the tool existed
     */
    boolean removeTool(String toolName);

    /**
     * Returns a tool.
     *
     * @param toolName the tool name
     * @return the tool
     */
    Optional<Tool> getTool(String toolName);

    /**
     * Returns every tool.
     *
     * @return the tools
     */
    List<Tool> getTools();

    /**
     * Returns the tools of a manual.
     *
     * @param manualName the manual name
     * @return the tools, or empty when the manual is not registered
     */
    Optional<List<Tool>> getToolsByManual(String manualName);

    /**
     * Returns a manual.
     *
     * @param manualName the manual name
     * @return the manual
     */
    Optional<UtcpManual> getManual(String manualName);

    /**
     * Returns every manual.
     *
     * @return the manuals
     */
    List<UtcpManual> getManuals();

    /**
     * Returns the call template a manual was registered with.
     *
     * @param manualName the manual name
     * @return the call template
     */
    Optional<CallTemplate> getManualCallTemplate(String manualName);

    /**
     * Returns the call templates of every manual.
     *
     * @return the call templates
     */
    List<CallTemplate> getManualCallTemplates();
}
