package com.ebee.agent.application.repository;

import com.ebee.agent.application.entity.AgentApplication;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface AgentApplicationRepository extends JpaRepository<AgentApplication, UUID> {

    /** Newest first. {@code q} is a lower-case LIKE pattern ("%" for every application). */
    @org.springframework.data.jpa.repository.Query("SELECT a FROM AgentApplication a WHERE LOWER(CONCAT(a.firstName, ' ', a.lastName)) LIKE :q "
            + "OR LOWER(a.email) LIKE :q OR a.phoneNumber LIKE :q ORDER BY a.createdAt DESC, a.id")
    org.springframework.data.domain.Page<AgentApplication> search(
            @org.springframework.data.repository.query.Param("q") String q, org.springframework.data.domain.Pageable pageable);
}
