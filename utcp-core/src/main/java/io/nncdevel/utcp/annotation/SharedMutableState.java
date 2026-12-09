package io.nncdevel.utcp.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a field of a shared instance (a protocol, repository, strategy, post-processor, serializer, plugin, or the
 * registry) that intentionally holds state shared between calls.
 *
 * <p>
 * Shared instances are stateless as a rule. The architecture tests reject non-final fields and fields of collection,
 * array, thread-local, atomic, or lock types on shared instances unless the field carries this annotation with a
 * non-blank reason.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.FIELD)
public @interface SharedMutableState {

    /**
     * Explains why the state is shared, how concurrent access is kept safe, and, for data tied to a user or tenant, how
     * it is isolated.
     *
     * @return the reason; must not be blank
     */
    String reason();
}
