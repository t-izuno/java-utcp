package io.nncdevel.utcp.data;

import java.util.List;
import java.util.Objects;

/**
 * The result of registering a manual.
 *
 * @param manualCallTemplate the call template the manual was registered with
 * @param manual the registered manual; contains no tools when registration failed
 * @param success whether registration succeeded
 * @param errors error messages when registration failed
 */
public record RegisterManualResult(CallTemplate manualCallTemplate, UtcpManual manual, boolean success,
        List<String> errors) {

    /** Validates and copies the components. */
    public RegisterManualResult {
        Objects.requireNonNull(manualCallTemplate, "manualCallTemplate");
        Objects.requireNonNull(manual, "manual");
        errors = List.copyOf(errors);
    }

    /**
     * Creates a successful result.
     *
     * @param manualCallTemplate the call template
     * @param manual the manual
     * @return the result
     */
    public static RegisterManualResult success(CallTemplate manualCallTemplate, UtcpManual manual) {
        return new RegisterManualResult(manualCallTemplate, manual, true, List.of());
    }

    /**
     * Creates a failed result with an empty manual.
     *
     * @param manualCallTemplate the call template
     * @param errors the error messages
     * @return the result
     */
    public static RegisterManualResult failure(CallTemplate manualCallTemplate, List<String> errors) {
        return new RegisterManualResult(manualCallTemplate, UtcpManual.of(List.of()), false, errors);
    }
}
