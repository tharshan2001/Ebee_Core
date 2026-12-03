package com.ebee.assistant.service;

import com.ebee.assistant.model.CatalogEntry;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The retrieval half of RAG: every page and guide held as vectors in memory, searched by meaning.
 * Rebuilt at startup from the catalogue, so there is no table to keep in step.
 */
public class KnowledgeIndex {

    private static final String ENTRY_ID = "entryId";

    public record Hit(CatalogEntry entry, double score) {
    }

    private final VectorStore store;
    private final Map<String, CatalogEntry> entries;
    private final double minScore;
    private final int size;

    private KnowledgeIndex(VectorStore store, Map<String, CatalogEntry> entries, double minScore, int size) {
        this.store = store;
        this.entries = entries;
        this.minScore = minScore;
        this.size = size;
    }

    public static KnowledgeIndex unavailable() {
        return new KnowledgeIndex(null, Map.of(), 0, 0);
    }

    public static KnowledgeIndex build(EmbeddingModel model, Collection<CatalogEntry> catalog, double minScore) {
        Map<String, CatalogEntry> entries = new LinkedHashMap<>();
        List<Document> chunks = new ArrayList<>();
        for (CatalogEntry entry : catalog) {
            entries.put(entry.id(), entry);
            chunks(entry).forEach(text -> chunks.add(new Document(text, Map.of(ENTRY_ID, entry.id()))));
        }
        SimpleVectorStore store = SimpleVectorStore.builder(model).build();
        store.add(chunks);
        return new KnowledgeIndex(store, entries, minScore, chunks.size());
    }

    /**
     * Several short passages per entry, because a question matches one angle of it: what it is, the words
     * people use for it, or what its steps say.
     */
    static List<String> chunks(CatalogEntry entry) {
        List<String> chunks = new ArrayList<>();
        chunks.add(entry.title() + ". " + entry.summary());
        entry.keywords().forEach(keyword -> chunks.add(keyword + " - " + entry.title()));
        chunks.addAll(entry.about());
        if (!entry.steps().isEmpty()) {
            chunks.add(entry.title() + ". " + plain(String.join(" ", entry.steps())));
        }
        if (entry.note() != null) {
            chunks.add(entry.title() + ". " + plain(entry.note()));
        }
        return chunks;
    }

    static String plain(String text) {
        return text.replace("**", "");
    }

    public boolean available() {
        return store != null;
    }

    /** The best matching entries the caller may see, best first; each entry appears once. */
    public List<Hit> search(String question, Predicate<CatalogEntry> visible, int limit) {
        if (!available()) {
            return List.of();
        }
        Map<String, Hit> hits = new LinkedHashMap<>();
        SearchRequest request = SearchRequest.builder().query(question).topK(size)
                .similarityThreshold(minScore).build();
        for (Document chunk : store.similaritySearch(request)) {
            CatalogEntry entry = entries.get((String) chunk.getMetadata().get(ENTRY_ID));
            if (visible.test(entry)) {
                hits.putIfAbsent(entry.id(), new Hit(entry, chunk.getScore()));
            }
        }
        return hits.values().stream().limit(limit).toList();
    }
}
