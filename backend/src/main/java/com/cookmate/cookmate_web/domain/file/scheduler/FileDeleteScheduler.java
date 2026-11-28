package com.cookmate.cookmate_web.domain.file.scheduler;

import com.cookmate.cookmate_web.domain.file.dto.FileDTO;
import com.cookmate.cookmate_web.domain.file.mapper.FileMapper;
import com.cookmate.cookmate_web.domain.file.service.FileCleanupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

/**
 * @file        FileDeleteScheduler.java
 * @description TO-BE 논리삭제 파일 정리 스케줄러
 * @author      강보람
 * @since       2026-01-25
 * @version     1.0
 */
@Slf4j
@Component
@EnableScheduling
@RequiredArgsConstructor
@ConditionalOnProperty(name = "file.cleanup.enabled", havingValue = "true")
public class FileDeleteScheduler {

    private final FileMapper fileMapper;
    private final FileCleanupService cleanupService;

    /** 매일 애플리케이션 시간대의 03시에 만료 후보를 확인한다. */
    @Scheduled(cron = "0 0 3 * * *")
    public void deleteExpiredFiles() {
        int removed = 0;
        int skipped = 0;
        int failed = 0;
        try {
            cleanupService.verifyStorage();
            LocalDateTime cutoff = fileMapper.selectCleanupCutoff();
            long after = 0;
            List<FileDTO.CleanupCandidate> candidates = fileMapper.selectCleanupCandidates(cutoff, after);
            while (!candidates.isEmpty()) {
                for (FileDTO.CleanupCandidate candidate : candidates) {
                    try {
                        if (cleanupService.deleteExpiredFile(candidate, cutoff)) removed++;
                        else skipped++;
                    } catch (IOException | RuntimeException e) {
                        failed++;
                        log.warn("파일 정리 재시도 필요. 파일 번호: {}, 오류 유형: {}",
                                candidate.fileSn(), e.getClass().getSimpleName());
                    }
                    after = candidate.fileSn();
                }
                candidates = fileMapper.selectCleanupCandidates(cutoff, after);
            }
        } catch (IOException | RuntimeException e) {
            failed++;
            log.warn("저장소 또는 정리 후보를 확인하지 못했습니다. 점검 필요. 오류 유형: {}",
                    e.getClass().getSimpleName());
        } finally {
            log.info("파일 정리 완료. 상세 정리: {}, 건너뜀: {}, 처리 오류: {}", removed, skipped, failed);
        }
    }
}
