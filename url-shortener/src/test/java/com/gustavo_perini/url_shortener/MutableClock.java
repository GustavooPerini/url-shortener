package com.gustavo_perini.url_shortener;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

public class MutableClock extends Clock {

	private final AtomicReference<Instant> currentInstant;

	private final ZoneId zone;

	public MutableClock(Instant initialInstant) {
		this(new AtomicReference<>(initialInstant), ZoneOffset.UTC);
	}

	private MutableClock(AtomicReference<Instant> currentInstant, ZoneId zone) {
		this.currentInstant = currentInstant;
		this.zone = zone;
	}

	public void setInstant(Instant instant) {
		this.currentInstant.set(instant);
	}

	@Override
	public ZoneId getZone() {
		return this.zone;
	}

	@Override
	public Clock withZone(ZoneId zone) {
		return new MutableClock(this.currentInstant, zone);
	}

	@Override
	public Instant instant() {
		return this.currentInstant.get();
	}

}
