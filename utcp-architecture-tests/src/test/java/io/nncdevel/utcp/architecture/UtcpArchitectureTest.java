package io.nncdevel.utcp.architecture;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.nncdevel.utcp.http.fixture.HttpTransport;
import io.nncdevel.utcp.http.fixture.HttpUsesImpl;
import io.nncdevel.utcp.http.fixture.HttpUsesMcp;
import org.junit.jupiter.api.Test;

class UtcpArchitectureTest {

    @Test
    void reports_every_violated_rule_by_name() {
        var classes = new ClassFileImporter().importClasses(HttpUsesImpl.class, HttpUsesMcp.class);

        assertThatThrownBy(() -> UtcpArchitecture.check("http fixture", classes)).isInstanceOf(AssertionError.class)
                .hasMessageContaining("http fixture violates 2 architecture rule(s)")
                .hasMessageContaining("PROTOCOL_MODULES_USE_ONLY_CORE_PACKAGES_FOR_PROTOCOLS")
                .hasMessageContaining("CoreImplDetail")
                .hasMessageContaining("PROTOCOL_MODULES_DO_NOT_DEPEND_ON_EACH_OTHER")
                .hasMessageContaining("McpType");
    }

    @Test
    void passes_classes_that_follow_the_rules() {
        var classes = new ClassFileImporter().importClasses(HttpTransport.class);

        assertThatCode(() -> UtcpArchitecture.check("http fixture", classes)).doesNotThrowAnyException();
    }

    @Test
    void fails_when_the_root_package_has_no_production_classes() {
        assertThatThrownBy(() -> UtcpArchitecture.check("io.nncdevel.utcp.missing"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("io.nncdevel.utcp.missing has no production classes to check");
    }

    @Test
    void checks_the_rules_module_itself() {
        assertThatCode(() -> UtcpArchitecture.check(UtcpPackages.ARCHITECTURE, new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages(UtcpPackages.ARCHITECTURE))).doesNotThrowAnyException();
    }
}
