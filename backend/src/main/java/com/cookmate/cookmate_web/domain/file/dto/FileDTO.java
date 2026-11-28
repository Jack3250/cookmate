package com.cookmate.cookmate_web.domain.file.dto;

import lombok.Getter;
import lombok.Setter;

import java.nio.file.Path;

/**
 * @file        FileDTO.java
 * @description 파일 DTO 정의
 * @author      강보람
 * @since       2026-03-05
 * @version     1.0
 *
 * <pre>
 * 수정일           수정자          수정내용
 * -------------------------------------------------------
 * 2026-03-05      강보람          최초 생성
 * 2026-11-23      강보람          TO-BE 파일 키 및 접근 정보 반영
 * </pre>
 */
public class FileDTO {

    @Getter
    @Setter
    public static class FileGroupInfo {
        private Long fileGrpSn;
        private String fileGrpId;
        private String filePath;
        private Long rgtrSn;
    }

    @Getter
    @Setter
    public static class FileDetailInfo {
        private Long fileGrpSn;
        private Long fileSn;
        private String fileId;
        private String fileOrgNm;
        private String fileSaveNm;
        private String fileExt;
        private Long fileSize;
        private Integer fileSortSeq;
        private Long rgtrSn;
        private String fileGrpId;
        private String filePath;
        private Long groupRgtrSn;
    }

    @Getter
    @Setter
    public static class FileAccess {
        private boolean linked;
        private boolean readable;
        private boolean contentOwner;
    }

    public record CleanupCandidate(Long fileSn, Long fileGrpSn) {
    }

    public record StoredFile(Path path, String originalName, String imageType) {
    }
}
