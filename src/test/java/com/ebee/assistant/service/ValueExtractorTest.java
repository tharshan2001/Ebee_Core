package com.ebee.assistant.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ValueExtractorTest {

    @Test
    void readsPhoneAndDistrictWithoutTheModel() {
        var writer = org.mockito.Mockito.mock(AnswerWriter.class);
        org.mockito.Mockito.when(writer.complete(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(java.util.Optional.empty());
        var slots = java.util.List.of(
                new com.ebee.assistant.service.task.ChatTask.Slot("phone", "phone", "?", java.util.List.of(), false, false),
                new com.ebee.assistant.service.task.ChatTask.Slot("district", "district", "?", java.util.List.of(), false, false));

        var found = new ValueExtractor(writer, new com.fasterxml.jackson.databind.ObjectMapper())
                .extract("add customer Nimal Silva 071 222 3334 in vavuniya at 5", slots);

        assertThat(found).containsExactlyInAnyOrderEntriesOf(
                java.util.Map.of("phone", "0712223334", "district", "Vavuniya"));
    }

    @Test
    void keepsOnlyWhatTheUserActuallyWrote() {
        String message = "add chilli powder 250g in spices, we sell it at 450";

        assertThat(ValueExtractor.written("chilli powder 250g", message)).isTrue();
        assertThat(ValueExtractor.written("450", message)).isTrue();
        assertThat(ValueExtractor.written("chili powder 250g", message)).isFalse();
        assertThat(ValueExtractor.written("Product Name", "I want to add a product")).isFalse();
        assertThat(ValueExtractor.written("100", message)).isFalse();
        assertThat(ValueExtractor.written("45", message)).isFalse();
    }
}
