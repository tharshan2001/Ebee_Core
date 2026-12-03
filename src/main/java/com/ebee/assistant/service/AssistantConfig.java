package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Files;
import java.nio.file.Path;

@Configuration
@EnableConfigurationProperties(AssistantProperties.class)
public class AssistantConfig {

    private static final Logger log = LoggerFactory.getLogger(AssistantConfig.class);

    /** Search is optional: without the embedding files the rest of Ebee, and the suggestions, still work. */
    @Bean
    public KnowledgeIndex knowledgeIndex(AssistantProperties properties, AssistantCatalog catalog) {
        String directory = properties.retrieval().embeddingDir();
        if (!properties.enabled() || directory.isBlank()) {
            return KnowledgeIndex.unavailable();
        }
        Path folder = Path.of(directory);
        if (!Files.isRegularFile(folder.resolve("model.onnx")) || !Files.isRegularFile(folder.resolve("tokenizer.json"))) {
            log.warn("Mr. Buzz search is off: model.onnx and tokenizer.json were not found in {}", folder);
            return KnowledgeIndex.unavailable();
        }
        try {
            return KnowledgeIndex.build(new OnnxEmbeddingModel(folder), catalog.all(), properties.retrieval().minScore());
        } catch (Exception | LinkageError e) {
            // LinkageError: the native libraries need glibc, so an Alpine image cannot load them.
            log.error("Mr. Buzz search is off: the embedding model could not be loaded", e);
            return KnowledgeIndex.unavailable();
        }
    }
}
