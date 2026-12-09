package io.nncdevel.utcp.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.Location;
import java.net.URI;
import org.junit.jupiter.api.Test;

class DoNotIncludeArchitectureRulesTest {

    private final DoNotIncludeArchitectureRules option = new DoNotIncludeArchitectureRules();

    @Test
    void excludes_rule_classes_from_a_directory_and_from_a_jar() {
        assertThat(option.includes(Location.of(URI.create(
                "file:/repo/utcp-architecture-tests/target/classes/io/nncdevel/utcp/architecture/CodingRules.class"))))
                .isFalse();
        assertThat(option.includes(Location.of(URI.create(
                "jar:file:/m2/utcp-architecture-tests.jar!/io/nncdevel/utcp/architecture/CodingRules.class"))))
                .isFalse();
    }

    @Test
    void includes_core_classes() {
        assertThat(option.includes(Location.of(URI.create(
                "file:/repo/utcp-core/target/classes/io/nncdevel/utcp/impl/UtcpClientImpl.class")))).isTrue();
    }
}
