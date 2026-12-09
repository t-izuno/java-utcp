package io.nncdevel.utcp.data.auth;

/** Authentication configuration of a call template, identified by {@link #authType()}. */
public interface Auth {

    /**
     * Returns the authentication type, such as {@code api_key}.
     *
     * @return the value of {@code auth_type}
     */
    String authType();
}
