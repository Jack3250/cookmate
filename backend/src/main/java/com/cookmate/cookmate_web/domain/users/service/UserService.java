package com.cookmate.cookmate_web.domain.users.service;

import com.cookmate.cookmate_web.domain.common.util.KeygenUtil;
import com.cookmate.cookmate_web.domain.global.error.CustomException;
import com.cookmate.cookmate_web.domain.global.error.ErrorCode;
import com.cookmate.cookmate_web.domain.users.dto.SessionUser;
import com.cookmate.cookmate_web.domain.users.dto.UserDTO;
import com.cookmate.cookmate_web.domain.users.mapper.UserMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import com.cookmate.cookmate_web.domain.file.service.FileService;
import java.util.Collections;
import java.util.UUID;

/**
 * @file        UserService.java
 * @description 사용자 정보 서비스 정의
 * @author      강보람
 * @since       2026-01-17
 * @version     1.0
 *
 * <pre>
 * 수정일           수정자          수정내용
 * -------------------------------------------------------
 * 2026-01-17      강보람          최초 생성
 * </pre>
 */
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final FileService fileService;

    /*
     * =======================
     * 회원가입/로그인
     * =======================
     */
    /**
     * 회원가입
     * @param request 회원 정보
     */
    @Transactional
    public void insertUser(UserDTO.RegistRequest request, MultipartFile profileImage) {

        // 아이디 중복 체크
        validateDuplicateLoginId(request.getLoginId());

        // 이메일 중복 체크
        validateDuplicateEmail(request.getEmail());

        // 고유 키 생성 및 비밀번호 암호화 준비
        String userKey = KeygenUtil.generateKey();
        String encPswd = passwordEncoder.encode(request.getPswd());

        request.setUserKey(userKey);
        request.setEncPswd(encPswd);

        // 프로필 이미지 저장 처리
        if (profileImage != null && !profileImage.isEmpty()) {
            String fileGrpId = fileService.saveFile(Collections.singletonList(profileImage), null, userKey);
            request.setFileGrpId(fileGrpId);
        }

        // DB 저장
        userMapper.insertUser(request);
    }

    /**
     * Spring Security의 BCrypt 검증에 사용할 계정 조회
     * @param loginId 로그인 아이디
     * @return 내부 회원 키와 검증용 해시를 담은 계정
     */
    public UserDetails loadLoginAccount(String loginId) {
        UserDTO.LoginAccount account = userMapper.selectLoginAccount(loginId);
        if (account == null) {
            throw new UsernameNotFoundException("Login failed");
        }

        boolean active = "01".equals(account.getUserStatusCd()) && "N".equals(account.getDelYn())
                && ("01".equals(account.getUserRoleCd()) || "02".equals(account.getUserRoleCd()));

        return User.withUsername(account.getUserKey())
                .password(account.getPswd())
                .roles("02".equals(account.getUserRoleCd()) ? "ADMIN" : "USER")
                .disabled(!active)
                .build();
    }

    /**
     * 세션에 연결할 정상 회원 조회
     * @param userKey 회원 키
     * @return 현재 유효한 회원 정보
     */
    public UserDTO.UserInfo findActiveSessionUser(String userKey) {
        return userMapper.selectActiveSessionUser(userKey);
    }

    /**
     * 자격증명을 제거한 세션 인증 객체 생성
     * @param user 서버에서 조회한 정상 회원
     * @return 세션 인증 객체
     */
    public UsernamePasswordAuthenticationToken sessionAuthentication(UserDTO.UserInfo user) {
        String role = "02".equals(user.getUserRoleCd()) ? "ROLE_ADMIN" : "ROLE_USER";
        return UsernamePasswordAuthenticationToken.authenticated(
                new SessionUser(user), null, AuthorityUtils.createAuthorityList(role));
    }

    /*
     * =======================
     * 계정 찾기 (아이디/비밀번호)
     * =======================
     */
    /**
     * 아이디 찾기
     * @param request 이름, 이메일
     * @return 마스킹 처리된 아이디
     */
    public String findLoginId(UserDTO.FindIdRequest request) {
        String loginId = userMapper.selectLoginIdByNameAndEmail(request);
        if (loginId == null) {
            throw new CustomException(ErrorCode.USER_NOT_FOUND);
        }
        
        // 아이디 마스킹 처리 (예: abcdef -> abc***)
        if (loginId.length() <= 3) {
            return loginId.substring(0, 1) + "***";
        }
        return loginId.substring(0, 3) + "*".repeat(loginId.length() - 3);
    }

    /**
     * 비밀번호 찾기 (임시 비밀번호 발급)
     * @param request 아이디, 이메일
     * @return 발급된 임시 비밀번호 (평문)
     */
    @Transactional
    public String resetPassword(UserDTO.FindPwRequest request) {
        // 해당 유저가 존재하는지 검증
        UserDTO.UserInfo user = userMapper.selectUserInfo(request.getLoginId());
        if (user == null || !user.getEmail().equals(request.getEmail())) {
            throw new CustomException(ErrorCode.USER_NOT_FOUND);
        }

        // 임시 비밀번호 생성 (8자리 무작위 영문+숫자)
        String tempPassword = UUID.randomUUID().toString().replace("-", "").substring(0, 8) + "!";
        
        // 암호화 후 DB 업데이트
        String encPswd = passwordEncoder.encode(tempPassword);
        request.setEncPswd(encPswd);
        
        userMapper.updateTemporaryPassword(request);

        return tempPassword;
    }

    /*
     * =======================
     * 헬퍼 메소드
     * =======================
     */
    /**
     * 아이디 중복 체크
     * @param loginId 로그인 아이디
     */
    public void validateDuplicateLoginId(String loginId) {
        if (userMapper.selectLoginId(loginId) != null) {
            throw new CustomException(ErrorCode.DUPLICATE_VALUE, new Object[]{"아이디"});
        }
    }

    /**
     * 이메일 중복 체크
     * @param email 이메일
     */
    public void validateDuplicateEmail(String email) {
        if (userMapper.selectEmail(email) != null) {
            throw new CustomException(ErrorCode.DUPLICATE_VALUE, new Object[]{"이메일"});
        }
    }

    /**
     * 이메일 중복 여부 확인 (API용)
     * @param email 이메일
     * @return 사용 가능 여부 (true: 가능, false: 중복)
     */
    public boolean checkEmail(String email) {
        return userMapper.selectEmail(email) == null;
    }

    /**
     * 아이디 중복 여부 확인 (API용)
     * @param loginId 아이디
     * @return 사용 가능 여부 (true: 가능, false: 중복)
     */
    public boolean checkLoginId(String loginId) {
        return userMapper.selectLoginId(loginId) == null;
    }

    /**
     * 닉네임 중복 여부 확인 (API용)
     * @param nickname 닉네임
     * @return 사용 가능 여부 (true: 가능, false: 중복)
     */
    public boolean checkNickname(String nickname) {
        return userMapper.selectNickname(nickname) == null;
    }
}
