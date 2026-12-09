package io.nncdevel.utcp.http;

import io.nncdevel.utcp.data.CallTemplate;

/** Checks that a protocol of this module received the call template class it handles. */
final class CallTemplateTypes {

    private CallTemplateTypes() {
        throw new AssertionError("not instantiable");
    }

    /**
     * Returns a call template as the class a protocol needs.
     *
     * @param <T> the call template class
     * @param template the call template
     * @param type the call template class the protocol needs
     * @param protocolType the protocol's {@code call_template_type}, for the error message
     * @return the template
     * @throws IllegalArgumentException if the template is of another class
     */
    static <T extends CallTemplate> T require(CallTemplate template, Class<T> type, String protocolType) {
        if (type.isInstance(template)) {
            return type.cast(template);
        }
        throw new IllegalArgumentException("The " + protocolType + " protocol needs a " + type.getSimpleName()
                + ", not " + template.getClass().getName());
    }
}
