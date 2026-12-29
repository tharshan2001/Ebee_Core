package com.ebee.common.exception;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;

/** What the person is told when the database refuses a value. */
class NotSavedMessageTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            ERROR: value too long for type character varying(100) | One of the texts is too long. It can have at most 100 characters
            ERROR: numeric field overflow | One of the numbers is too large
            ERROR: null value in column "name" | Couldn't save. Check the values and try again
            ERROR: duplicate key value violates unique constraint "x" | This value is already taken""", quoteCharacter = '`')
    void saysWhatToLookFor(String fromDatabase, String told) {
        var answer = new GlobalExceptionHandler().handleDataIntegrityViolation(
                new DataIntegrityViolationException("refused", new RuntimeException(fromDatabase)));
        assertThat(answer.getBody().getMessage()).isEqualTo(told);
    }
}
