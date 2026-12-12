package com.gustavo_perini.url_shortener.click;

import com.gustavo_perini.url_shortener.config.ClickAnalyticsProperties;
import com.gustavo_perini.url_shortener.config.KafkaConfig;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class ClickEventPublisher {

	private static final Logger log = LoggerFactory.getLogger(ClickEventPublisher.class);

	private final KafkaTemplate<String, String> kafkaTemplate;

	private final ObjectMapper objectMapper;

	private final ClickAnalyticsProperties properties;

	private final Executor publishExecutor;

	public ClickEventPublisher(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper,
			ClickAnalyticsProperties properties,
			@Qualifier(KafkaConfig.CLICK_PUBLISH_EXECUTOR) Executor publishExecutor) {
		this.kafkaTemplate = kafkaTemplate;
		this.objectMapper = objectMapper;
		this.properties = properties;
		this.publishExecutor = publishExecutor;
	}

	public void publish(ClickEvent event) {
		try {
			publishExecutor.execute(() -> sendToKafka(event));
		}
		catch (RejectedExecutionException ex) {
			log.warn("Click publish queue full; dropping Click event for Short Code '{}': {}",
					event.shortCode(), ex.getMessage());
		}
		catch (RuntimeException ex) {
			log.warn("Failed to schedule Click event publish for Short Code '{}': {}",
					event.shortCode(), ex.getMessage());
		}
	}

	private void sendToKafka(ClickEvent event) {
		try {
			String payload = objectMapper.writeValueAsString(event);
			kafkaTemplate.send(properties.topic(), event.shortCode(), payload)
					.whenComplete((result, ex) -> {
						if (ex != null) {
							log.warn("Failed to publish Click event for Short Code '{}': {}",
									event.shortCode(), ex.getMessage());
						}
					});
		}
		catch (RuntimeException ex) {
			log.warn("Failed to publish Click event for Short Code '{}': {}",
					event.shortCode(), ex.getMessage());
		}
	}

}
