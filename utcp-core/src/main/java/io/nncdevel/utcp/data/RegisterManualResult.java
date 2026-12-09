package io.nncdevel.utcp.data;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The result of registering a manual.
 *
 * <p>
 * A protocol that fetched the manual over the network reports the final URL after redirects as {@link #discoveryUrl()}.
 * The client applies the trust boundary of the specification to the tools of a manual whose discovery URL is not
 * loopback: their calls may not reach loopback through variables either ({@code docs/security.md}, "Client-Enforced
 * Trust Boundary").
 *
 * @param manualCallTemplate the call template the manual was registered with
 * @param manual the registered manual; contains no tools when registration failed
 * @param success whether registration succeeded
 * @param errors error messages when registration failed
 * @param discoveryUrl the final URL the manual was fetched from over the network, or {@code null} when it came from a
 *     local source such as a file, a text, a command, or the program itself
 */
public record RegisterManualResult(CallTemplate manualCallTemplate, UtcpManual manual, boolean success,
        List<String> errors, @Nullable URI discoveryUrl) {

    /** Validates and copies the components. */
    public RegisterManualResult {
        Objects.requireNonNull(manualCallTemplate, "manualCallTemplate");
        Objects.requireNonNull(manual, "manual");
        errors = List.copyOf(errors);
    }

    /**
     * Creates a result for a manual from a local source.
     *
     * @param manualCallTemplate the call template the manual was registered with
     * @param manual the registered manual; contains no tools when registration failed
     * @param success whether registration succeeded
     * @param errors error messages when registration failed
     */
    public RegisterManualResult(CallTemplate manualCallTemplate, UtcpManual manual, boolean success,
            List<String> errors) {
        this(manualCallTemplate, manual, success, errors, null);
    }

    /**
     * Creates a successful result for a manual from a local source.
     *
     * @param manualCallTemplate the call template
     * @param manual the manual
     * @return the result
     */
    public static RegisterManualResult success(CallTemplate manualCallTemplate, UtcpManual manual) {
        return new RegisterManualResult(manualCallTemplate, manual, true, List.of());
    }

    /**
     * Creates a successful result for a manual fetched over the network.
     *
     * @param manualCallTemplate the call template
     * @param manual the manual
     * @param discoveryUrl the final URL the manual was fetched from, after redirects
     * @return the result
     */
    public static RegisterManualResult discovered(CallTemplate manualCallTemplate, UtcpManual manual,
            URI discoveryUrl) {
        return new RegisterManualResult(manualCallTemplate, manual, true, List.of(), Objects.requireNonNull(
                discoveryUrl, "discoveryUrl"));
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
