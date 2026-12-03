package com.ebee.assistant.service;

import com.ebee.assistant.model.CatalogEntry;
import com.ebee.assistant.service.live.CustomerByPhoneAnswer;
import com.ebee.assistant.service.live.Identifiers;
import com.ebee.assistant.service.live.LiveAnswer;
import com.ebee.assistant.service.live.OrderLookupAnswer;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The registry of live answers. Startup fails if an entry in answers.json has no code behind it. */
@Component
public class LiveAnswers {

    private final Map<String, LiveAnswer> answers;

    public LiveAnswers(List<LiveAnswer> available, AssistantCatalog catalog) {
        this.answers = available.stream().collect(Collectors.toMap(LiveAnswer::id, Function.identity()));
        for (CatalogEntry entry : catalog.all()) {
            if (entry.type() == CatalogEntry.Type.DATA && !answers.containsKey(entry.id())) {
                throw new IllegalStateException("No live answer implements " + entry.id());
            }
        }
    }

    /** The lookup to run when the question carries an order or phone number. */
    public Optional<String> lookupFor(String question) {
        if (Identifiers.orderNumber(question).isPresent()) {
            return Optional.of(OrderLookupAnswer.ID);
        }
        return Identifiers.phone(question).map(phone -> CustomerByPhoneAnswer.ID);
    }

    public LiveAnswer.Result answer(String id, String question) {
        return answers.get(id).answer(question);
    }
}
