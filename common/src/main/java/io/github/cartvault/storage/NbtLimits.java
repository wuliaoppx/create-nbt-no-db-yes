package io.github.cartvault.storage;

import java.io.IOException;

/** The NBT wire format uses DataOutput.writeUTF, not standard UTF-8. */
public final class NbtLimits {
    private NbtLimits() {
    }

    public static void checkString(String text) throws IOException {
        int bytes = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            bytes += c >= 1 && c <= 127 ? 1 : c <= 2047 ? 2 : 3;
            if (bytes > 65535) {
                // Some Minecraft writers log and substitute an empty string here.
                throw new IOException("NBT string exceeds 65535 modified UTF-8 bytes");
            }
        }
    }
}
