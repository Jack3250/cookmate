package com.cookmate.cookmate_web.domain.file.service;

import com.cookmate.cookmate_web.domain.file.dto.FileDTO;
import com.cookmate.cookmate_web.domain.file.mapper.FileMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.LocalDateTime;

/**
 * @file        FileCleanupService.java
 * @description 파일별 물리 정리 및 보존 참조 재검사
 * @author      강보람
 * @since       2026-11-28
 * @version     1.0
 */
@Service
public class FileCleanupService {
    private final FileMapper fileMapper;
    private final FileStorage storage;
    private final String cleanupRoot;
    private final String database;
    private final String schema;
    private final String role;

    public FileCleanupService(FileMapper fileMapper, FileStorage storage,
                              @Value("${file.cleanup.storage-dir:}") String cleanupRoot,
                              @Value("${file.cleanup.database:cookmate}") String database,
                              @Value("${file.cleanup.schema:cookmate_tobe}") String schema,
                              @Value("${file.cleanup.role:cookmate_tobe_dev}") String role) {
        this.fileMapper = fileMapper;
        this.storage = storage;
        this.cleanupRoot = cleanupRoot;
        this.database = database;
        this.schema = schema;
        this.role = role;
    }

    /** 잘못된 저장소 설정에서는 후보 조회에 앞서 정리를 중단한다. */
    public void verifyStorage() throws IOException {
        verifyDatabase();
        storage.verifyCleanupRoot(cleanupRoot);
    }

    private void verifyDatabase() {
        if (!fileMapper.isCleanupDatabase(database, schema, role)) {
            throw new IllegalStateException("Unexpected database connection for file cleanup");
        }
    }

    /**
     * 그룹과 상세를 순서대로 잠근 뒤 새 DB 스냅샷으로 참조를 재확인한다.
     * @param candidate 후보 조회에서 반환한 파일 및 그룹 일련번호
     * @param cutoff 이번 실행에서 고정한 논리삭제 시각 경계
     * @return 파일 부재 또는 삭제 성공을 확인하고 상세를 정리했으면 true
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED,
            rollbackFor = IOException.class)
    public boolean deleteExpiredFile(FileDTO.CleanupCandidate candidate, LocalDateTime cutoff) throws IOException {
        verifyDatabase();
        Long groupSn = candidate.fileGrpSn();
        FileDTO.FileGroupInfo group = fileMapper.lockCleanupGroup(groupSn);
        if (group == null) return false;

        Long fileSn = candidate.fileSn();
        FileDTO.FileDetailInfo detail = fileMapper.lockCleanupDetail(fileSn, groupSn, cutoff);
        if (detail == null || fileMapper.hasCleanupReference(groupSn)
                || fileMapper.hasOtherStorageEntry(fileSn, group.getFilePath(), detail.getFileSaveNm())) {
            return false;
        }

        storage.deleteExpired(cleanupRoot, group.getFilePath(), detail.getFileSaveNm(), detail.getFileExt());
        if (fileMapper.deletePhysicalFileDetail(fileSn, groupSn, cutoff) != 1) {
            throw new IllegalStateException("Cleanup metadata deletion failed");
        }
        return true;
    }
}
