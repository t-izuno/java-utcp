package io.nncdevel.utcp.data;

import io.nncdevel.utcp.data.auth.Auth;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Describes how to reach a manual or a tool. Each communication protocol provides its own implementation, identified by
 * {@link #callTemplateType()}.
 */
public interface CallTemplate {

    /**
     * Returns the name of the call template. For a manual call template this is the manual name.
     *
     * @return the name
     */
    String name();

    /**
     * Returns the communication protocol type, such as {@code http} or {@code cli}.
     *
     * @return the value of {@code call_template_type}
     */
    String callTemplateType();

    /**
     * Returns the authentication applied when the template is used.
     *
     * @return the authentication, or {@code null} when none is configured
     */
    @Nullable
    Auth auth();

    /**
     * Returns the protocol types that tools registered under this manual may use. When {@code null} or empty, only the
     * manual's own {@link #callTemplateType()} is allowed.
     *
     * @return the allowed protocol types, or {@code null}
     */
    @Nullable
    List<String> allowedCommunicationProtocols();
}
