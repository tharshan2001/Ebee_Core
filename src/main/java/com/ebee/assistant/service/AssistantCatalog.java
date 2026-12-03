package com.ebee.assistant.service;

import com.ebee.assistant.model.Audience;
import com.ebee.assistant.model.CatalogEntry;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The pages ({@code assistant/pages.json}) and workflow guides ({@code assistant/guides/*.md}) Mr. Buzz knows.
 * Loaded and checked once at startup, so a broken file fails the build rather than a user's question.
 */
@Component
public class AssistantCatalog {

    private static final Pattern STEP = Pattern.compile("^\\d+\\.\\s+(.+)$");

    private final Map<String, CatalogEntry> entries = new LinkedHashMap<>();

    public AssistantCatalog(ObjectMapper objectMapper) {
        loadList(objectMapper, "assistant/pages.json", CatalogEntry.Type.PAGE);
        loadList(objectMapper, "assistant/answers.json", CatalogEntry.Type.DATA);
        loadList(objectMapper, "assistant/actions.json", CatalogEntry.Type.ACTION);
        loadList(objectMapper, "assistant/forms.json", CatalogEntry.Type.FORM);
        loadGuides();
        checkRelated();
    }

    public Collection<CatalogEntry> all() {
        return entries.values();
    }

    public Optional<CatalogEntry> find(String id) {
        return Optional.ofNullable(entries.get(id));
    }

    private record PageDefinition(String id, String title, String route, String summary, Audience audience,
                                  List<String> keywords, List<String> about, List<String> related) {
    }

    private void loadList(ObjectMapper objectMapper, String file, CatalogEntry.Type type) {
        try (InputStream in = new ClassPathResource(file).getInputStream()) {
            for (PageDefinition page : objectMapper.readValue(in, new TypeReference<List<PageDefinition>>() {})) {
                add(new CatalogEntry(page.id(), type, page.title(), page.route(), page.summary(),
                        page.audience() == null ? Audience.ADMIN : page.audience(),
                        orEmpty(page.keywords()), orEmpty(page.about()), List.of(), null, orEmpty(page.related())));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    private void loadGuides() {
        try {
            Resource[] files = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:assistant/guides/*.md");
            Arrays.sort(files, Comparator.comparing(f -> String.valueOf(f.getFilename())));
            for (Resource file : files) {
                add(parseGuide(file.getFilename(), file.getContentAsString(StandardCharsets.UTF_8)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the assistant guides", e);
        }
    }

    /**
     * A guide is a header of {@code key: value} lines between two {@code ---} lines, then numbered steps.
     * Any other non-blank line after the header becomes the note.
     */
    static CatalogEntry parseGuide(String fileName, String content) {
        List<String> lines = content.lines().map(String::strip).toList();
        int end = lines.isEmpty() || !lines.get(0).equals("---") ? -1 : lines.subList(1, lines.size()).indexOf("---");
        if (end < 0) {
            throw new IllegalStateException("Guide " + fileName + " needs a header between --- lines");
        }
        Map<String, String> header = new HashMap<>();
        for (String line : lines.subList(1, end + 1)) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                header.put(line.substring(0, colon).strip(), line.substring(colon + 1).strip());
            }
        }
        List<String> steps = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (String line : lines.subList(end + 2, lines.size())) {
            Matcher step = STEP.matcher(line);
            if (step.matches()) {
                steps.add(step.group(1));
            } else if (!line.isBlank()) {
                notes.add(line);
            }
        }
        if (steps.isEmpty()) {
            throw new IllegalStateException("Guide " + fileName + " has no numbered steps");
        }
        return new CatalogEntry(
                required(header, "id", fileName), CatalogEntry.Type.GUIDE, required(header, "title", fileName),
                required(header, "route", fileName), required(header, "summary", fileName),
                Audience.valueOf(header.getOrDefault("audience", Audience.ADMIN.name())),
                list(header.get("keywords")), sentences(header.get("about")), List.copyOf(steps),
                notes.isEmpty() ? null : String.join(" ", notes), list(header.get("related")));
    }

    private static String required(Map<String, String> header, String key, String fileName) {
        String value = header.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Guide " + fileName + " is missing '" + key + "'");
        }
        return value;
    }

    private static List<String> list(String commaSeparated) {
        if (commaSeparated == null) {
            return List.of();
        }
        return Arrays.stream(commaSeparated.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static List<String> sentences(String semicolonSeparated) {
        if (semicolonSeparated == null) {
            return List.of();
        }
        return Arrays.stream(semicolonSeparated.split(";")).map(String::strip).filter(v -> !v.isEmpty()).toList();
    }

    private static List<String> orEmpty(List<String> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    private void add(CatalogEntry entry) {
        if (!entry.route().startsWith("/") || entry.route().startsWith("//")) {
            throw new IllegalStateException("Assistant entry " + entry.id() + " must open a page inside the admin");
        }
        if (entries.put(entry.id(), entry) != null) {
            throw new IllegalStateException("Duplicate assistant entry id: " + entry.id());
        }
    }

    private void checkRelated() {
        for (CatalogEntry entry : entries.values()) {
            for (String id : entry.related()) {
                if (!entries.containsKey(id)) {
                    throw new IllegalStateException("Assistant entry " + entry.id() + " refers to unknown id " + id);
                }
            }
        }
    }
}
