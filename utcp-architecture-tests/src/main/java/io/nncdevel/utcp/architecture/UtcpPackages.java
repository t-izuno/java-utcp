package io.nncdevel.utcp.architecture;

import java.util.List;
import java.util.Optional;

/**
 * The package layout of java-utcp as seen by the rules: the core packages, the root package of each module, and the
 * core packages that protocol modules may use.
 *
 * <p>
 * Classes are named by strings because this module must not depend on utcp-core (see the module POM).
 */
final class UtcpPackages {

    /** The root package of the project; utcp-core owns it and every subpackage that no module root below claims. */
    static final String ROOT = "io.nncdevel.utcp";

    /** The root package of utcp-examples, which nothing may depend on. */
    static final String EXAMPLES = ROOT + ".examples";

    /** The root package of the protocol module that other protocol modules may depend on. */
    static final String OPENAPI = ROOT + ".openapi";

    /** The root packages of the protocol modules. */
    static final List<String> PROTOCOL_MODULES = List.of(OPENAPI, ROOT + ".http", ROOT + ".text", ROOT + ".file",
            ROOT + ".cli", ROOT + ".mcp", ROOT + ".websocket", ROOT + ".socket");

    /** The root package of this rules module. */
    static final String ARCHITECTURE = ROOT + ".architecture";

    /**
     * The core packages that protocol modules may use; everything else in the core, including the root package, is off
     * limits.
     */
    static final List<String> CORE_PACKAGES_FOR_PROTOCOLS = List.of(ROOT + ".spi", ROOT + ".data",
            ROOT + ".exception", ROOT + ".registry", ROOT + ".client", ROOT + ".json", ROOT + ".security",
            ROOT + ".annotation");

    private UtcpPackages() {
    }

    /**
     * Returns the root package of the protocol module that owns a package.
     *
     * @param packageName the package name
     * @return the module root, or empty when the package is not in a protocol module
     */
    static Optional<String> protocolModuleOf(String packageName) {
        return PROTOCOL_MODULES.stream().filter(root -> isInOrUnder(packageName, root)).findFirst();
    }

    /**
     * Tests if a package belongs to utcp-core.
     *
     * @param packageName the package name
     * @return {@code true} if the package is the project root or a subpackage that no other module owns
     */
    static boolean isCore(String packageName) {
        return isInOrUnder(packageName, ROOT) && protocolModuleOf(packageName).isEmpty()
                && !isInOrUnder(packageName, EXAMPLES) && !isInOrUnder(packageName, ARCHITECTURE);
    }

    /**
     * Tests if a core package may be used by protocol modules.
     *
     * @param packageName the package name of a core class
     * @return {@code true} if the package is one of {@link #CORE_PACKAGES_FOR_PROTOCOLS} or below one
     */
    static boolean isCorePackageForProtocols(String packageName) {
        return CORE_PACKAGES_FOR_PROTOCOLS.stream().anyMatch(allowed -> isInOrUnder(packageName, allowed));
    }

    /**
     * Tests if a package is a given package or one of its subpackages.
     *
     * @param packageName the package name
     * @param root the package that may contain it
     * @return {@code true} if {@code packageName} equals {@code root} or starts with {@code root.}
     */
    static boolean isInOrUnder(String packageName, String root) {
        return packageName.equals(root) || packageName.startsWith(root + ".");
    }
}
