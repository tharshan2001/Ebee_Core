package com.ebee.common.repository;

import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class CodeSequenceRepositoryTest extends RealDatabaseTest {

    @Autowired
    private CodeSequenceRepository repository;

    @Test
    void aCodeCanBeReservedOnlyOnce() {
        String code = "T-" + suffix;

        assertThat(repository.tryReserve(code)).isTrue();
        assertThat(repository.tryReserve(code)).isFalse();
    }
}
