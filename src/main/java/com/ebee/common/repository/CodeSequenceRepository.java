package com.ebee.common.repository;

import com.ebee.common.entity.CodeSequence;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface CodeSequenceRepository extends JpaRepository<CodeSequence, String> {

    /**
     * An insert, not {@code save}: save merges an id that already exists and reports success,
     * and a caught duplicate-key error would leave the caller's transaction unusable.
     */
    @Transactional
    @Modifying
    @Query(value = "INSERT INTO code_sequence (code) VALUES (:code) ON CONFLICT DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("code") String code);

    default boolean tryReserve(String code) {
        return insertIfAbsent(code) == 1;
    }
}
