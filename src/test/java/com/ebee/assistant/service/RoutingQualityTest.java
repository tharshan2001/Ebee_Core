package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.ChatRequest;
import com.ebee.assistant.model.CatalogEntry;
import com.ebee.assistant.service.live.LiveAnswer;
import com.ebee.common.security.SecurityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What Mr. Buzz actually does with a message: the real routing and the real embeddings, with the chat model, live
 * figures and tasks stubbed. {@code routing-questions.txt} was used to tune the routing;
 * {@code routing-holdout.txt} was written beforehand and must not be, so it is the honest figure.
 * Lines are {@code question|group|accepted entries}, with {@code none} for ordinary chat.
 */
@EnabledIfEnvironmentVariable(named = "ASSISTANT_EMBEDDING_DIR", matches = ".+")
class RoutingQualityTest {

    private static final AssistantCatalog CATALOG = new AssistantCatalog(new ObjectMapper());
    private static OnnxEmbeddingModel model;
    private static AssistantService service;

    /** What happened to admin questions and to ordinary chat. */
    record Score(int admin, int right, int offered, int wrong, int missed, int chat, int kept, int asked, int taken) {
    }

    @BeforeAll
    static void load() throws Exception {
        model = new OnnxEmbeddingModel(Path.of(System.getenv("ASSISTANT_EMBEDDING_DIR")));
        AnswerWriter writer = mock(AnswerWriter.class);
        when(writer.chat(anyString(), anyList(), any())).thenReturn(Optional.of("chat"));
        LiveAnswers live = mock(LiveAnswers.class);
        when(live.lookupFor(anyString())).thenReturn(Optional.empty());
        when(live.answer(anyString(), anyString())).thenReturn(new LiveAnswer.Result("figures", List.of()));
        TaskConversation tasks = mock(TaskConversation.class);
        when(tasks.start(anyString(), anyString()))
                .thenAnswer(call -> AssistantReply.say(AssistantReply.Kind.TASK, call.getArgument(0), false, null, null));
        service = new AssistantService(CATALOG, KnowledgeIndex.build(model, CATALOG.all(), 0.35), writer, live, tasks,
                new AssistantProperties(true, new AssistantProperties.Retrieval("", 0.35),
                        new AssistantProperties.Answer(Duration.ofSeconds(1), 8)), mock(SecurityService.class));
    }

    @AfterAll
    static void close() throws Exception {
        model.close();
    }

    @Test
    void questionsTheRoutingWasTunedOn() throws IOException {
        Score score = score("routing-questions.txt");

        assertThat(score.right()).isGreaterThanOrEqualTo(27);
        assertThat(score.right() + score.offered()).isGreaterThanOrEqualTo(34);
        assertThat(score.taken()).isLessThanOrEqualTo(2);
    }

    @Test
    void questionsNeverTunedOn() throws IOException {
        Score score = score("routing-holdout.txt");

        assertThat(score.right() + score.offered()).isGreaterThanOrEqualTo(24);
        assertThat(score.taken()).isLessThanOrEqualTo(1);
    }

    private Score score(String file) throws IOException {
        int right = 0;
        int offered = 0;
        int wrong = 0;
        int missed = 0;
        int kept = 0;
        int asked = 0;
        int taken = 0;
        List<String> notes = new ArrayList<>();
        for (String line : new String(getClass().getResourceAsStream("/assistant/" + file).readAllBytes())
                .lines().filter(l -> l.contains("|")).toList()) {
            String[] part = line.split("\\|");
            List<String> expected = List.of(part[2].strip().split(","));
            expected.stream().filter(id -> !id.equals("none")).forEach(id -> assertThat(CATALOG.find(id)).as(id).isPresent());
            AssistantReply reply = service.chat(new ChatRequest(part[0], null));
            String got = opened(reply);
            String verdict;
            if (reply.kind() == AssistantReply.Kind.CHOICES) {
                if (expected.contains("none")) {
                    asked++;
                    verdict = "asked";
                } else if (reply.choices().stream().anyMatch(choice -> expected.contains(choice.id()))) {
                    offered++;
                    verdict = "offered";
                } else {
                    missed++;
                    verdict = "missed";
                }
                notes.add(verdict + " " + part[0] + " -> " + reply.choices().stream().map(AssistantReply.Choice::id).toList());
                continue;
            }
            if (expected.contains("none")) {
                if (got.equals("none")) {
                    kept++;
                    continue;
                }
                taken++;
                verdict = "taken";
            } else if (expected.contains(got)) {
                right++;
                continue;
            } else if (got.equals("none")) {
                missed++;
                verdict = "missed";
            } else {
                wrong++;
                verdict = "wrong";
            }
            notes.add(verdict + " " + part[0] + " -> " + got);
        }
        Score score = new Score(right + offered + wrong + missed, right, offered, wrong, missed,
                kept + asked + taken, kept, asked, taken);
        notes.forEach(System.out::println);
        System.out.println("ROUTING " + file + " " + score);
        return score;
    }

    /** The entry a reply opened, or "none" when the model just talked. */
    private static String opened(AssistantReply reply) {
        return switch (reply.kind()) {
            case CHAT -> "none";
            case TASK -> reply.text();
            default -> CATALOG.all().stream()
                    .filter(entry -> entry.title().equals(reply.title()) && entry.type() == type(reply.kind()))
                    .map(CatalogEntry::id).findFirst().orElse(reply.kind().name());
        };
    }

    private static CatalogEntry.Type type(AssistantReply.Kind kind) {
        return switch (kind) {
            case GUIDE -> CatalogEntry.Type.GUIDE;
            case DATA -> CatalogEntry.Type.DATA;
            default -> CatalogEntry.Type.PAGE;
        };
    }
}
