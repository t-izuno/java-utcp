package io.nncdevel.utcp.architecture.fixture.shared;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Stands in for SharedMutableState: class retention, so the rules must read it from the class file. */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.FIELD)
public @interface Exempt {
    String reason();
}
