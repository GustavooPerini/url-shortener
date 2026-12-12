package com.gustavo_perini.url_shortener.click;

import java.time.Instant;

public record ClickTimeBucket(Instant bucket, long clicks) {

}
