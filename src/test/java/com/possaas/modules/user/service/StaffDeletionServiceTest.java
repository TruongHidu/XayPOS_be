package com.possaas.modules.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.possaas.common.exception.BusinessException;
import com.possaas.common.security.CurrentUser;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.authorization.entity.Role;
import com.possaas.modules.user.application.port.StaffAccountPurger;
import com.possaas.modules.user.entity.User;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;

class StaffDeletionServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");

    @Test
    @SuppressWarnings("unchecked")
    void deletesStaffInExpectedOrderAndRecordsPiiFreeAudit() {
        StaffAccessService access = mock(StaffAccessService.class);
        StaffManagementPolicy policy = mock(StaffManagementPolicy.class);
        StaffAccountPurger purger = mock(StaffAccountPurger.class);
        AuditService audit = mock(AuditService.class);

        UUID restaurantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        CurrentUser actor = new CurrentUser(ownerId, restaurantId, "owner@example.com", "OWNER", Set.of("STAFF_DELETE"));

        User target = new User();
        target.setId(staffId);
        target.setRestaurantId(restaurantId);
        target.setName("Nguyen Van A");
        target.setEmail("waiter@example.com");
        target.setPhone("0901234567");
        target.setActive(true);

        Role waiterRole = new Role();
        waiterRole.setId(UUID.randomUUID());
        waiterRole.setCode("WAITER");

        when(access.requireAccess(false, true)).thenReturn(actor);
        when(access.target(restaurantId, staffId, true)).thenReturn(target);
        when(access.role(target)).thenReturn(waiterRole);

        StaffDeletionService service = new StaffDeletionService(
            access,
            policy,
            purger,
            audit,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
        service.delete(staffId, "  Resigned  ", "127.0.0.1");

        InOrder order = inOrder(access, policy, purger, audit);
        order.verify(access).requireAccess(false, true);
        order.verify(access).target(restaurantId, staffId, true);
        order.verify(access).role(target);
        order.verify(policy).requireTarget(actor, staffId, "WAITER");
        order.verify(purger).purge(target, NOW);

        ArgumentCaptor<Map<String, Object>> beforeCaptor = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, Object>> afterCaptor = ArgumentCaptor.forClass(Map.class);
        order.verify(audit).record(
            eq(restaurantId),
            eq(ownerId),
            eq("STAFF_DELETED"),
            eq("users"),
            eq(staffId),
            beforeCaptor.capture(),
            afterCaptor.capture(),
            eq("127.0.0.1")
        );

        assertThat(beforeCaptor.getValue()).containsEntry("roleCode", "WAITER").containsEntry("active", true);
        assertThat(beforeCaptor.getValue().toString()).doesNotContain("waiter@example.com", "0901234567", "Nguyen Van A");
        assertThat(afterCaptor.getValue()).containsEntry("deleted", true).containsEntry("reason", "Resigned");
    }

    @Test
    @SuppressWarnings("unchecked")
    void omitsBlankReasonAndRejectsTooLongReason() {
        StaffAccessService access = mock(StaffAccessService.class);
        StaffManagementPolicy policy = mock(StaffManagementPolicy.class);
        StaffAccountPurger purger = mock(StaffAccountPurger.class);
        AuditService audit = mock(AuditService.class);

        UUID restaurantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        CurrentUser actor = new CurrentUser(ownerId, restaurantId, "owner@example.com", "OWNER", Set.of("STAFF_DELETE"));
        User target = new User();
        target.setId(staffId);
        target.setActive(false);
        Role role = new Role();
        role.setCode("KITCHEN");

        when(access.requireAccess(false, true)).thenReturn(actor);
        when(access.target(restaurantId, staffId, true)).thenReturn(target);
        when(access.role(target)).thenReturn(role);

        StaffDeletionService service = new StaffDeletionService(
            access,
            policy,
            purger,
            audit,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> service.delete(staffId, "x".repeat(501), "127.0.0.1"))
            .isInstanceOfSatisfying(BusinessException.class, ex -> {
                assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(ex.getCode()).isEqualTo("VALIDATION_ERROR");
            });
        verifyNoInteractions(purger, audit);

        service.delete(staffId, "   ", null);
        ArgumentCaptor<Map<String, Object>> afterCaptor = ArgumentCaptor.forClass(Map.class);
        org.mockito.Mockito.verify(audit).record(
            eq(restaurantId),
            eq(ownerId),
            eq("STAFF_DELETED"),
            eq("users"),
            eq(staffId),
            any(),
            afterCaptor.capture(),
            isNull()
        );
        assertThat(afterCaptor.getValue()).containsExactlyEntriesOf(Map.of("deleted", true));
    }
}
