package com.gustavo_perini.url_shortener.click;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class ClickBatchConsumer {

	private static final Logger log = LoggerFactory.getLogger(ClickBatchConsumer.class);

	private final ObjectMapper objectMapper;

	private final ClickRepository clickRepository;

	public ClickBatchConsumer(ObjectMapper objectMapper, ClickRepository clickRepository) {
		this.objectMapper = objectMapper;
		this.clickRepository = clickRepository;
	}

	@KafkaListener(
			topics = "${app.shortener.analytics.topic:short-link-clicks}",
			groupId = "${spring.kafka.consumer.group-id:click-analytics-consumer}")
	public void consume(List<String> payloads) {
		List<ClickEvent> events = new ArrayList<>(payloads.size());
		for (String payload : payloads) {
			try {
				ClickEvent event = objectMapper.readValue(payload, ClickEvent.class);
				if (event == null || event.shortLinkId() <= 0 || event.shortCode() == null || event.clickedAt() == null) {
					log.warn("Ignoring malformed Click event payload: missing required fields");
					continue;
				}
				events.add(event);
			}
			catch (RuntimeException ex) {
				log.warn("Ignoring undeserializable Click event payload: {}", ex.getMessage());
			}
		}
		if (!events.isEmpty()) {
			clickRepository.batchInsert(events);
		}
	}

}
