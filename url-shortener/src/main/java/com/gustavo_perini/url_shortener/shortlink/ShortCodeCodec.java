package com.gustavo_perini.url_shortener.shortlink;

import java.util.Arrays;
import org.springframework.stereotype.Component;

/**
 * Stateless bijection between sequence IDs in {@code [0, 62^7 - 1]} and fixed-width
 * 7-character Base62 Short Codes using a 4-round cycle-walking 42-bit Feistel permutation.
 */
@Component
public class ShortCodeCodec {

	public static final int CODE_LENGTH = 7;

	public static final long KEYSPACE_SIZE = 3_521_614_606_208L; // 62^7

	private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

	private static final int BASE = ALPHABET.length();

	private static final int[] CHAR_TO_VALUE = new int[128];

	private static final int HALF_BITS = 21;

	private static final long HALF_MASK = (1L << HALF_BITS) - 1L;

	private static final long[] ROUND_KEYS = {
			0x243F6A8885A308D3L,
			0x13198A2E03707344L,
			0xA4093822299F31D0L,
			0x082EFA98EC4E6C89L
	};

	static {
		Arrays.fill(CHAR_TO_VALUE, -1);
		for (int i = 0; i < ALPHABET.length(); i++) {
			CHAR_TO_VALUE[ALPHABET.charAt(i)] = i;
		}
	}

	public String encode(long sequenceId) {
		if (sequenceId < 0 || sequenceId >= KEYSPACE_SIZE) {
			throw new IllegalArgumentException(
					"Sequence ID must be in [0, " + (KEYSPACE_SIZE - 1) + "], got: " + sequenceId);
		}
		long permuted = permute(sequenceId);
		return toBase62(permuted);
	}

	public long decode(String shortCode) {
		if (shortCode == null || shortCode.length() != CODE_LENGTH) {
			throw new IllegalArgumentException("Short Code must be exactly " + CODE_LENGTH + " characters");
		}
		long permuted = fromBase62(shortCode);
		return unpermute(permuted);
	}

	private static long permute(long value) {
		long current = value;
		do {
			current = feistelForward(current);
		} while (current >= KEYSPACE_SIZE);
		return current;
	}

	private static long unpermute(long value) {
		long current = value;
		do {
			current = feistelInverse(current);
		} while (current >= KEYSPACE_SIZE);
		return current;
	}

	private static long feistelForward(long value) {
		long left = (value >>> HALF_BITS) & HALF_MASK;
		long right = value & HALF_MASK;
		for (long roundKey : ROUND_KEYS) {
			long nextLeft = right;
			long nextRight = left ^ roundFunction(right, roundKey);
			left = nextLeft;
			right = nextRight;
		}
		return (left << HALF_BITS) | right;
	}

	private static long feistelInverse(long value) {
		long left = (value >>> HALF_BITS) & HALF_MASK;
		long right = value & HALF_MASK;
		for (int i = ROUND_KEYS.length - 1; i >= 0; i--) {
			long prevRight = left;
			long prevLeft = right ^ roundFunction(left, ROUND_KEYS[i]);
			left = prevLeft;
			right = prevRight;
		}
		return (left << HALF_BITS) | right;
	}

	private static long roundFunction(long half, long roundKey) {
		long z = (half ^ roundKey) + 0x9E3779B97F4A7C15L;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		z = z ^ (z >>> 31);
		return z & HALF_MASK;
	}

	private static String toBase62(long value) {
		char[] chars = new char[CODE_LENGTH];
		long remaining = value;
		for (int i = CODE_LENGTH - 1; i >= 0; i--) {
			chars[i] = ALPHABET.charAt((int) (remaining % BASE));
			remaining /= BASE;
		}
		return new String(chars);
	}

	private static long fromBase62(String shortCode) {
		long value = 0L;
		for (int i = 0; i < CODE_LENGTH; i++) {
			char c = shortCode.charAt(i);
			int digit = (c < CHAR_TO_VALUE.length) ? CHAR_TO_VALUE[c] : -1;
			if (digit < 0) {
				throw new IllegalArgumentException("Invalid Base62 character in Short Code: '" + c + "'");
			}
			value = value * BASE + digit;
		}
		return value;
	}

}
