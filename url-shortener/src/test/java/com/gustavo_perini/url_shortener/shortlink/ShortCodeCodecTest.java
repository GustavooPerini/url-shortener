package com.gustavo_perini.url_shortener.shortlink;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ShortCodeCodecTest {

	private final ShortCodeCodec codec = new ShortCodeCodec();

	@Test
	void encodeProducesFixedSevenCharacterBase62CodeAndRoundTrips() {
		long[] sampleIds = { 0L, 1L, 2L, 61L, 62L, 1_000_000L, ShortCodeCodec.KEYSPACE_SIZE - 2,
				ShortCodeCodec.KEYSPACE_SIZE - 1 };

		for (long id : sampleIds) {
			String shortCode = codec.encode(id);

			assertThat(shortCode).matches("^[a-zA-Z0-9]{7}$");
			assertThat(codec.decode(shortCode)).isEqualTo(id);
		}
	}

	@Test
	void encodeIsBijectiveAcrossTenThousandConsecutiveSequenceIds() {
		int count = 10_000;
		Set<String> seenCodes = new HashSet<>(count);

		for (long id = 1; id <= count; id++) {
			String code = codec.encode(id);
			assertThat(code).matches("^[a-zA-Z0-9]{7}$");
			assertThat(seenCodes.add(code)).as("duplicate Short Code for sequence ID %d", id).isTrue();
			assertThat(codec.decode(code)).isEqualTo(id);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "0000000", "zzzzzzz", "ZZZZZZZ", "aB3xY9z", "9999999" })
	void decodeThenEncodeRoundTripsBackToOriginalShortCode(String shortCode) {
		long id = codec.decode(shortCode);

		assertThat(id).isBetween(0L, ShortCodeCodec.KEYSPACE_SIZE - 1);
		assertThat(codec.encode(id)).isEqualTo(shortCode);
	}

	@Test
	void consecutiveSequenceIdsAreNonSequentialAndWellDistributedAcrossKeyspace() {
		List<String> codes = LongStream.rangeClosed(1, 1_000)
				.mapToObj(codec::encode)
				.toList();

		Set<Character> distinctFirstChars = new HashSet<>();
		int ascendingAdjacentPairs = 0;
		for (int i = 0; i < codes.size(); i++) {
			distinctFirstChars.add(codes.get(i).charAt(0));
			if (i > 0 && codes.get(i).compareTo(codes.get(i - 1)) > 0) {
				ascendingAdjacentPairs++;
			}
		}

		// Uniform distribution over 62 leading symbols across 1,000 draws covers virtually all 62 symbols
		assertThat(distinctFirstChars.size()).isGreaterThanOrEqualTo(50);
		// Non-sequential output should look roughly 50/50 ascending vs descending, nowhere near monotonic
		assertThat(ascendingAdjacentPairs).isBetween(400, 600);
	}

	@ParameterizedTest
	@ValueSource(longs = { -1L, Long.MIN_VALUE, ShortCodeCodec.KEYSPACE_SIZE, ShortCodeCodec.KEYSPACE_SIZE + 1 })
	void encodeRejectsOutOfRangeSequenceIds(long invalidId) {
		assertThatThrownBy(() -> codec.encode(invalidId))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void decodeRejectsNullWrongLengthOrNonBase62Characters() {
		assertThatThrownBy(() -> codec.decode(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> codec.decode("abc123")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> codec.decode("abc12345")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> codec.decode("abc-123")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> codec.decode("abc_123")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> codec.decode("abcé123")).isInstanceOf(IllegalArgumentException.class);
	}

}
