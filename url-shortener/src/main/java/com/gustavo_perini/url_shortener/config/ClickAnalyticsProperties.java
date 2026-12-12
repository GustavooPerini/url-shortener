package com.gustavo_perini.url_shortener.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "app.shortener.analytics")
public record ClickAnalyticsProperties(
		@DefaultValue("short-link-clicks") String topic,
		@DefaultValue("3") int topicPartitions,
		@DefaultValue("1") short topicReplicas,
		@DefaultValue("10000") int publishQueueCapacity) {

	public ClickAnalyticsProperties {
		if (topic == null || topic.isBlank()) {
			throw new IllegalArgumentException("app.shortener.analytics.topic must not be blank");
		}
		if (topicPartitions <= 0) {
			throw new IllegalArgumentException("app.shortener.analytics.topic-partitions must be positive");
		}
		if (topicReplicas <= 0) {
			throw new IllegalArgumentException("app.shortener.analytics.topic-replicas must be positive");
		}
		if (publishQueueCapacity <= 0) {
			throw new IllegalArgumentException("app.shortener.analytics.publish-queue-capacity must be positive");
		}
	}

}
