package com.cookmate.cookmate_web.domain.users.mapper;

import com.cookmate.cookmate_web.domain.users.dto.UserDTO;
import org.apache.ibatis.annotations.Mapper;

/**
 * @file        UserMapper.java
 * @description 사용자 정보 Mapper 정의
 * @author      강보람
 * @since       2026-03-04
 * @version     1.0
 *
 * <pre>
 * 수정일           수정자          수정내용
 * -------------------------------------------------------
 * 2026-03-04      강보람          최초 생성
 * </pre>
 */

@Mapper
public interface UserMapper {

    /*
     * =======================
     * 회원가입/로그인
     * =======================
     */
    /**
     * 회원가입
     * @param request 회원 정보
     */
    void insertUser(UserDTO.RegistRequest request);

    /**
     * 사용자 정보 조회
     * @param loginId 아이디
     * @return 로그인 회원 정보
     */
    UserDTO.UserInfo selectUserInfo(String loginId);

    /**
     * TO-BE 로그인 자격증명 및 회원 상태 조회
     * @param loginId 로그인 아이디
     * @return 로그인 계정 정보
     */
    UserDTO.LoginAccount selectLoginAccount(String loginId);

    /**
     * 외부 회원 키로 정상 회원의 세션 정보를 조회
     * @param userKey 회원 키
     * @return 로그인 응답 및 세션 정보
     */
    UserDTO.UserInfo selectActiveSessionUser(String userKey);

    /*
     * =======================
     * 계정 찾기 (아이디/비밀번호)
     * =======================
     */

    /**
     * 아이디 찾기 (이름, 이메일로 조회)
     * @param request FindIdRequest DTO
     * @return 로그인 아이디 (존재하지 않으면 null)
     */
    String selectLoginIdByNameAndEmail(UserDTO.FindIdRequest request);

    /**
     * 비밀번호 업데이트 (임시 비밀번호 발급용)
     * @param request FindPwRequest DTO (loginId, encPswd)
     * @return 업데이트된 행의 수
     */
    int updateTemporaryPassword(UserDTO.FindPwRequest request);

    /*
     * =======================
     * 헬퍼 메소드
     * =======================
     */
    /**
     * 아이디 중복 체크
     * @param loginId 로그인 아이디
     */
    UserDTO.UserInfo selectLoginId(String loginId);

    /**
     * 이메일 중복 체크
     * @param email 이메일
     */
    UserDTO.UserInfo selectEmail(String email);

    /**
     * 닉네임 중복 체크
     * @param nickname 닉네임
     */
    UserDTO.UserInfo selectNickname(String nickname);
}
