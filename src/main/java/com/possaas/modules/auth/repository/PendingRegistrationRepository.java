package com.possaas.modules.auth.repository;

import com.possaas.modules.auth.entity.PendingRegistration;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PendingRegistrationRepository extends JpaRepository<PendingRegistration, UUID> {
    /** Serializes verify/resend on one sign-up, so attempts are counted exactly and it completes once. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PendingRegistration p where p.id = :id")
    Optional<PendingRegistration> findForUpdate(@Param("id") UUID id);

    @Modifying
    @Query("delete from PendingRegistration p where p.expiresAt < :now or p.completedAt < :completedBefore")
    int deleteStale(@Param("now") Instant now, @Param("completedBefore") Instant completedBefore);

    @Modifying
    @Query("delete from PendingRegistration p where p.email = :email")
    int deleteByEmail(@Param("email") String email);
}
