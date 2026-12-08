package com.gustavo_perini.url_shortener.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

	@Bean
	OpenAPI urlShortenerOpenApi() {
		return new OpenAPI()
				.info(new Info()
						.title("URL Shortener API")
						.version("v1")
						.description("Shortens Destination URLs into Short Links with obfuscated 7-character Base62 Short Codes and redirects visitors."));
	}

}
