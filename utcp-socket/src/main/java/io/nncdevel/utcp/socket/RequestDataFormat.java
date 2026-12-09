package io.nncdevel.utcp.socket;

import java.util.Locale;

/** How the arguments of a socket tool call are turned into the request. */
public enum RequestDataFormat {
    /** The arguments are sent as one JSON object. */
    JSON,
    /** The {@code request_data_template} is sent with its {@code UTCP_ARG_<name>_UTCP_ARG} placeholders substituted. */
    TEXT;

    /**
     * Returns the JSON value of this format.
     *
     * @return {@code json} or {@code text}
     */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
