package com.cookmate.cookmate_web.domain.recipe.dto;

import com.cookmate.cookmate_web.domain.common.dto.PageInfoDTO;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/**
 * @file        RecipeRequestDTO.java
 * @description 레시피 등록, 수정 요청 DTO
 * @author      강보람
 * @since       2026-01-26
 * @version     1.0
 *
 * <pre>
 * 수정일          수정자          수정내용
 * ----------    ----------    ---------------------------
 * 2026-01-26      강보람       최초 생성
 * </pre>
 */
public class RecipeRequestDTO {

    @Getter
    @Setter
    public static class Search extends PageInfoDTO {
        @Pattern(regexp = "(?:[0-9]{2})?", message = "valid.common.invalid")
        private String categoryCd;
        @Pattern(regexp = "(?:[0-9]{2})?", message = "valid.common.invalid")
        private String recipeDifficultCd;
        private String searchKeyword;
        @Pattern(regexp = "(?:1D|1W|1M)?", message = "valid.common.invalid")
        private String dateRange;
        @Pattern(regexp = "(?:popular|latest|views|comment)?", message = "valid.common.invalid")
        private String sortType; // 기존 comment 요청은 최신순으로 처리
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Recipe {
        private Long recipeSeq;            // 레시피 시퀀스
        private String recipeId;           // 레시피 ID
        private String recipeTtl;          // 레시피 제목
        private String dishNm;             // 음식 명
        private String recipeCn;           // 레시피 내용
        private Integer cookingTime;       // 조리 시간
        private String recipeDifficultCd;  // 레시피 난이도 코드
        private String categoryCd;         // 카테고리 코드
        private String recipeStatus;       // 레시피 상태
        private String openYn;             // 공개 여부
        private String fileGrpId;
        @JsonIgnore
        private boolean fileGroupSpecified;

        @JsonSetter("fileGrpId")
        public void setFileGrpId(String fileGrpId) {
            this.fileGrpId = fileGrpId;
            this.fileGroupSpecified = true;
        }

        private String rgtrKey;            // 등록자 키
        private String mdfrKey;            // 수정자 키

        private List<String> deleteFileIds;   // 삭제 파일 ID

        private List<String> hashtags;        // 해시태그 목록
        private List<Ingredient> ingredients; // 재료
        private List<Step> steps;             // 단계
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Ingredient {
        private Long recipeSeq;  // 레시피 시퀀스
        private String ingrdNm;  // 재료 명
        private String ingrdAmt;  // 재료 양
        private String ingrdUnt; // 재료 단위

        @JsonSetter("ingrdAmt")
        public void setIngrdAmt(JsonNode amount) {
            if (amount == null || amount.isNull()) {
                ingrdAmt = null;
            } else if (amount.isTextual() || amount.isNumber()) {
                ingrdAmt = amount.asText();
            } else {
                throw new IllegalArgumentException("Ingredient amount must be a number or a string");
            }
        }
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Step {
        private Long recipeSeq;   // 레시피 시퀀스
        private Long stepSn;
        private Integer stepNo;   // 단계 번호
        private String stepCn;    // 단계 내용
        private String fileGrpId;
        @JsonIgnore
        private boolean fileGroupSpecified;

        @JsonSetter("fileGrpId")
        public void setFileGrpId(String fileGrpId) {
            this.fileGrpId = fileGrpId;
            this.fileGroupSpecified = true;
        }

        private List<String> deleteFileIds; // 삭제 파일 ID
    }
}
