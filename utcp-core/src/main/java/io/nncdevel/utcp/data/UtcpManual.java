package io.nncdevel.utcp.data;

import java.util.List;
import java.util.Objects;

/**
 * The set of tools a provider offers.
 *
 * @param utcpVersion the UTCP specification version the manual follows
 * @param manualVersion the version of the manual itself
 * @param tools the tools
 */
public record UtcpManual(String utcpVersion, String manualVersion, List<Tool> tools) {

    /** Default value of {@code manual_version}. */
    public static final String DEFAULT_MANUAL_VERSION = "1.0.0";

    /** Validates and copies the components. */
    public UtcpManual {
        Objects.requireNonNull(utcpVersion, "utcpVersion");
        Objects.requireNonNull(manualVersion, "manualVersion");
        tools = List.copyOf(tools);
    }

    /**
     * Creates a manual for the supported specification version.
     *
     * @param tools the tools
     * @return the manual
     */
    public static UtcpManual of(List<Tool> tools) {
        return new UtcpManual(UtcpVersion.SPEC_VERSION, DEFAULT_MANUAL_VERSION, tools);
    }

    /**
     * Returns a copy with other tools.
     *
     * @param newTools the tools
     * @return the copied manual
     */
    public UtcpManual withTools(List<Tool> newTools) {
        return new UtcpManual(utcpVersion, manualVersion, newTools);
    }
}
