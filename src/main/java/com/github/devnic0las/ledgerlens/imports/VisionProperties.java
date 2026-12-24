package com.github.devnic0las.ledgerlens.imports;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "lens.vision")
public record VisionProperties(String url, String apiKey, String model, String path) {
}
