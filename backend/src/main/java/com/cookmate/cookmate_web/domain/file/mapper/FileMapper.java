package com.cookmate.cookmate_web.domain.file.mapper;

import com.cookmate.cookmate_web.domain.file.dto.FileDTO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * @file        FileMapper.java
 * @description 파일 Mapper 정의
 * @author      강보람
 * @since       2026-03-05
 * @version     1.0
 *
 * <pre>
 * 수정일           수정자          수정내용
 * -------------------------------------------------------
 * 2026-03-05      강보람          최초 생성
 * 2026-11-23      강보람          TO-BE 파일 그룹, 접근 및 삭제 연계
 * </pre>
 */
@Mapper
public interface FileMapper {

    /**
     * 활성 파일 그룹 조회
     * @param fileGrpId 외부 파일 그룹 ID
     * @return 파일 그룹 정보
     */
    FileDTO.FileGroupInfo selectFileGroup(String fileGrpId);

    /**
     * 파일 그룹의 쓰기 순서를 직렬화하기 위해 행 잠금 조회
     * @param fileGrpId 외부 파일 그룹 ID
     * @return 활성 파일 그룹 정보
     */
    FileDTO.FileGroupInfo lockFileGroup(String fileGrpId);

    /**
     * 이력 생성 시 논리삭제 그룹도 포함하여 잠금
     * @param fileGrpSn 파일 그룹 일련번호
     * @return 파일 그룹 정보
     */
    FileDTO.FileGroupInfo lockFileGroupBySn(Long fileGrpSn);

    /** 정리 중인 다른 인스턴스나 업무 트랜잭션이 잠근 그룹은 건너뛴다. */
    FileDTO.FileGroupInfo lockCleanupGroup(Long fileGrpSn);

    /**
     * 삭제된 파일을 포함해 그룹의 마지막 정렬값 조회
     * @param fileGrpSn 파일 그룹 일련번호
     * @return 마지막 정렬값 또는 0
     */
    int selectLastSortSeq(Long fileGrpSn);

    /**
     * 파일 그룹을 등록하고 생성 키를 DTO에 저장
     * @param group 파일 그룹 정보
     */
    void insertFileGroup(FileDTO.FileGroupInfo group);

    /**
     * 파일 그룹 논리삭제
     * @param fileGrpSn 파일 그룹 일련번호
     */
    void deleteFileGroup(Long fileGrpSn);

    /**
     * 활성 파일의 외부 ID를 정렬하여 조회
     * @param fileGrpSn 파일 그룹 일련번호
     * @return 파일 ID 목록
     */
    List<String> selectFileIds(Long fileGrpSn);

    /**
     * 활성 그룹에 속한 미삭제 파일 상세 조회
     * @param fileId 외부 파일 ID
     * @return 파일 및 그룹 메타데이터
     */
    FileDTO.FileDetailInfo selectFileDetail(String fileId);

    List<FileDTO.FileDetailInfo> selectActiveDetails(Long fileGrpSn);

    boolean hasFileHistory(Long fileGrpSn);

    /**
     * 현재 콘텐츠에 연결된 파일 그룹의 공개 여부와 소유권 조회
     * @param fileGrpSn 파일 그룹 일련번호
     * @param userSn 조회 회원 일련번호
     * @return 파일 접근 정보
     */
    FileDTO.FileAccess selectFileAccess(@Param("fileGrpSn") Long fileGrpSn, @Param("userSn") Long userSn);

    /**
     * 파일 상세를 등록하고 생성 키를 DTO에 저장
     * @param detail 파일 상세 정보
     */
    void insertFileDetail(FileDTO.FileDetailInfo detail);

    /**
     * 지정 그룹에 속한 활성 파일 논리삭제
     * @param fileId 외부 파일 ID
     * @param fileGrpSn 파일 그룹 일련번호
     * @return 삭제 표시된 행 수
     */
    int deleteFileDetail(@Param("fileId") String fileId, @Param("fileGrpSn") Long fileGrpSn);

    /**
     * 지정 그룹에 속한 파일 일괄 논리삭제
     * @param fileGrpSn 파일 그룹 일련번호
     */
    void deleteAllFileDetail(Long fileGrpSn);

    /** 정리 전용 연결과 정리 SQL에서 해석되는 테이블의 소속을 확인한다. */
    boolean isCleanupDatabase(@Param("database") String database, @Param("schema") String schema,
                              @Param("role") String role);

    /** 논리삭제 시각과 같은 DB 세션의 시각 기준으로 계산한 정리 경계. */
    LocalDateTime selectCleanupCutoff();

    /** 순서대로 다음 후보 묶음을 조회한다. 실제 삭제 전에 상태와 참조를 다시 확인한다. */
    List<FileDTO.CleanupCandidate> selectCleanupCandidates(@Param("cutoff") LocalDateTime cutoff,
                                                         @Param("after") long after);

    /** 그룹 행 잠금 이후 현재 파일 상태를 확인하고 파일 행을 잠근다. */
    FileDTO.FileDetailInfo lockCleanupDetail(@Param("fileSn") Long fileSn, @Param("fileGrpSn") Long fileGrpSn,
                                           @Param("cutoff") LocalDateTime cutoff);

    /** 논리삭제 여부에 관계없이 현재 콘텐츠와 변경 이력의 참조를 확인한다. */
    boolean hasCleanupReference(Long fileGrpSn);

    /** 같은 저장 경로를 공유하는 메타데이터가 있으면 해당 파일을 보존한다. */
    boolean hasOtherStorageEntry(@Param("fileSn") Long fileSn, @Param("folder") String folder,
                                 @Param("savedName") String savedName);

    /** 디스크 파일 삭제 또는 부재 확인 후 상세 메타데이터를 제거한다. */
    int deletePhysicalFileDetail(@Param("fileSn") Long fileSn, @Param("fileGrpSn") Long fileGrpSn,
                                 @Param("cutoff") LocalDateTime cutoff);
}
