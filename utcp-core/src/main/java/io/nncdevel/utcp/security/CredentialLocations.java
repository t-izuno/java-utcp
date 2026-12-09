package io.nncdevel.utcp.security;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.Auth;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The places in a request where UTCP authentication put credentials that are not recognizable by name.
 *
 * <p>
 * When a redirect changes the origin, {@link RedirectRules} always drops {@code Authorization},
 * {@code Proxy-Authorization}, {@code Cookie}, and every other header outside a small allowlist. This record adds what
 * the rules cannot infer: the header names and query parameter names chosen by an {@code api_key} authentication, so
 * that a key is also removed from a query string that the redirecting server echoed back.
 *
 * @param headerNames lower-case header names that carry credentials
 * @param queryParameterNames query parameter names that carry credentials (case-sensitive)
 */
public record CredentialLocations(Set<String> headerNames, Set<String> queryParameterNames) {

    /** No credentials beyond the headers that are always removed across origins. */
    public static final CredentialLocations NONE = new CredentialLocations(Set.of(), Set.of());

    /** Copies the sets and lower-cases the header names. */
    public CredentialLocations {
        headerNames = headerNames.stream().map(n -> n.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        queryParameterNames = Set.copyOf(queryParameterNames);
    }

    /**
     * Returns the credential locations used by an authentication configuration.
     *
     * <p>
     * An {@code api_key} in a header or query parameter is reported under its {@code var_name}. An {@code api_key} in a
     * cookie needs no entry, and neither do Basic and OAuth2 authentication, because the {@code Cookie} and
     * {@code Authorization} headers are always removed across origins.
     *
     * @param auth the authentication of the request, or {@code null} for none
     * @return the locations
     */
    public static CredentialLocations of(@Nullable Auth auth) {
        if (auth instanceof ApiKeyAuth apiKey) {
            return switch (apiKey.location()) {
                case HEADER -> new CredentialLocations(Set.of(apiKey.varName()), Set.of());
                case QUERY -> new CredentialLocations(Set.of(), Set.of(apiKey.varName()));
                case COOKIE -> NONE;
            };
        }
        return NONE;
    }

    /**
     * Tells whether a header carries a credential according to this configuration.
     *
     * @param name the header name, in any case
     * @return {@code true} when the name is one of {@link #headerNames()}
     */
    public boolean isCredentialHeader(String name) {
        return headerNames.contains(name.toLowerCase(Locale.ROOT));
    }
}
