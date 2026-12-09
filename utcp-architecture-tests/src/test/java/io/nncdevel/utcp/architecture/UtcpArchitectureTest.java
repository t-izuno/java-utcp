package io.nncdevel.utcp.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import io.nncdevel.utcp.http.fixture.HttpTransport;
import io.nncdevel.utcp.http.fixture.HttpUsesImpl;
import io.nncdevel.utcp.http.fixture.HttpUsesMcp;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.NodeList;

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

    @Test
    void every_public_rule_constant_is_checked_under_its_own_name() throws ReflectiveOperationException {
        Map<String, ArchRule> declared = Stream.of(DependencyRules.class, CodingRules.class,
                UtcpSharedStateRules.class).flatMap(type -> Arrays.stream(type.getDeclaredFields())).filter(
                        UtcpArchitectureTest::isPublicRuleConstant)
                .collect(Collectors.toMap(Field::getName,
                        UtcpArchitectureTest::ruleOf));

        assertThat(registeredRules()).containsExactlyInAnyOrderEntriesOf(declared);
    }

    @Test
    void every_utcp_module_of_the_build_is_classified_by_the_package_layout() throws Exception {
        List<String> classified = Stream.concat(Stream.of(UtcpPackages.ROOT, UtcpPackages.ARCHITECTURE,
                UtcpPackages.EXAMPLES), UtcpPackages.PROTOCOL_MODULES.stream()).toList();

        assertThat(buildModules()).map(UtcpArchitectureTest::rootPackageOf).containsExactlyInAnyOrderElementsOf(
                classified);
    }

    private static boolean isPublicRuleConstant(Field field) {
        int modifiers = field.getModifiers();
        return Modifier.isPublic(modifiers) && Modifier.isStatic(modifiers) && Modifier.isFinal(modifiers)
                && ArchRule.class.isAssignableFrom(field.getType());
    }

    private static ArchRule ruleOf(Field field) {
        try {
            return (ArchRule) field.get(null);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reads the private rule table; the table stays private because no production code needs it. */
    private static Map<String, ArchRule> registeredRules() throws ReflectiveOperationException {
        Field rules = UtcpArchitecture.class.getDeclaredField("RULES");
        rules.setAccessible(true);
        Map<?, ?> table = (Map<?, ?>) rules.get(null);
        return table.entrySet().stream().collect(Collectors.toMap(entry -> (String) entry.getKey(),
                entry -> (ArchRule) entry.getValue()));
    }

    /** Reads the {@code <module>} entries of the root POM, in the parent of the module directory. */
    private static List<String> buildModules() throws Exception {
        Path rootPom = Path.of("..", "pom.xml");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        NodeList modules = factory.newDocumentBuilder().parse(rootPom.toFile()).getElementsByTagName("module");
        return IntStream.range(0, modules.getLength()).mapToObj(i -> modules.item(i).getTextContent().strip())
                .toList();
    }

    /** Maps a module directory such as {@code utcp-http} to the root package that the rules expect for it. */
    private static String rootPackageOf(String module) {
        return switch (module) {
            case "utcp-core" -> UtcpPackages.ROOT;
            case "utcp-architecture-tests" -> UtcpPackages.ARCHITECTURE;
            default -> UtcpPackages.ROOT + "." + module.substring("utcp-".length());
        };
    }
}
