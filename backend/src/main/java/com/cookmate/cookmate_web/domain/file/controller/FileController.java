package com.cookmate.cookmate_web.domain.file.controller;

import com.cookmate.cookmate_web.domain.file.dto.FileDTO;
import com.cookmate.cookmate_web.domain.file.service.FileService;
import com.cookmate.cookmate_web.domain.global.error.CustomException;
import com.cookmate.cookmate_web.domain.global.error.ErrorCode;
import com.cookmate.cookmate_web.domain.users.dto.SessionUser;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.PathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;

/**
 * @file        FileController.java
 * @description 파일 컨트롤러
 * @author      강보람
 * @since       2026-01-24
 * @version     1.0
 *
 * <pre>
 * 수정일           수정자          수정내용
 * -------------------------------------------------------
 * 2026-01-24      강보람          최초 생성
 * 2026-11-23      강보람          세션 기반 파일 업로드 및 공개 범위 적용
 * </pre>
 */
@RestController
@RequestMapping("/files")
@RequiredArgsConstructor
public class FileController {

    private final FileService fileService;

    /**
     * 파일 업로드
     * @param files 파일 목록
     * @param fileGrpId 추가 업로드할 외부 파일 그룹 ID
     * @param request 전체 multipart 요청
     * @param actor 인증된 등록자
     * @return 외부 파일 그룹 ID
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<String> uploadFiles(
            @RequestParam(name = "files", required = false) List<MultipartFile> files,
            @RequestParam(name = "fileGrpId", required = false) String fileGrpId,
            MultipartHttpServletRequest request, @AuthenticationPrincipal SessionUser actor) {
        fileService.validateUploadLimits(request.getMultiFileMap().values().stream()
                .flatMap(Collection::stream).toList());
        if (files == null || files.isEmpty()) throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        return ResponseEntity.ok(fileService.saveFile(files, fileGrpId, actor));
    }

    /**
     * 권한이 확인된 첨부파일 다운로드
     * @param fileId 외부 파일 ID
     * @param actor 현재 조회 회원
     * @return 다운로드 응답
     */
    @GetMapping("/download/{fileId}")
    public ResponseEntity<Resource> downloadFile(@PathVariable String fileId, @AuthenticationPrincipal SessionUser actor) {
        FileDTO.StoredFile file = fileService.readFile(fileId, actor, false);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.originalName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(new PathResource(file.path()));
    }

    /**
     * 권한과 형식이 확인된 이미지 조회
     * @param fileId 외부 파일 ID
     * @param actor 현재 조회 회원
     * @return 이미지 응답
     */
    @GetMapping("/view/{fileId}")
    public ResponseEntity<Resource> viewImage(@PathVariable String fileId, @AuthenticationPrincipal SessionUser actor) {
        FileDTO.StoredFile file = fileService.readFile(fileId, actor, true);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(file.imageType()))
                .body(new PathResource(file.path()));
    }

    /**
     * 개별 파일 논리삭제
     * @param fileId 외부 파일 ID
     * @param actor 인증된 삭제 요청자
     * @return 삭제 응답
     */
    @DeleteMapping("/delete/{fileId}")
    public ResponseEntity<Void> deleteFile(@PathVariable String fileId, @AuthenticationPrincipal SessionUser actor) {
        fileService.deleteFile(fileId, actor);
        return ResponseEntity.ok().build();
    }

    /**
     * 파일 그룹과 소속 파일 논리삭제
     * @param fileGrpId 외부 파일 그룹 ID
     * @param actor 인증된 삭제 요청자
     * @return 삭제 응답
     */
    @DeleteMapping("/delete/group/{fileGrpId}")
    public ResponseEntity<Void> deleteFileGroup(
            @PathVariable String fileGrpId, @AuthenticationPrincipal SessionUser actor) {
        fileService.deleteFileGroup(fileGrpId, actor);
        return ResponseEntity.ok().build();
    }
}
