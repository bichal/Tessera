package net.bichal.mods.tessera.config;

import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/** The format of Fabric's settings file, {@link Properties}, with values that players write and read. */
final class PropertiesText {

    private PropertiesText() {
    }

    /**
     * The keys and values of a file, without the spaces around them.
     *
     * @throws IOException if it is not such a file
     */
    static Map<String, String> parse(String text) throws IOException {
        Properties properties = new Properties();
        try {
            properties.load(new StringReader(text));
        } catch (IllegalArgumentException e) {
            throw new IOException("malformed unicode escape: write a backslash twice", e);
        }
        Map<String, String> values = new HashMap<>();
        properties.stringPropertyNames().forEach(key -> values.put(key, properties.getProperty(key).strip()));
        return values;
    }

    /** {@code value} as {@link #parse} reads it back: a backslash, as in Windows paths, is written twice. */
    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
    }
}
