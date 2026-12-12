package com.gustavo_perini.url_shortener.config;

import java.util.concurrent.ThreadPoolExecutor;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class KafkaConfig {

	public static final String CLICK_PUBLISH_EXECUTOR = "clickEventPublishExecutor";

	@Bean
	NewTopic clickEventsTopic(ClickAnalyticsProperties properties) {
		return TopicBuilder.name(properties.topic())
				.partitions(properties.topicPartitions())
				.replicas(properties.topicReplicas())
				.build();
	}

	@Bean(name = CLICK_PUBLISH_EXECUTOR)
	ThreadPoolTaskExecutor clickEventPublishExecutor(ClickAnalyticsProperties properties) {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(2);
		executor.setMaxPoolSize(4);
		executor.setQueueCapacity(properties.publishQueueCapacity());
		executor.setThreadNamePrefix("click-publish-");
		executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
		executor.setWaitForTasksToCompleteOnShutdown(false);
		executor.initialize();
		return executor;
	}

}
