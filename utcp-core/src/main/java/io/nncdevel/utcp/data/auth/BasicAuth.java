package io.nncdevel.utcp.data.auth;

import java.util.Objects;

/**
 * HTTP Basic authentication.
 *
 * @param username the user name
 * @param password the password
 */
public record BasicAuth(String username, String password) implements Auth {

    /** The value of {@code auth_type}. */
    public static final String TYPE = "basic";

    /** Validates the components. */
    public BasicAuth {
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(password, "password");
    }

    @Override
    public String authType() {
        return TYPE;
    }

    @Override
    public String toString() {
        return "BasicAuth[username=" + username + "]";
    }
}
