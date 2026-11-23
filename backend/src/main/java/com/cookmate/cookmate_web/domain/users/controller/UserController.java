package com.cookmate.cookmate_web.domain.users.controller;

import com.cookmate.cookmate_web.domain.global.error.ErrorResponse;
import com.cookmate.cookmate_web.domain.users.dto.SessionUser;
import com.cookmate.cookmate_web.domain.users.dto.UserDTO;
import com.cookmate.cookmate_web.domain.users.service.UserService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;

/**
 * @file        UserController.java
 * @description 사용자 정보 컨트롤러 정의
 * @author      강보람
 * @since       2026-01-17
 * @version     1.0
 *
 * <pre>
 * 수정일           수정자          수정내용
 * -------------------------------------------------------
 * 2026-01-17      강보람          최초 생성
 * 2026-11-23      강보람          로그인과 세션 복구를 Spring Security에 연계
 * </pre>
 */

@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private static final int REMEMBER_ME_SECONDS = (int) Duration.ofDays(30).toSeconds();

    private final UserService userService;
    private final AuthenticationManager authenticationManager;
    private final SessionAuthenticationStrategy loginSessionStrategy;
    private final SecurityContextRepository securityContexts;
    private final ServerProperties serverProperties;

    /*
     * =======================
     * 회원가입/로그인
     * =======================
     */
    /**
     * 회원가입
     * @param request 회원 정보
     * @return ok 응답상태
     */
    @PostMapping(value = "/regist", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> regist(
            @Valid @RequestPart("data") UserDTO.RegistRequest request,
            @RequestPart(value = "profileImage", required = false) MultipartFile profileImage
    ) {
        userService.insertUser(request, profileImage);
        return ResponseEntity.ok().build();
    }

    /**
     * 아이디 중복 확인
     * @param loginId 확인할 아이디
     * @return 사용 가능 여부 (true: 사용 가능)
     */
    @GetMapping("/check-id")
    public ResponseEntity<Boolean> checkId(@RequestParam String loginId) {
        return ResponseEntity.ok(userService.checkLoginId(loginId));
    }

    /**
     * 닉네임 중복 확인
     * @param nickname 확인할 닉네임
     * @return 사용 가능 여부 (true: 사용 가능)
     */
    @GetMapping("/check-nickname")
    public ResponseEntity<Boolean> checkNickname(@RequestParam String nickname) {
        return ResponseEntity.ok(userService.checkNickname(nickname));
    }

    /**
     * 이메일 중복 확인
     * @param email 확인할 이메일
     * @return 사용 가능 여부 (true: 사용 가능)
     */
    @GetMapping("/check-email")
    public ResponseEntity<Boolean> checkEmail(@RequestParam String email) {
        return ResponseEntity.ok(userService.checkEmail(email));
    }

    /**
     * 로그인 후 자격증명을 제외한 회원 정보를 세션에 저장
     * @param loginRequest 아이디, 비밀번호 및 유지 여부
     * @param request 현재 요청
     * @param response 세션 쿠키를 설정할 응답
     * @return 로그인 회원 정보
     */
    @PostMapping("/login")
    public ResponseEntity<UserDTO.UserInfo> login(
            @Valid @RequestBody UserDTO.LoginRequest loginRequest,
            HttpServletRequest request,
            HttpServletResponse response) {
        Authentication verified = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(loginRequest.getLoginId(), loginRequest.getPswd()));
        UserDTO.UserInfo user = userService.findActiveSessionUser(verified.getName());
        if (user == null) {
            throw new BadCredentialsException("Login failed");
        }

        Authentication sessionAuthentication = userService.sessionAuthentication(user);
        loginSessionStrategy.onAuthentication(sessionAuthentication, request, response);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(sessionAuthentication);
        SecurityContextHolder.setContext(context);
        securityContexts.saveContext(context, request, response);

        Duration timeout = serverProperties.getServlet().getSession().getTimeout();
        request.getSession().setMaxInactiveInterval(Math.toIntExact(timeout.toSeconds()));
        if (loginRequest.isKeepLoggedIn() && "01".equals(user.getUserRoleCd())) {
            extendMemberSession(request, response);
        }

        return ResponseEntity.ok(user);
    }

    private void extendMemberSession(HttpServletRequest request, HttpServletResponse response) {
        request.getSession().setMaxInactiveInterval(REMEMBER_ME_SECONDS);
        Cookie cookie = new Cookie("JSESSIONID", request.getSession().getId());
        cookie.setPath("/");
        cookie.setHttpOnly(true);
        cookie.setSecure(request.isSecure() || request.getServletContext().getSessionCookieConfig().isSecure());
        cookie.setMaxAge(REMEMBER_ME_SECONDS);
        response.addCookie(cookie);
    }

    /**
     * 새로고침 시 서버에서 재확인한 로그인 정보를 반환
     * @param user 검증된 세션 회원
     * @return 로그인 회원 정보
     */
    @GetMapping("/me")
    public SessionUser getMe(@AuthenticationPrincipal SessionUser user) {
        return user;
    }

    /**
     * 쓰기 요청에 사용할 세션 CSRF 토큰 반환
     * @param token 현재 요청의 CSRF 토큰
     * @return 토큰과 요청 헤더 정보
     */
    @GetMapping("/csrf")
    public CsrfToken csrf(CsrfToken token) {
        return token;
    }

    @ExceptionHandler({BadCredentialsException.class, AccountStatusException.class})
    public ResponseEntity<ErrorResponse> handleLoginFailure() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
                ErrorResponse.of("아이디 또는 비밀번호가 올바르지 않습니다.", HttpStatus.UNAUTHORIZED.value()));
    }

    /*
     * =======================
     * 계정 찾기
     * =======================
     */
    /**
     * 아이디 찾기
     */
    @PostMapping("/find-id")
    public ResponseEntity<String> findId(@Valid @RequestBody UserDTO.FindIdRequest request) {
        String maskedId = userService.findLoginId(request);
        return ResponseEntity.ok(maskedId);
    }

    /**
     * 비밀번호 찾기 (임시 발급)
     */
    @PostMapping("/find-pw")
    public ResponseEntity<String> findPw(@Valid @RequestBody UserDTO.FindPwRequest request) {
        String tempPw = userService.resetPassword(request);
        return ResponseEntity.ok(tempPw);
    }
}
