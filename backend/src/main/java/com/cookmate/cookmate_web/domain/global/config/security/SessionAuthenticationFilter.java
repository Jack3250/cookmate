package com.cookmate.cookmate_web.domain.global.config.security;

import com.cookmate.cookmate_web.domain.users.dto.SessionUser;
import com.cookmate.cookmate_web.domain.users.dto.UserDTO;
import com.cookmate.cookmate_web.domain.users.service.UserService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * @file        SessionAuthenticationFilter.java
 * @description 세션 계정의 현재 상태와 권한을 확인
 * @author      강보람
 * @since       2026-11-23
 * @version     1.0
 */
@RequiredArgsConstructor
class SessionAuthenticationFilter extends OncePerRequestFilter {

    private final UserService userService;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = request.getSession(false);

        if (authentication != null && authentication.getPrincipal() instanceof SessionUser principal) {
            UserDTO.UserInfo user = userService.findActiveSessionUser(principal.getUserKey());
            if (user == null || !principal.getUserSn().equals(user.getUserSn())) {
                invalidateSession(session);
            } else {
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(userService.sessionAuthentication(user));
                SecurityContextHolder.setContext(context);
            }
        } else if (session != null && session.getAttribute("USER_SESSION") != null) {
            // TO-BE 전환 전에 발급된 세션은 재인증한다.
            invalidateSession(session);
        }

        chain.doFilter(request, response);
    }

    private void invalidateSession(HttpSession session) {
        SecurityContextHolder.clearContext();
        if (session != null) {
            session.invalidate();
        }
    }
}
