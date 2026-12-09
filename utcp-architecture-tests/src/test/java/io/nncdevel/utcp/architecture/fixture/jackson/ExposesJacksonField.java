package io.nncdevel.utcp.architecture.fixture.jackson;

/** Violation: a public field has a Jackson type. */
public final class ExposesJacksonField {
    public tools.jackson.core.JsonParser parser;
}
