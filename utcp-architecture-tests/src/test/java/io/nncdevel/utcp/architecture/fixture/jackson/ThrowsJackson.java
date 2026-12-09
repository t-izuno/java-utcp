package io.nncdevel.utcp.architecture.fixture.jackson;

/** Violation: a public method declares a Jackson exception in its throws clause. */
public final class ThrowsJackson {
    public void read() throws tools.jackson.core.JacksonException {
        // The throws clause alone is the subject of the rule.
    }
}
