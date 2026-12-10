package com.ebee.assistant.controller;

import com.ebee.assistant.dto.AssistantHomeResponse;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.ChatRequest;
import com.ebee.assistant.dto.MissedQuestionRequest;
import com.ebee.assistant.service.AssistantService;
import com.ebee.assistant.service.MissedQuestionService;
import com.ebee.common.response.ApiResponse;
import jakarta.validation.Valid;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Consumer;

@RestController
@RequestMapping("/api/assistant")
@PreAuthorize("hasRole('ADMIN')")
public class AssistantController {

    private final AssistantService assistantService;

    private final ObjectMapper json;

    private final MissedQuestionService missedQuestions;

    public AssistantController(AssistantService assistantService, ObjectMapper json,
                               MissedQuestionService missedQuestions) {
        this.assistantService = assistantService;
        this.missedQuestions = missedQuestions;
        this.json = json;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<AssistantHomeResponse>> home() {
        return ResponseEntity.ok(ApiResponse.success("Assistant ready", assistantService.home()));
    }

    /** The "Not what I meant" button. */
    @PostMapping("/misses")
    public ResponseEntity<ApiResponse<Void>> missed(@Valid @RequestBody MissedQuestionRequest request) {
        missedQuestions.record(request);
        return ResponseEntity.ok(ApiResponse.success("Noted"));
    }

    @PostMapping("/chat")
    public ResponseEntity<ApiResponse<AssistantReply>> chat(@Valid @RequestBody ChatRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Answered", assistantService.chat(request)));
    }

    /**
     * The same conversation, one JSON object a line: {@code {"text": ...}} while the model writes, then
     * {@code {"reply": ...}}. Written on the request thread, so the caller's identity applies throughout.
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.APPLICATION_NDJSON_VALUE)
    public void chatStream(@Valid @RequestBody ChatRequest request, HttpServletResponse response) {
        Consumer<Object> send = line -> write(response, line);
        AssistantReply reply = assistantService.chat(request, text -> send.accept(Map.of("text", text)));
        send.accept(Map.of("reply", reply));
    }

    private void write(HttpServletResponse response, Object line) {
        try {
            if (!response.isCommitted()) {
                response.setContentType(MediaType.APPLICATION_NDJSON_VALUE);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                // Tells nginx to pass each line on as it is written.
                response.setHeader("X-Accel-Buffering", "no");
            }
            response.getOutputStream().write((json.writeValueAsString(line) + "\n").getBytes(StandardCharsets.UTF_8));
            response.flushBuffer();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
