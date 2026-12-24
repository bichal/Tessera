package net.bichal.mods.tessera.util;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** SHA-256, for the keys of the disk cache where the native bridge does not make them. Nothing secret depends on it. */
public final class TesseraHasher {

    private TesseraHasher() {
    }

    /** What {@code digest} makes of all it was given, in hexadecimal. */
    public static String hex(MessageDigest digest) {
        return HexFormat.of().formatHex(digest.digest());
    }

    /** A fresh SHA-256 for hashing in pieces; finish with {@link #hex}. */
    public static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform has to have it.
            throw new IllegalStateException("SHA-256 unavailable on this JVM", e);
        }
    }
}
