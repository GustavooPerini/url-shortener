package com.gustavo_perini.url_shortener;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

public class MutableClock extends Clock {

	private final AtomicReference<Instant> currentInstant;

	private final ZoneId zone;

	public MutableClock(Instant initialInstant) {
		this(initialInstant, ZoneOffset.UTC);
	}

	private MutableClock(Instant initialInstant, ZoneId zone) {
		this.currentInstant = new AtomicReference<>(initialInstant);
		this.zone = zone;
	}

	public void setInstant(Instant instant) {
		this.currentInstant.set(instant);
	}

	public void advanceBy(Duration duration) {
		this.currentInstant.updateAndGet(current -> current.plus(duration));
	}

	@Override
	public ZoneId getZone() {
		return this.zone;
	}

	@Override
	public Clock withZone(ZoneId zone) {
		return new MutableClock(this.currentInstant.get(), zone);
	}

	@Override
	public Instant instant() {
		return this.currentInstant.get();
	}

}
