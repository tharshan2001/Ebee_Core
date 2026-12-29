package com.ebee.user.repository;

import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {

    /**
     * Capitals don't matter. Accounts from before that rule may differ only in capitals: the exact address
     * goes first, then the oldest.
     */
    @Query("SELECT u FROM User u WHERE LOWER(u.email) = LOWER(TRIM(:email)) "
            + "ORDER BY CASE WHEN u.email = :email THEN 0 ELSE 1 END, u.createdAt, u.id LIMIT 1")
    Optional<User> findByEmail(@Param("email") String email);

    @Query("SELECT COUNT(u) > 0 FROM User u WHERE LOWER(u.email) = LOWER(TRIM(:email))")
    boolean existsByEmail(@Param("email") String email);

    @Query("SELECT COUNT(u) > 0 FROM User u WHERE LOWER(u.email) = LOWER(TRIM(:email)) AND u.id <> :id")
    boolean existsByEmailAndIdNot(@Param("email") String email, @Param("id") UUID id);

    List<User> findByRole(RoleType role);

    List<User> findByRoleIn(List<RoleType> roles);

    List<User> findByIsActiveTrue();
}
