package io.nncdevel.utcp.architecture.fixture.jackson;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Violation: a public method returns a type from the Jackson annotations, which keep the com.fasterxml root. */
public final class ExposesJacksonAnnotationType {
    public JsonInclude.Include inclusion() {
        return JsonInclude.Include.NON_NULL;
    }
}
