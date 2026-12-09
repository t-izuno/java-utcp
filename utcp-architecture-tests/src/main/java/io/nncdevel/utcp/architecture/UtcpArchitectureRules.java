package io.nncdevel.utcp.architecture;

import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;

/**
 * All architecture rules of java-utcp. A module runs them from {@code ArchitectureTest} directly under its root
 * package:
 *
 * <pre>{@code
 * @AnalyzeClasses(packages = "io.nncdevel.utcp.http", importOptions = ImportOption.DoNotIncludeTests.class)
 * class ArchitectureTest {
 *     @ArchTest
 *     static final ArchTests rules = ArchTests.in(UtcpArchitectureRules.class);
 * }
 * }</pre>
 */
public final class UtcpArchitectureRules {

    /** The rules on dependencies between modules and packages. */
    @ArchTest
    public static final ArchTests DEPENDENCY_RULES = ArchTests.in(DependencyRules.class);

    /** The rules on state held by shared instances. */
    @ArchTest
    public static final ArchTests SHARED_STATE_RULES = ArchTests.in(UtcpSharedStateRules.class);

    /** The general coding rules. */
    @ArchTest
    public static final ArchTests CODING_RULES = ArchTests.in(CodingRules.class);

    private UtcpArchitectureRules() {
    }
}
