package com.cookmate.cookmate_web.domain.global.error;

import com.cookmate.cookmate_web.domain.global.config.DatabaseMessageSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * @file        GlobalExceptionHandler.java
 * @description 전역 예외 처리기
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

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

    private static final String UPLOAD_LIMIT_MESSAGE =
            "파일은 개당 최대 2MiB, 요청당 최대 10개와 합계 20MiB까지 첨부할 수 있습니다. 전체 요청은 25MiB까지 허용됩니다.";

    private final DatabaseMessageSource databaseMessageSource;

    /**
     * Valid 어노테이션 유효성 검증 실패 시 호출됨
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    protected ResponseEntity<ErrorResponse> handleMethodArgumentNotValidException(MethodArgumentNotValidException e) {
        BindingResult bindingResult = e.getBindingResult();
        List<ErrorResponse.FieldError> fieldErrors = bindingResult.getFieldErrors().stream()
                .map(error -> new ErrorResponse.FieldError(
                        error.getField(),
                        error.getDefaultMessage() // Bean Validation에 선언된 메시지 코드를 그대로 전달
                ))
                .collect(Collectors.collectingAndThen(Collectors.toList(), List::copyOf));

        log.debug("validation failed: {}", fieldErrors.stream()
                .map(error -> "field=" + error.getField() + ", code=" + error.getCode())
                .collect(Collectors.joining("; ")));

        ErrorResponse response = ErrorResponse.of("입력값이 올바르지 않습니다.", HttpStatus.BAD_REQUEST.value(), fieldErrors);
        return new ResponseEntity<>(response, HttpStatus.BAD_REQUEST);
    }

    /**
     * 비즈니스 로직 중 발생하는 CustomException 처리
     */
    @ExceptionHandler(CustomException.class)
    protected ResponseEntity<ErrorResponse> handleCustomException(CustomException e, Locale locale) {
        ErrorCode errorCode = e.getErrorCode();
        if (errorCode == ErrorCode.FILE_UPLOAD_LIMIT) return uploadLimitResponse();
        if (errorCode != ErrorCode.FILE_ACCESS_DENIED && errorCode != ErrorCode.FILE_INVALID_TYPE) {
            log.error("handleCustomException : ", e);
        }

        // DB에서 메시지 조회 (전달받은 args를 함께 넘김)
        String message = databaseMessageSource.getMessage(
                errorCode.getMessageKey(),
                e.getArgs(),
                switch (errorCode) {
                    case FILE_ACCESS_DENIED -> "파일을 변경할 권한이 없습니다.";
                    case FILE_INVALID_TYPE -> "JPG, JPEG, PNG, GIF 형식의 올바른 이미지 파일을 사용해 주세요.";
                    default -> "정의되지 않은 메시지입니다.";
                },
                locale
        );

        // 응답 생성
        ErrorResponse response = ErrorResponse.of(message, errorCode.getStatus());
        return new ResponseEntity<>(response, HttpStatus.valueOf(errorCode.getStatus()));
    }

    /**
     * multipart 파싱에서 용량을 초과한 요청에 공통 파일 오류 응답 반환
     * @return HTTP 413과 업로드 제한 안내
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    protected ResponseEntity<ErrorResponse> handleMultipartSize() {
        return uploadLimitResponse();
    }

    private ResponseEntity<ErrorResponse> uploadLimitResponse() {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(
                ErrorResponse.of(UPLOAD_LIMIT_MESSAGE, HttpStatus.PAYLOAD_TOO_LARGE.value()));
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ResponseEntity<ErrorResponse> handleNotFoundError(NoHandlerFoundException e) {
        log.error("handleNotFoundError : ", e);
        ErrorResponse response = ErrorResponse.of("존재하지 않는 페이지 입니다.", HttpStatus.NOT_FOUND.value());
        return new ResponseEntity<>(response, HttpStatus.NOT_FOUND);
    }

    /**
     * 그 외 예상치 못한 모든 예외 처리
     */
    @ExceptionHandler(Exception.class)
    protected ResponseEntity<ErrorResponse> handleException(Exception e) {
        log.error("handleException : ", e);
        ErrorResponse response = ErrorResponse.of("서버 내부 오류가 발생했습니다.", HttpStatus.INTERNAL_SERVER_ERROR.value());
        return new ResponseEntity<>(response, HttpStatus.INTERNAL_SERVER_ERROR);
    }
}
