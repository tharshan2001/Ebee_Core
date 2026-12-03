package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.ActionPreview;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.entity.AssistantAction;
import com.ebee.assistant.enums.ActionStatus;
import com.ebee.assistant.repository.AssistantActionRepository;
import com.ebee.assistant.service.task.ChatTask;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Prepare, then approve or reject. Only the person who prepared something can decide it, once, within the
 * time limit, and only if it still comes to exactly what they were shown.
 *
 * <p>Deliberately not one transaction: the claim commits first, so a second approval cannot start while the
 * work is being done, and each service keeps its own transaction and retries.
 */
@Service
public class ActionService {

    static final Duration TIME_LIMIT = Duration.ofMinutes(15);
    private static final String ENTITY = "AssistantAction";

    record Payload(Map<String, String> values, ChatTask.Summary shown) {
    }

    private final AssistantActionRepository repository;
    private final Map<String, ChatTask> tasks;
    private final SecurityService securityService;
    private final AuditLogService auditLogService;
    private final AssistantProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock = Clock.systemDefaultZone();

    public ActionService(AssistantActionRepository repository, List<ChatTask> tasks, SecurityService securityService,
                         AuditLogService auditLogService, AssistantProperties properties, ObjectMapper objectMapper) {
        this.repository = repository;
        this.tasks = tasks.stream().collect(Collectors.toMap(ChatTask::type, Function.identity()));
        this.securityService = securityService;
        this.auditLogService = auditLogService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public ActionPreview prepare(ChatTask task, Map<String, String> values) {
        requireEnabled();
        ChatTask.Summary summary = task.check(values);
        LocalDateTime now = LocalDateTime.now(clock);
        AssistantAction action = repository.save(new AssistantAction(securityService.getCurrentUserId(), task.type(),
                write(new Payload(values, summary)), now, now.plus(TIME_LIMIT)));
        return preview(action, summary, ActionStatus.PENDING, null);
    }

    /** Drops a preview that a newer one replaces. Quietly does nothing if it was already decided. */
    public void discard(UUID id) {
        if (id != null) {
            repository.claim(id, securityService.getCurrentUserId(), ActionStatus.REJECTED, LocalDateTime.now(clock));
        }
    }

    public ActionPreview approve(UUID id) {
        requireEnabled();
        UUID userId = securityService.getCurrentUserId();
        claim(id, userId, ActionStatus.EXECUTING);
        AssistantAction action = own(id, userId);
        Payload payload = read(action.getPayload());
        AssistantReply.Link result;
        try {
            ChatTask task = tasks.get(action.getActionType());
            if (!task.check(payload.values()).lines().equals(payload.shown().lines())) {
                throw new IllegalStateException("Something changed since this was prepared. Prepare it again.");
            }
            result = task.execute(payload.values(), userId);
        } catch (RuntimeException e) {
            // The service that failed rolled its own work back, so the action can safely wait again.
            repository.finish(id, ActionStatus.PENDING, null, null);
            throw e;
        }
        repository.finish(id, ActionStatus.EXECUTED, result.label(), result.route());
        auditLogService.record(AuditAction.STATUS_CHANGE, ENTITY, id, "Approved in Mr. Buzz: " + result.label());
        return preview(action, payload.shown(), ActionStatus.EXECUTED, result);
    }

    public void reject(UUID id) {
        requireEnabled();
        claim(id, securityService.getCurrentUserId(), ActionStatus.REJECTED);
        auditLogService.record(AuditAction.STATUS_CHANGE, ENTITY, id, "Rejected in Mr. Buzz");
    }

    private void claim(UUID id, UUID userId, ActionStatus to) {
        if (repository.claim(id, userId, to, LocalDateTime.now(clock)) == 1) {
            return;
        }
        throw new IllegalStateException(switch (own(id, userId).getStatus()) {
            case PENDING -> "This preview has expired. Prepare it again.";
            case EXECUTING -> "This is already being done. Check before trying again.";
            case EXECUTED -> "This has already been done.";
            case REJECTED -> "This was rejected or replaced. Use the newest preview.";
        });
    }

    /** Someone else's action looks the same as a missing one. */
    private AssistantAction own(UUID id, UUID userId) {
        return repository.findById(id)
                .filter(action -> action.getRequestedBy().equals(userId))
                .orElseThrow(() -> new ResourceNotFoundException("That preview was not found."));
    }

    private static ActionPreview preview(AssistantAction action, ChatTask.Summary summary, ActionStatus status,
                                         AssistantReply.Link result) {
        return new ActionPreview(action.getId(), status, summary.title(), summary.lines(), summary.note(),
                summary.approveLabel(), result, action.getExpiresAt());
    }

    private String write(Payload payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Couldn't store that preview.", e);
        }
    }

    private Payload read(String json) {
        try {
            return objectMapper.readValue(json, Payload.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Couldn't read that preview. Prepare it again.", e);
        }
    }

    private void requireEnabled() {
        if (!properties.enabled()) {
            throw new IllegalStateException("Mr. Buzz is switched off.");
        }
    }
}
