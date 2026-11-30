package com.possaas.modules.auth.controller;

import com.possaas.common.security.CurrentUser;
import com.possaas.modules.auth.dto.AccountDeletionPreviewResponse;
import com.possaas.modules.auth.dto.AccountDeletionResponse;
import com.possaas.modules.auth.dto.CancelAccountDeletionRequest;
import com.possaas.modules.auth.dto.CancelAccountDeletionResponse;
import com.possaas.modules.auth.dto.RequestAccountDeletionRequest;
import com.possaas.modules.auth.service.deletion.AccountDeletionCommandService;
import com.possaas.modules.auth.service.deletion.AccountDeletionQueryService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Self-service account deletion endpoints shared by both mobile (JSON token body) and web (HttpOnly refresh cookie).
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AccountDeletionController {
    private final AccountDeletionQueryService queryService;
    private final AccountDeletionCommandService commandService;
    private final AuthTokenTransport transport;

    @GetMapping("/me/deletion-preview")
    ResponseEntity<AccountDeletionPreviewResponse> preview(Authentication authentication) {
        CurrentUser current = (CurrentUser) authentication.getPrincipal();
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(queryService.preview(current));
    }

    @PostMapping("/me/deletion-request")
    ResponseEntity<AccountDeletionResponse> requestDeletion(
        @Valid @RequestBody RequestAccountDeletionRequest request,
        Authentication authentication,
        HttpServletRequest http,
        HttpServletResponse response
    ) {
        CurrentUser current = (CurrentUser) authentication.getPrincipal();
        AccountDeletionResponse result = commandService.requestDeletion(current, request, http.getRemoteAddr());
        transport.forget(http, response);
        return ResponseEntity.accepted()
            .cacheControl(CacheControl.noStore())
            .body(result);
    }

    @PostMapping("/account-deletion/cancel")
    ResponseEntity<CancelAccountDeletionResponse> cancelDeletion(
        @Valid @RequestBody CancelAccountDeletionRequest request,
        HttpServletRequest http
    ) {
        CancelAccountDeletionResponse result = commandService.cancelDeletion(request, http.getRemoteAddr());
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(result);
    }
}
