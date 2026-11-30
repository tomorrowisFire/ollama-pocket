package com.ollamapocket.app;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Exact subset emitted by the pinned local provider, not a generic HTTP 400 rule. */
final class ReviewedInputCapacity {
    static final class Rejected extends IOException {
        Rejected() { super("Local reviewed input did not fit the model context"); }
    }

    private static final Pattern ENVELOPE = Pattern.compile(
        "[ \\t\\r\\n]*\\{[ \\t\\r\\n]*\"error\"[ \\t\\r\\n]*:[ \\t\\r\\n]*\"([^\"\\\\\\r\\n]*)\"[ \\t\\r\\n]*\\}[ \\t\\r\\n]*");
    private static final Pattern NATIVE = Pattern.compile(
        "request \\(([1-9][0-9]{0,5}) tokens\\) exceeds the available context size \\(([1-9][0-9]{0,5}) tokens\\), try increasing it");

    static boolean rejected(int status, String contentType, String body) {
        if (status != 400 || contentType == null || body == null || body.isEmpty() || body.length() > 4096)
            return false;
        int separator = contentType.indexOf(';');
        String media = separator >= 0 ? contentType.substring(0, separator) : contentType;
        if (!"application/json".equals(media.trim().toLowerCase(Locale.ROOT)))
            return false;
        Matcher envelope = ENVELOPE.matcher(body);
        if (!envelope.matches()) return false;
        Matcher tokens = NATIVE.matcher(envelope.group(1));
        // This exact numeric family, observed on the pinned completion path, is the only new UX signal.
        return tokens.matches() && Integer.parseInt(tokens.group(1)) >= Integer.parseInt(tokens.group(2));
    }

    private ReviewedInputCapacity() {}
}
