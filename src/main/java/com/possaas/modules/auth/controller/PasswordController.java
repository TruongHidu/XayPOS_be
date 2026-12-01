package com.possaas.modules.auth.controller;

import com.possaas.common.security.CurrentUser;
import com.possaas.modules.auth.dto.ChangePasswordRequest;
import com.possaas.modules.auth.service.password.PasswordChangeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Self-service password change endpoint shared by mobile (JSON tokens) and web (HttpOnly cookie) clients. */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class PasswordController {
    private final PasswordChangeService passwordChangeService;
    private final AuthTokenTransport transport;

    @PostMapping("/me/change-password")
    ResponseEntity<Void> changePassword(
        @Valid @RequestBody ChangePasswordRequest request,
        Authentication authentication,
        HttpServletRequest http,
        HttpServletResponse response
    ) {
        CurrentUser current = (CurrentUser) authentication.getPrincipal();
        passwordChangeService.changePassword(current, request, http.getRemoteAddr());
        transport.forget(http, response);
        return ResponseEntity.noContent()
            .cacheControl(CacheControl.noStore())
            .build();
    }
}
