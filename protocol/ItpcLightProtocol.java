/*
 * ITPC200 JMTXML Light Protocol - sample driver, protocol part only.
 *
 * Builds DisplayMessage commands and decodes the ITPC200's replies, as
 * described in api/itpc-light-protocol.md. It does no I/O: open the light
 * port (/dev/serial/by-id/usb-RadicalES_ITPC200_<serial>-if05, raw mode)
 * with any serial library, write what command() returns, and feed every
 * byte read back into a Framer.
 *
 *   ItpcLightProtocol.Framer framer = new ItpcLightProtocol.Framer();
 *
 *   out.write(ItpcLightProtocol.command(0, false, true, false));   // green
 *
 *   for (String element : framer.feed(buf, 0, n)) {
 *       ItpcLightProtocol.Reply reply = ItpcLightProtocol.parseReply(element);
 *       if (reply == null) continue;            // banner or something else
 *       if (reply.ok) { ... reply.red / reply.green / reply.yellow ... }
 *       else          { ... reply.reason, reply.detail ... }
 *   }
 *
 * Send one command, then wait for its reply (allow about 1 second) before
 * sending the next.
 *
 * Plain Java 8, no dependencies.
 */

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ItpcLightProtocol {

    /** Product id of the L100 light, required in every command. */
    public static final int PID = 601;

    /** Number of lights; valid ids are 0 and 1. */
    public static final int LIGHTS = 2;

    private ItpcLightProtocol() {
    }

    // ---------------------------------------------------------------- commands

    /** The command text for one light, ending with CRLF. */
    public static String commandText(int id, boolean red, boolean green, boolean yellow) {
        if (id < 0 || id >= LIGHTS) {
            throw new IllegalArgumentException("light id must be 0 or 1, not " + id);
        }
        return "<DisplayMessage PID=\"" + PID + "\" Id=\"" + id + "\""
                + " Red=\"" + tf(red) + "\""
                + " Green=\"" + tf(green) + "\""
                + " Yellow=\"" + tf(yellow) + "\" />\r\n";
    }

    /** The command as bytes, ready to write to the port. */
    public static byte[] command(int id, boolean red, boolean green, boolean yellow) {
        return commandText(id, red, green, yellow).getBytes(StandardCharsets.US_ASCII);
    }

    /** Switches every lamp on one light off. */
    public static byte[] off(int id) {
        return command(id, false, false, false);
    }

    private static String tf(boolean b) {
        return b ? "True" : "False";
    }

    // ----------------------------------------------------------------- replies

    /** A decoded DisplayMessage reply. */
    public static final class Reply {
        /** True for Result="OK", false for Result="Error". */
        public final boolean ok;
        /** Light id; -1 on an error reply. */
        public final int id;
        /** State now on the light (OK replies only). */
        public final boolean red, green, yellow;
        /** Error reason, e.g. "bad-id" or "i2c"; null when ok. */
        public final String reason;
        /** Extra detail for an "i2c" error: "nak" or "timeout"; otherwise null. */
        public final String detail;

        Reply(boolean ok, int id, boolean red, boolean green, boolean yellow,
              String reason, String detail) {
            this.ok = ok;
            this.id = id;
            this.red = red;
            this.green = green;
            this.yellow = yellow;
            this.reason = reason;
            this.detail = detail;
        }

        @Override
        public String toString() {
            if (ok) {
                return "Light " + id + ": red=" + red + " green=" + green + " yellow=" + yellow;
            }
            return "Error: " + reason + (detail != null ? " (" + detail + ")" : "");
        }
    }

    /** The banner sent when the port is opened. */
    public static final class Banner {
        public final String device;
        public final String version;

        Banner(String device, String version) {
            this.device = device;
            this.version = version;
        }

        @Override
        public String toString() {
            return device + " " + version;
        }
    }

    private static final Pattern ELEMENT =
            Pattern.compile("^<\\s*([A-Za-z0-9_]+)(.*?)/?\\s*>$", Pattern.DOTALL);
    private static final Pattern ATTRIBUTE =
            Pattern.compile("([A-Za-z0-9_]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");

    /**
     * Decodes one element from a Framer. Returns null if it is not a
     * DisplayMessage reply (the banner, for instance).
     */
    public static Reply parseReply(String element) {
        Map<String, String> a = attributes(element, "DisplayMessage");
        if (a == null || !a.containsKey("Result")) {
            return null;
        }
        if (!"OK".equals(a.get("Result"))) {
            return new Reply(false, -1, false, false, false,
                    a.containsKey("Reason") ? a.get("Reason") : "unknown",
                    a.get("Detail"));
        }
        int id;
        try {
            id = Integer.parseInt(a.get("Id"));
        } catch (NumberFormatException e) {
            return null;
        }
        return new Reply(true, id,
                "true".equalsIgnoreCase(a.get("Red")),
                "true".equalsIgnoreCase(a.get("Green")),
                "true".equalsIgnoreCase(a.get("Yellow")),
                null, null);
    }

    /** Decodes the banner, or returns null if the element is not one. */
    public static Banner parseBanner(String element) {
        Map<String, String> a = attributes(element, "ITPC200");
        if (a == null) {
            return null;
        }
        return new Banner(a.get("device"), a.get("version"));
    }

    /** Attributes of an element named `name`, or null if it is not that element. */
    private static Map<String, String> attributes(String element, String name) {
        Matcher m = ELEMENT.matcher(element.trim());
        if (!m.matches() || !m.group(1).equals(name)) {
            return null;
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        Matcher am = ATTRIBUTE.matcher(m.group(2));
        while (am.find()) {
            attrs.put(am.group(1), am.group(2) != null ? am.group(2) : am.group(3));
        }
        return attrs;
    }

    // ----------------------------------------------------------------- framing

    /**
     * Splits the byte stream read from the port into elements, "<" to ">".
     * Bytes between elements (CRLF) are dropped; a partial element is kept
     * until the rest arrives. Not thread-safe: use one per port.
     */
    public static final class Framer {
        private static final int MAX_ELEMENT = 512;

        private final StringBuilder buf = new StringBuilder();
        private boolean inElement;

        /** Feeds bytes read from the port; returns the elements they completed. */
        public List<String> feed(byte[] data, int offset, int length) {
            List<String> out = null;
            for (int i = offset; i < offset + length; i++) {
                char c = (char) (data[i] & 0xFF);
                if (c == '<') {                 // start, or restart after garbage
                    buf.setLength(0);
                    inElement = true;
                }
                if (!inElement) {
                    continue;
                }
                buf.append(c);
                if (c == '>') {
                    if (out == null) {
                        out = new ArrayList<>();
                    }
                    out.add(buf.toString());
                    buf.setLength(0);
                    inElement = false;
                } else if (buf.length() > MAX_ELEMENT) {
                    buf.setLength(0);           // runaway: drop it
                    inElement = false;
                }
            }
            return out != null ? out : Collections.<String>emptyList();
        }

        public List<String> feed(byte[] data) {
            return feed(data, 0, data.length);
        }

        /** Discards any partial element, e.g. after reopening the port. */
        public void reset() {
            buf.setLength(0);
            inElement = false;
        }
    }
}
