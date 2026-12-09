package io.nncdevel.utcp.impl;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.exception.UtcpVariableNotFoundException;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.spi.ManualNames;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Compares manual name normalization and variable substitution with the results of the Python SDK (utcp 1.2.0) for the
 * inputs in {@code python-sdk/cases.json}. The expected results were generated once by
 * {@code python-sdk/generate_expected.py}; see {@code python-sdk/README.md}. Cases where the libraries differ are left
 * out of the equality checks: each has its own test that states both results. The recorded results are an oracle for
 * interoperability only; the test names state the behavior expected of this library.
 */
class PythonSdkComparisonTest {

    private static final JsonCodec CODEC = JacksonJsonCodec.create();

    /** Substitution cases whose Java result differs from the Python SDK; each has its own test below. */
    private static final Set<String> DIFFERENT_SUBSTITUTION_CASES = Set.of("empty_environment_variable");

    private static Object readResource(String name) {
        try (InputStream in = Objects.requireNonNull(PythonSdkComparisonTest.class.getResourceAsStream(
                "/python-sdk/" + name), name)) {
            return CODEC.parseJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, Object> object(@Nullable Object value) {
        Map<String, Object> copy = new LinkedHashMap<>();
        ((Map<?, ?>) Objects.requireNonNull(value)).forEach((k, v) -> copy.put((String) k, v));
        return copy;
    }

    private static Map<String, String> strings(@Nullable Object value) {
        Map<String, String> copy = new LinkedHashMap<>();
        ((Map<?, ?>) Objects.requireNonNull(value)).forEach((k, v) -> copy.put((String) k, (String) v));
        return copy;
    }

    private static List<Map<String, Object>> pythonManualNames() {
        return ((List<?>) readResource("expected/manual_names.json")).stream().map(PythonSdkComparisonTest::object)
                .toList();
    }

    private static Map<String, Object> pythonSubstitution(String id) {
        return object(object(readResource("expected/substitution.json")).get(id));
    }

    private static SubstitutionCase substitutionCase(String id) {
        return ((List<?>) object(readResource("cases.json")).get("substitution")).stream().map(
                PythonSdkComparisonTest::object).filter(c -> id.equals(c.get("id"))).findFirst().map(
                        c -> new SubstitutionCase(c.get("value"), (String) c.get("namespace"), UtcpClientConfig
                                .builder().variables(strings(c.get("variables"))).build(),
                                new DefaultVariableSubstitutor(strings(c.get("environment"))::get)))
                .orElseThrow();
    }

    /** One entry of {@code cases.json}: the value, its namespace, and the variable sources it is resolved against. */
    private record SubstitutionCase(@Nullable Object value, @Nullable String namespace, UtcpClientConfig config,
            DefaultVariableSubstitutor substitutor) {

        @Nullable
        Object substituteOrMissingVariable() {
            try {
                return substitutor.substitute(value, config, namespace);
            } catch (UtcpVariableNotFoundException e) {
                return new MissingVariable(e.variableName());
            }
        }

        Set<String> requiredVariables() {
            return new TreeSet<>(substitutor.findRequiredVariables(value, namespace));
        }
    }

    /** The outcome of a lookup that found no value, comparable with the {@code missing} entry of the Python results. */
    private record MissingVariable(String key) {
    }

    static Stream<Arguments> manualNames() {
        return pythonManualNames().stream().map(r -> Arguments.of(r.get("name"), r.get("normalized")));
    }

    static Stream<Arguments> nonEmptyNormalizedManualNames() {
        return pythonManualNames().stream().filter(r -> !"".equals(r.get("normalized"))).map(r -> Arguments.of(r.get(
                "normalized"), r.get("api_key_variable")));
    }

    static Stream<Arguments> matchingSubstitutionOutcomes() {
        return object(readResource("expected/substitution.json")).keySet().stream().filter(
                id -> !DIFFERENT_SUBSTITUTION_CASES.contains(id)).map(id -> Arguments.of(id, pythonOutcome(id)));
    }

    private static @Nullable Object pythonOutcome(String id) {
        Map<String, Object> python = pythonSubstitution(id);
        if (python.containsKey("missing")) {
            return new MissingVariable((String) python.get("missing"));
        }
        return python.get("value");
    }

    static Stream<Arguments> matchingRequiredVariables() {
        return object(readResource("expected/substitution.json")).keySet().stream().filter(
                id -> !DIFFERENT_SUBSTITUTION_CASES.contains(id)).map(
                        id -> Arguments.of(id, pythonSubstitution(id)
                                .get("required")));
    }

    @ParameterizedTest
    @MethodSource("manualNames")
    void normalizedManualNameEqualsTheRecordedResult(String name, String pythonNormalized) {
        assertThat(ManualNames.normalize(name)).isEqualTo(pythonNormalized);
    }

    @ParameterizedTest
    @MethodSource("nonEmptyNormalizedManualNames")
    void normalizedManualNameQualifiesVariablesAsRecorded(String normalizedName, String pythonVariable) {
        List<String> required = new DefaultVariableSubstitutor(k -> null).findRequiredVariables("$API_KEY",
                normalizedName);

        assertThat(required).containsExactly(pythonVariable);
    }

    @Test
    void emptyNamespaceQualifiesWithALeadingUnderscore() {
        // The Python SDK ignores an empty namespace instead. Not reachable through the client: MapReader.callTemplateName() replaces an empty manual name with a generated
        // one before the name is used as a namespace.
        List<String> required = new DefaultVariableSubstitutor(k -> null).findRequiredVariables("$API_KEY", "");

        assertThat(required).containsExactly("_API_KEY");
        assertThat(pythonManualNames()).contains(Map.of("name", "", "normalized", "", "api_key_variable", "API_KEY"));
    }

    @ParameterizedTest
    @MethodSource("matchingRequiredVariables")
    void requiredVariablesEqualTheRecordedResult(String id, List<String> pythonRequired) {
        assertThat(substitutionCase(id).requiredVariables()).containsExactlyElementsOf(pythonRequired);
    }

    @ParameterizedTest
    @MethodSource("matchingSubstitutionOutcomes")
    void substitutionOutcomeEqualsTheRecordedResult(String id, Object pythonOutcome) {
        assertThat(substitutionCase(id).substituteOrMissingVariable()).isEqualTo(pythonOutcome);
    }

    @Test
    void emptyEnvironmentVariableIsUsedAsItsValue() {
        // The Python SDK treats an empty environment variable as missing.
        SubstitutionCase testCase = substitutionCase("empty_environment_variable");

        assertThat(testCase.substituteOrMissingVariable()).isEqualTo("[]");
        assertThat(pythonSubstitution("empty_environment_variable")).containsEntry("missing", "m_EMPTY_ENV");
    }
}
