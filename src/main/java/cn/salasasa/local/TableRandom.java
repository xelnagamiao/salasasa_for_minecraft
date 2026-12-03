package cn.salasasa.local;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** MT19937 integer seed and rejection sampling used by Salasasa recorded wall seeds. */
final class TableRandom {
    private final int[] state = new int[624];
    private int cursor = 624;

    TableRandom(BigInteger seed) {
        state[0] = 19650218;
        for (int i = 1; i < 624; i++)
            state[i] = 1812433253 * (state[i - 1] ^ (state[i - 1] >>> 30)) + i;
        int words = Math.max(1, (seed.bitLength() + 31) / 32), i = 1, j = 0;
        for (int k = Math.max(624, words); k > 0; k--) {
            state[i] =
                    (state[i] ^ ((state[i - 1] ^ (state[i - 1] >>> 30)) * 1664525))
                            + seed.shiftRight(j * 32).intValue()
                            + j;
            if (++i >= 624) {
                state[0] = state[623];
                i = 1;
            }
            if (++j >= words) j = 0;
        }
        for (int k = 623; k > 0; k--) {
            state[i] = (state[i] ^ ((state[i - 1] ^ (state[i - 1] >>> 30)) * 1566083941)) - i;
            if (++i >= 624) {
                state[0] = state[623];
                i = 1;
            }
        }
        state[0] = 0x80000000;
    }

    private int next() {
        if (cursor == 624) {
            for (int i = 0; i < 624; i++) {
                int v = (state[i] & 0x80000000) | (state[(i + 1) % 624] & 0x7fffffff);
                state[i] = state[(i + 397) % 624] ^ (v >>> 1) ^ ((v & 1) == 0 ? 0 : 0x9908b0df);
            }
            cursor = 0;
        }
        int y = state[cursor++];
        y ^= y >>> 11;
        y ^= (y << 7) & 0x9d2c5680;
        y ^= (y << 15) & 0xefc60000;
        return y ^ (y >>> 18);
    }

    int below(int bound) {
        int bits = 32 - Integer.numberOfLeadingZeros(bound), value;
        do {
            value = next() >>> (32 - bits);
        } while (value >= bound);
        return value;
    }

    void shuffle(List<?> items) {
        for (int n = items.size(); n > 1; n--) Collections.swap(items, n - 1, below(n));
    }

    static BigInteger derive(BigInteger master, String suffix) {
        try {
            byte[] seed = ("%064x".formatted(master) + suffix).getBytes(StandardCharsets.UTF_8);
            return new BigInteger(1, MessageDigest.getInstance("SHA-256").digest(seed));
        } catch (NoSuchAlgorithmException ex) {
            throw new AssertionError(ex);
        }
    }

    /**
     * String seeds concatenate their UTF-8 bytes with a SHA-512 digest before MT initialization.
     */
    static TableRandom fromText(String text) {
        try {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            byte[] digest = MessageDigest.getInstance("SHA-512").digest(bytes);
            byte[] combined = Arrays.copyOf(bytes, bytes.length + digest.length);
            System.arraycopy(digest, 0, combined, bytes.length, digest.length);
            return new TableRandom(new BigInteger(1, combined));
        } catch (NoSuchAlgorithmException ex) {
            throw new AssertionError(ex);
        }
    }
}
