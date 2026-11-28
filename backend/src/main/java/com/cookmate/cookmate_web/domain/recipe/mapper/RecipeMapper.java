package com.cookmate.cookmate_web.domain.recipe.mapper;

import com.cookmate.cookmate_web.domain.common.dto.LikeDTO;
import com.cookmate.cookmate_web.domain.recipe.dto.RecipeRequestDTO;
import com.cookmate.cookmate_web.domain.recipe.dto.RecipeResponseDTO;
import com.cookmate.cookmate_web.domain.recipe.dto.RecipeWriteDTO;
import org.apache.ibatis.annotations.Mapper;

import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * @file        RecipeMapper.java
 * @description 레시피 정보 Mapper
 * @author      강보람
 * @since       2026-07-08
 * @version     1.0
 *
 * <pre>
 * 수정일           수정자          수정내용
 * -------------------------------------------------------
 * 2026-07-08      강보람          최초 생성
 * 2026-11-23      강보람          공개 조회와 원자적 조회수 집계 추가
 * </pre>
 */
@Mapper
public interface RecipeMapper {

    /*
    ======================
    레시피 관련
    ======================
     */
    /**
     * 레시피 정보 목록 페이징 및 조건 조회
     * @param request 검색 및 페이징 조건 DTO
     * @return 레시피 페이징 목록
     */
    List<RecipeResponseDTO.Summary> selectRecipeInfoList(RecipeRequestDTO.Search request);

    /**
     * 공개 레시피 목록과 동일한 조건의 전체 건수 조회
     * @param request 검색 조건
     * @return 전체 건수
     */
    int countPublicRecipes(RecipeRequestDTO.Search request);

    /**
     * 작성자의 미삭제 임시저장 레시피 조회
     * @param userSn 세션 회원 일련번호
     * @return 임시저장 레시피 목록
     */
    List<RecipeResponseDTO.Summary> selectTempRecipeList(Long userSn);

    /**
     * 접근 가능한 레시피의 조회수를 증가시키고 증가한 상태를 반환
     * @param recipeId 외부 레시피 ID
     * @param userSn 로그인한 회원 일련번호. 익명은 null
     * @return 조회수가 증가한 상세 정보
     */
    RecipeResponseDTO.Detail incrementViewAndGetDetail(@Param("recipeId") String recipeId, @Param("userSn") Long userSn);

    /**
     * 기존 쓰기 호출에서 사용한 레시피 조회
     * @param recipeId 레시피 ID
     * @return 레시피 상세 정보
     */
    RecipeResponseDTO.Detail retrieveRecipeInfo(String recipeId);

    RecipeWriteDTO.Row lockOwnedRecipe(@Param("recipeId") String recipeId, @Param("userSn") Long userSn);
    boolean isActiveCode(@Param("group") String group, @Param("value") String value);
    int insertRecipeInfo(RecipeWriteDTO.Parent recipe);
    void updateRecipeInfo(RecipeWriteDTO.Parent recipe);
    void deleteRecipeInfo(@Param("id") Long id, @Param("actor") Long actor);

    List<RecipeWriteDTO.Ingredient> listIngredients(Long recipeSn);
    void insertRecipeIngredient(RecipeWriteDTO.Child<RecipeWriteDTO.Ingredient> row);
    void updateRecipeIngredient(RecipeWriteDTO.Ingredient row);
    void deleteRecipeIngredient(Long id);

    List<RecipeWriteDTO.Step> listSteps(Long recipeSn);
    void insertRecipeStep(RecipeWriteDTO.Child<RecipeWriteDTO.Step> row);
    void updateRecipeStep(RecipeWriteDTO.Step row);
    void deleteRecipeStep(Long id);

    List<RecipeWriteDTO.TagLink> listTagLinks(Long recipeSn);
    void insertHashtag(@Param("id") String id, @Param("name") String name, @Param("actor") Long actor);
    Long findActiveHashtag(String name);
    void insertRecipeHashtag(@Param("recipeSn") Long recipeSn, @Param("tagSn") Long tagSn);
    void updateRecipeHashtag(@Param("recipeSn") Long recipeSn, @Param("tagSn") Long tagSn, @Param("deleted") String deleted);

    void snapshotRecipe(@Param("id") Long id, @Param("change") String change);
    void snapshotIngredient(@Param("id") Long id, @Param("change") String change);
    void snapshotStep(@Param("id") Long id, @Param("change") String change);
    void snapshotTagLink(@Param("recipeSn") Long recipeSn, @Param("tagSn") Long tagSn, @Param("change") String change);

    List<RecipeResponseDTO.Ingredient> selectRecipeIngredientList(Long recipeSeq);
    List<RecipeResponseDTO.Step> selectRecipeStepList(long recipeSeq);
    List<String> selectRecipeHashtags(Long recipeSeq);

    /**
     * 좋아요 신규 등록 및 상태 변경
     * @param request 좋아요 토글 요청 데이터
     * @return 변경된 좋아요 상태
     */
    LikeDTO.Response upsertLike(LikeDTO.Request request);
}
