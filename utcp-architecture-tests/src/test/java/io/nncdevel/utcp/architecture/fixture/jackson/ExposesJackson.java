package io.nncdevel.utcp.architecture.fixture.jackson;

/** Violation: a public method returns a Jackson type. */
public final class ExposesJackson {
    private final tools.jackson.core.JsonParser parser;

    ExposesJackson(tools.jackson.core.JsonParser parser) {
        this.parser = parser;
    }

    public tools.jackson.core.JsonParser parser() {
        return parser;
    }
}
