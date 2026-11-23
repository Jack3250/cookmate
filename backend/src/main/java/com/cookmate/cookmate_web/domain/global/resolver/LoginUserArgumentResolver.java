package com.cookmate.cookmate_web.domain.global.resolver;

import com.cookmate.cookmate_web.domain.global.annotation.LoginUser;
import com.cookmate.cookmate_web.domain.global.error.CustomException;
import com.cookmate.cookmate_web.domain.global.error.ErrorCode;
import com.cookmate.cookmate_web.domain.users.dto.SessionUser;
import org.springframework.core.MethodParameter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * @file        LoginUserArgumentResolver.java
 * @description LoginUser 어노테이션 기반 파라미터 리졸버
 * @author      강보람
 * @since       2026-08-01
 * @version     1.0
 *
 * <pre>
 * 수정일           수정자          수정내용
 * -------------------------------------------------------
 * 2026-08-01      강보람          최초 생성
 * 2026-11-23      강보람          검증된 Spring Security 인증 정보를 사용
 * </pre>
 */
@Component
public class LoginUserArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        // 파라미터에 @LoginUser 어노테이션이 붙어있고, 타입이 String (userKey)인 경우 지원
        boolean isLoginUserAnnotation = parameter.getParameterAnnotation(LoginUser.class) != null;
        boolean isStringClass = String.class.equals(parameter.getParameterType());
        return isLoginUserAnnotation && isStringClass;
    }

    @Override
    public Object resolveArgument(MethodParameter parameter,
                                  ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest,
                                  WebDataBinderFactory binderFactory) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof SessionUser user) {
            return user.getUserKey();
        }
        throw new CustomException(ErrorCode.UNAUTHORIZED_ACCESS);
    }
}
