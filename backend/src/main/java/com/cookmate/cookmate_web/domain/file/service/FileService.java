package com.cookmate.cookmate_web.domain.file.service;

import com.cookmate.cookmate_web.domain.common.util.KeygenUtil;
import com.cookmate.cookmate_web.domain.file.dto.FileDTO;
import com.cookmate.cookmate_web.domain.file.mapper.FileMapper;
import com.cookmate.cookmate_web.domain.global.error.CustomException;
import com.cookmate.cookmate_web.domain.global.error.ErrorCode;
import com.cookmate.cookmate_web.domain.users.dto.SessionUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * @file        FileService.java
 * @description 파일 서비스
 * @author      강보람
 * @since       2026-01-22
 * @version     1.0
 *
 * <pre>
 * 수정일           수정자          수정내용
 * -------------------------------------------------------
 * 2026-01-22      강보람          최초 생성
 * 2026-11-23      강보람          TO-BE 첨부, 소유권 및 업로드 롤백 반영
 * </pre>
 */
@Service
@RequiredArgsConstructor
public class FileService {

    private static final int MAX_FILE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_FILES = 10;
    private static final long MAX_TOTAL_BYTES = 20L * 1024 * 1024;
    private static final DateTimeFormatter FOLDER_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final FileMapper fileMapper;
    private final FileStorage storage;

    /**
     * 요청에 포함된 파일 수와 개별·합산 크기를 검사
     * @param files 요청 전체의 파일 파트
     */
    public void validateUploadLimits(List<MultipartFile> files) {
        if (files == null) return;
        if (files.size() > MAX_FILES) throw new CustomException(ErrorCode.FILE_UPLOAD_LIMIT);

        long total = 0;
        for (MultipartFile file : files) {
            long size = file.getSize();
            if (size < 0 || size > MAX_TOTAL_BYTES - total) {
                throw new CustomException(ErrorCode.FILE_UPLOAD_LIMIT);
            }
            total += size;
        }
        if (files.stream().anyMatch(file -> file.getSize() > MAX_FILE_BYTES)) {
            throw new CustomException(ErrorCode.FILE_UPLOAD_LIMIT);
        }
    }

    /**
     * 세션 회원의 새 파일 그룹을 만들거나 소유한 그룹에 추가
     * @param files 업로드 파일
     * @param fileGrpId 외부 파일 그룹 ID
     * @param actor 인증된 등록자
     * @return 외부 파일 그룹 ID
     */
    @Transactional
    public String saveFile(List<MultipartFile> files, String fileGrpId, SessionUser actor) {
        requireActor(actor);
        if (files == null || files.isEmpty()) return fileGrpId;
        validateUploadLimits(files);

        FileDTO.FileGroupInfo group;
        if (fileGrpId == null) {
            group = createGroup(actor.getUserSn());
        } else {
            group = lockGroup(fileGrpId);
            requireGroupUploader(group, actor);
        }

        requireMutableGroup(group.getFileGrpSn());
        appendFiles(group, files, actor.getUserSn());
        return group.getFileGrpId();
    }

    /**
     * 기존 레시피 호출에서 전달한 사용자 키를 현재 인증 세션과 대조한 뒤 파일 저장
     * @param files 업로드 파일
     * @param fileGrpId 외부 파일 그룹 ID
     * @param userKey 호출자의 세션 사용자 키
     * @return 외부 파일 그룹 ID
     */
    @Transactional
    public String saveFile(List<MultipartFile> files, String fileGrpId, String userKey) {
        if (files == null || files.isEmpty()) return fileGrpId;
        return saveFile(files, fileGrpId, currentActor(userKey));
    }

    /**
     * 첨부 접근 권한과 저장 경로를 확인하고 전송에 사용할 파일 반환
     * @param fileId 외부 파일 ID
     * @param actor 현재 조회 회원. 익명 조회에서는 null
     * @param image 인라인 이미지 조회 여부
     * @return 안전한 저장 경로, 원본 이름 및 이미지 MIME
     */
    @Transactional(readOnly = true)
    public FileDTO.StoredFile readFile(String fileId, SessionUser actor, boolean image) {
        FileDTO.FileDetailInfo detail = activeFile(fileId);
        Long userSn = actor == null ? null : actor.getUserSn();
        FileDTO.FileAccess access = fileMapper.selectFileAccess(detail.getFileGrpSn(), userSn);
        boolean uploader = userSn != null && (userSn.equals(detail.getRgtrSn())
                || userSn.equals(detail.getGroupRgtrSn()));
        if (!mayRead(access, uploader)) {
            throw new CustomException(ErrorCode.FILE_NOT_FOUND);
        }

        try {
            Path path = storage.read(detail.getFilePath(), detail.getFileSaveNm());
            String imageType = null;
            if (image) {
                try (InputStream input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                    imageType = storage.verifyImage(input, detail.getFileExt());
                }
            }
            return new FileDTO.StoredFile(path, storage.originalName(detail.getFileOrgNm()), imageType);
        } catch (IOException e) {
            throw new CustomException(ErrorCode.FILE_NOT_FOUND);
        }
    }

    /**
     * 업로더·콘텐츠 소유자·관리자가 활성 파일을 논리삭제
     * @param fileId 외부 파일 ID
     * @param actor 인증된 삭제 요청자
     */
    @Transactional
    public void deleteFile(String fileId, SessionUser actor) {
        requireActor(actor);
        FileDTO.FileDetailInfo detail = activeFile(fileId);
        lockGroup(detail.getFileGrpId());
        requireMutableGroup(detail.getFileGrpSn());
        deleteInGroup(fileId, detail.getFileGrpSn(), actor);
    }

    /**
     * 그룹과 활성 소속 파일을 논리삭제
     * @param fileGrpId 외부 파일 그룹 ID
     * @param actor 인증된 삭제 요청자
     */
    @Transactional
    public void deleteFileGroup(String fileGrpId, SessionUser actor) {
        requireActor(actor);
        FileDTO.FileGroupInfo group = lockGroup(fileGrpId);
        requireMutableGroup(group.getFileGrpSn());
        requireDeleteAccess(group.getRgtrSn(), group.getFileGrpSn(), actor);
        fileMapper.deleteAllFileDetail(group.getFileGrpSn());
        fileMapper.deleteFileGroup(group.getFileGrpSn());
    }

    /**
     * 기존 레시피 첨부 호출에서 지정 그룹의 파일만 변경
     * @param fileGrpId 외부 파일 그룹 ID
     * @param newFiles 추가 파일
     * @param deleteFiles 그룹에서 제거할 파일 ID
     * @param userKey 호출자의 세션 사용자 키
     */
    @Transactional
    public void updateFiles(String fileGrpId, List<MultipartFile> newFiles, List<String> deleteFiles, String userKey) {
        boolean adding = newFiles != null && !newFiles.isEmpty();
        if (!adding && (deleteFiles == null || deleteFiles.isEmpty())) return;

        SessionUser actor = currentActor(userKey);
        FileDTO.FileGroupInfo group = lockGroup(fileGrpId);
        requireMutableGroup(group.getFileGrpSn());
        if (adding) {
            requireGroupUploader(group, actor);
            validateUploadLimits(newFiles);
        }
        if (deleteFiles != null) {
            for (String id : deleteFiles.stream().distinct().toList()) {
                deleteInGroup(id, group.getFileGrpSn(), actor);
            }
        }
        if (adding) appendFiles(group, newFiles, actor.getUserSn());
    }

    /**
     * 현재 회원이 볼 수 있는 활성 그룹의 이미지 URL을 정렬해 반환
     * @param fileGrpId 외부 파일 그룹 ID
     * @param userSn 세션 회원 일련번호. 익명은 null
     * @return 파일 조회 URL 목록
     */
    public List<String> getFileUrls(String fileGrpId, Long userSn) {
        if (fileGrpId == null || fileGrpId.isEmpty()) return List.of();
        FileDTO.FileGroupInfo group = fileMapper.selectFileGroup(fileGrpId);
        if (group == null) return List.of();

        FileDTO.FileAccess access = fileMapper.selectFileAccess(group.getFileGrpSn(), userSn);
        boolean uploader = userSn != null && userSn.equals(group.getRgtrSn());
        if (!mayRead(access, uploader)) return List.of();
        return fileMapper.selectFileIds(group.getFileGrpSn()).stream().map(id -> "/files/view/" + id).toList();
    }

    /**
     * 첨부 구성이 바뀌면 현재 그룹은 보존하고 독립된 그룹으로 교체한다.
     * 새 그룹의 등록과 파일 복제는 호출한 레시피 트랜잭션에 참여한다.
     */
    @Transactional
    public Long reviseRecipeAttachment(Long currentSn, String requestedId, boolean specified,
                                        List<MultipartFile> uploads, List<String> deleteIds, SessionUser actor) {
        requireActor(actor);
        List<MultipartFile> files = uploads == null ? List.of() : uploads;
        List<String> removals = deleteIds == null ? List.of() : deleteIds;
        if (removals.stream().anyMatch(id -> id == null || id.isBlank())) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        FileDTO.FileGroupInfo current = findAndLockRecipeAttachment(currentSn);
        if (specified && requestedId == null && files.isEmpty() && removals.isEmpty()) return null;
        String sourceId = requestedId != null ? requestedId
                : (!specified || !removals.isEmpty()) && current != null ? current.getFileGrpId() : null;
        if (sourceId == null) {
            if (!removals.isEmpty()) throw new CustomException(ErrorCode.FILE_ACCESS_DENIED);
            if (files.isEmpty()) return null;
            FileDTO.FileGroupInfo target = createGroup(actor.getUserSn());
            appendFiles(target, files, actor.getUserSn());
            return target.getFileGrpSn();
        }

        FileDTO.FileGroupInfo source = lockGroup(sourceId);
        requireGroupUploader(source, actor);
        boolean sameGroup = source.getFileGrpSn().equals(currentSn);
        if (!sameGroup && fileMapper.selectFileAccess(source.getFileGrpSn(), actor.getUserSn()).isLinked()) {
            throw new CustomException(ErrorCode.FILE_ACCESS_DENIED);
        }
        List<FileDTO.FileDetailInfo> existing = fileMapper.selectActiveDetails(source.getFileGrpSn());
        var activeIds = new HashSet<>(existing.stream().map(FileDTO.FileDetailInfo::getFileId).toList());
        if (!activeIds.containsAll(removals)) throw new CustomException(ErrorCode.FILE_ACCESS_DENIED);
        if (files.isEmpty() && removals.isEmpty() && sameGroup) {
            return existing.isEmpty() ? null : currentSn;
        }

        var omitted = new HashSet<>(removals);
        List<FileDTO.FileDetailInfo> retained = existing.stream()
                .filter(detail -> !omitted.contains(detail.getFileId())).toList();
        if (files.isEmpty() && retained.isEmpty()) return null;
        FileDTO.FileGroupInfo target = createGroup(actor.getUserSn());

        List<Path> pending = trackNewFiles();
        int sort = 0;
        for (FileDTO.FileDetailInfo detail : retained) {
            try (InputStream input = Files.newInputStream(storage.read(source.getFilePath(), detail.getFileSaveNm()), NOFOLLOW_LINKS)) {
                byte[] bytes = input.readNBytes(MAX_FILE_BYTES + 1);
                if (bytes.length > MAX_FILE_BYTES) throw new CustomException(ErrorCode.FILE_SAVE_ERROR);
                storage.verifyImage(new ByteArrayInputStream(bytes), detail.getFileExt());
                storeDetail(target, detail.getFileOrgNm(), detail.getFileExt(), bytes, ++sort, actor.getUserSn(), pending);
            } catch (IOException e) {
                throw new CustomException(ErrorCode.FILE_SAVE_ERROR);
            }
        }
        appendFiles(target, files, actor.getUserSn());
        return target.getFileGrpSn();
    }

    public void lockRecipeAttachment(Long fileGrpSn) {
        findAndLockRecipeAttachment(fileGrpSn);
    }

    private FileDTO.FileGroupInfo findAndLockRecipeAttachment(Long fileGrpSn) {
        FileDTO.FileGroupInfo group = fileGrpSn == null ? null : fileMapper.selectFileGroupBySn(fileGrpSn);
        if (group != null) fileMapper.lockFileGroup(group.getFileGrpId());
        return group;
    }

    private FileDTO.FileGroupInfo createGroup(Long userSn) {
        FileDTO.FileGroupInfo group = new FileDTO.FileGroupInfo();
        group.setFileGrpId(KeygenUtil.generateKey());
        group.setFilePath(LocalDate.now().format(FOLDER_FORMAT));
        group.setRgtrSn(userSn);
        fileMapper.insertFileGroup(group);
        return group;
    }

    private void requireMutableGroup(Long groupSn) {
        if (fileMapper.hasFileHistory(groupSn)) throw new CustomException(ErrorCode.FILE_ACCESS_DENIED);
    }

    private boolean mayRead(FileDTO.FileAccess access, boolean uploader) {
        // 공유 그룹에서는 모든 연결의 열람 범위를 만족해야 한다.
        return access.isLinked() ? access.isReadable() : uploader;
    }

    private void appendFiles(FileDTO.FileGroupInfo group, List<MultipartFile> files, Long userSn) {
        List<Path> pendingFiles = trackNewFiles();

        int sortSeq = fileMapper.selectLastSortSeq(group.getFileGrpSn());
        long total = 0;
        for (MultipartFile file : files) {
            String name = storage.originalName(file.getOriginalFilename());
            String extension = storage.extension(name);
            try (InputStream input = file.getInputStream()) {
                byte[] bytes = input.readNBytes(MAX_FILE_BYTES + 1);
                total += bytes.length;
                if (bytes.length > MAX_FILE_BYTES || total > MAX_TOTAL_BYTES) {
                    throw new CustomException(ErrorCode.FILE_UPLOAD_LIMIT);
                }
                storage.verifyImage(new ByteArrayInputStream(bytes), extension);
                storeDetail(group, name, extension, bytes, ++sortSeq, userSn, pendingFiles);
            } catch (IOException e) {
                throw new CustomException(ErrorCode.FILE_SAVE_ERROR);
            }
        }
    }

    private List<Path> trackNewFiles() {
        List<Path> pendingFiles = new ArrayList<>();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) storage.rollback(pendingFiles);
            }
        });
        return pendingFiles;
    }

    private void storeDetail(FileDTO.FileGroupInfo group, String name, String extension, byte[] bytes,
                             int sortSeq, Long userSn, List<Path> pendingFiles) throws IOException {
        Path saved = storage.write(group.getFilePath(), extension, bytes, pendingFiles);
        FileDTO.FileDetailInfo detail = new FileDTO.FileDetailInfo();
        detail.setFileGrpSn(group.getFileGrpSn());
        detail.setFileId(KeygenUtil.generateKey());
        detail.setFileOrgNm(name);
        detail.setFileSaveNm(saved.getFileName().toString());
        detail.setFileExt(extension);
        detail.setFileSize((long) bytes.length);
        detail.setFileSortSeq(sortSeq);
        detail.setRgtrSn(userSn);
        fileMapper.insertFileDetail(detail);
    }

    private FileDTO.FileDetailInfo activeFile(String fileId) {
        FileDTO.FileDetailInfo detail = fileMapper.selectFileDetail(fileId);
        if (detail == null) throw new CustomException(ErrorCode.FILE_NOT_FOUND);
        return detail;
    }

    private FileDTO.FileGroupInfo lockGroup(String fileGrpId) {
        FileDTO.FileGroupInfo group = fileMapper.lockFileGroup(fileGrpId);
        if (group == null) throw new CustomException(ErrorCode.FILE_NOT_FOUND);
        return group;
    }

    private void deleteInGroup(String fileId, Long fileGrpSn, SessionUser actor) {
        FileDTO.FileDetailInfo detail = activeFile(fileId);
        if (!fileGrpSn.equals(detail.getFileGrpSn())) throw new CustomException(ErrorCode.FILE_ACCESS_DENIED);
        requireDeleteAccess(detail.getRgtrSn(), fileGrpSn, actor);
        if (fileMapper.deleteFileDetail(fileId, fileGrpSn) == 0) {
            throw new CustomException(ErrorCode.FILE_NOT_FOUND);
        }
    }

    private void requireDeleteAccess(Long uploaderSn, Long fileGrpSn, SessionUser actor) {
        if ("02".equals(actor.getUserRoleCd()) || actor.getUserSn().equals(uploaderSn)) return;
        if (!fileMapper.selectFileAccess(fileGrpSn, actor.getUserSn()).isContentOwner()) {
            throw new CustomException(ErrorCode.FILE_ACCESS_DENIED);
        }
    }

    private void requireGroupUploader(FileDTO.FileGroupInfo group, SessionUser actor) {
        if (!actor.getUserSn().equals(group.getRgtrSn())) throw new CustomException(ErrorCode.FILE_ACCESS_DENIED);
    }

    private void requireActor(SessionUser actor) {
        if (actor == null || actor.getUserSn() == null) {
            throw new CustomException(ErrorCode.UNAUTHORIZED_ACCESS);
        }
    }

    private SessionUser currentActor(String userKey) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof SessionUser actor
                && Objects.equals(actor.getUserKey(), userKey)) {
            requireActor(actor);
            return actor;
        }
        throw new CustomException(ErrorCode.UNAUTHORIZED_ACCESS);
    }
}
