package io.nncdevel.utcp.architecture.fixture.shared;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** An exception annotation configured without a reason element, so no reason can ever be read from it. */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.FIELD)
public @interface ExemptWithoutReason {
}
