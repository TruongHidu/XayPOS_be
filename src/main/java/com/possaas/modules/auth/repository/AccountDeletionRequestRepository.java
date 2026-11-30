package com.possaas.modules.auth.repository;

import com.possaas.modules.auth.entity.AccountDeletionRequest;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import com.possaas.modules.auth.entity.AccountDeletionStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountDeletionRequestRepository extends JpaRepository<AccountDeletionRequest, UUID> {
    Optional<AccountDeletionRequest> findByUserIdAndStatus(UUID userId, AccountDeletionStatus status);

    boolean existsByUserIdAndStatus(UUID userId, AccountDeletionStatus status);

    boolean existsByRestaurantIdAndScopeAndStatus(
        UUID restaurantId,
        AccountDeletionScope scope,
        AccountDeletionStatus status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select r from AccountDeletionRequest r
        where r.userId = :userId
          and r.status = com.possaas.modules.auth.entity.AccountDeletionStatus.PENDING
        """)
    Optional<AccountDeletionRequest> findPendingByUserIdForUpdate(@Param("userId") UUID userId);

    @Query(value = """
        select id from account_deletion_requests
        where status = 'PENDING' and scheduled_purge_at <= :now
        order by scheduled_purge_at asc, id asc
        limit :batchSize
        """, nativeQuery = true)
    List<UUID> findDuePendingIds(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Query(value = """
        select * from account_deletion_requests
        where id = :id and status = 'PENDING'
        for update skip locked
        """, nativeQuery = true)
    Optional<AccountDeletionRequest> lockPendingForPurge(@Param("id") UUID id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update AccountDeletionRequest r
        set r.status = com.possaas.modules.auth.entity.AccountDeletionStatus.COMPLETED,
            r.completedAt = :completedAt
        where r.restaurantId = :restaurantId
          and r.status = com.possaas.modules.auth.entity.AccountDeletionStatus.PENDING
          and r.id <> :excludeRequestId
        """)
    int completeOtherPendingForRestaurant(
        @Param("restaurantId") UUID restaurantId,
        @Param("excludeRequestId") UUID excludeRequestId,
        @Param("completedAt") Instant completedAt
    );
}
