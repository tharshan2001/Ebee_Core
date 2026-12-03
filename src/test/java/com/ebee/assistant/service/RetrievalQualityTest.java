package com.ebee.assistant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real embeddings against real questions ({@code assistant/retrieval-questions.txt}). Needs the model files,
 * so it runs only where ASSISTANT_EMBEDDING_DIR is set; CI skips it.
 */
@EnabledIfEnvironmentVariable(named = "ASSISTANT_EMBEDDING_DIR", matches = ".+")
class RetrievalQualityTest {

    @Test
    void findsTheRightEntryForRealQuestions() throws Exception {
        try (OnnxEmbeddingModel model = new OnnxEmbeddingModel(Path.of(System.getenv("ASSISTANT_EMBEDDING_DIR")))) {
            AssistantCatalog catalog = new AssistantCatalog(new ObjectMapper());
            KnowledgeIndex index = KnowledgeIndex.build(model, catalog.all(), 0.35);
            List<String> misses = new ArrayList<>();
            int total = 0;
            int top = 0;
            int near = 0;
            int unrelated = 0;
            int refused = 0;
            for (String line : new String(getClass().getResourceAsStream("/assistant/retrieval-questions.txt")
                    .readAllBytes()).lines().filter(l -> l.contains("|")).toList()) {
                String question = line.substring(0, line.indexOf('|')).strip();
                List<String> expected = List.of(line.substring(line.indexOf('|') + 1).strip().split("\\s*,\\s*"));
                List<KnowledgeIndex.Hit> hits = index.search(question, e -> true, 4);
                String found = hits.stream().map(h -> h.entry().id() + "=" + String.format("%.2f", h.score()))
                        .collect(Collectors.joining(" "));
                if (expected.contains("none")) {
                    unrelated++;
                    if (hits.isEmpty()) {
                        refused++;
                    } else {
                        misses.add(question + " -> " + found);
                    }
                    continue;
                }
                total++;
                if (!hits.isEmpty() && expected.contains(AssistantService.preferred(hits).id())) {
                    top++;
                } else {
                    misses.add(question + " -> " + found);
                }
                if (hits.stream().anyMatch(h -> expected.contains(h.entry().id()))) {
                    near++;
                }
            }
            misses.forEach(m -> System.out.println("MISS " + m));
            System.out.printf("RETRIEVAL shown=%d/%d top3=%d/%d unrelated-refused=%d/%d%n",
                    top, total, near, total, refused, unrelated);
            assertThat((double) near / total).isGreaterThanOrEqualTo(0.9);
            assertThat((double) top / total).isGreaterThanOrEqualTo(0.75);
        }
    }
}
