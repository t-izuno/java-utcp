package io.nncdevel.utcp.architecture.fixture.jackson;

import java.util.List;

/** Violation: a public method takes a Jackson type as a type argument of a parameter. */
public final class AcceptsJackson {
    public void read(List<tools.jackson.core.JsonParser> parsers) {
        // The parameter type alone is the subject of the rule.
    }
}
