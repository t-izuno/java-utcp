package io.nncdevel.utcp.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.core.importer.Location;

/**
 * Leaves the classes of this rules module out of an import.
 *
 * <p>
 * utcp-core analyzes the project root package {@code io.nncdevel.utcp}, and this module is on its test classpath, so
 * without this option the rules themselves would be imported as if they were core classes.
 */
public final class DoNotIncludeArchitectureRules implements ImportOption {

    private static final String RULES_PATH = "/" + UtcpPackages.ARCHITECTURE.replace('.', '/') + "/";

    /** Creates the option; ArchUnit instantiates it through this constructor. */
    public DoNotIncludeArchitectureRules() {
        // Stateless; nothing to initialize.
    }

    @Override
    public boolean includes(Location location) {
        return !location.contains(RULES_PATH);
    }
}
