package com.cookmate.cookmate_web.domain.recipe.service;

import com.cookmate.cookmate_web.domain.common.util.KeygenUtil;
import com.cookmate.cookmate_web.domain.file.service.FileService;
import com.cookmate.cookmate_web.domain.global.error.CustomException;
import com.cookmate.cookmate_web.domain.global.error.ErrorCode;
import com.cookmate.cookmate_web.domain.common.dto.LikeDTO;
import com.cookmate.cookmate_web.domain.recipe.dto.RecipeRequestDTO;
import com.cookmate.cookmate_web.domain.recipe.dto.RecipeResponseDTO;
import com.cookmate.cookmate_web.domain.recipe.mapper.RecipeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @file RecipeService.java
 * @description 레시피 정보 서비스
 * @since 2026-01-25
 * @author 강보람
 * @version 1.0
 *
 * <pre>
 * 수정일          수정자          수정내용
 * ----------    ----------    ---------------------------
 * 2026-01-25      강보람       최초 생성
 * 2026-11-23      강보람       TO-BE 조회, 접근 범위 및 조회수 집계 반영
 * </pre>
 */

@Service
@RequiredArgsConstructor
public class RecipeService {

    private final RecipeMapper recipeMapper;
    private final FileService fileService;

    /*
    ======================
    레시피 관련
    ======================
     */
    /**
     * 공개 목록과 전체 건수를 같은 DB 스냅샷에서 조회
     * @param request 검색 및 페이징 조건
     * @return 공개 레시피 목록 및 페이징 정보
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RecipeResponseDTO.ListInfo selectRecipeInfoList(RecipeRequestDTO.Search request) {
        int totalCount = recipeMapper.countPublicRecipes(request);
        List<RecipeResponseDTO.Summary> recipes = request.getOffset() < totalCount
                ? recipeMapper.selectRecipeInfoList(request) : List.of();
        for (RecipeResponseDTO.Summary recipe : recipes) {
            recipe.setTotalCount(totalCount);
            setMainImage(recipe, null);
        }

        return RecipeResponseDTO.ListInfo.builder()
                .totalCount(totalCount)
                .totalPageCount((int) Math.ceil((double) totalCount / request.getPageSize()))
                .page(request.getPage())
                .pageSize(request.getPageSize())
                .list(recipes)
                .build();
    }

    /**
     * 현재 작성자의 미삭제 임시저장 목록 조회
     * @param userSn 세션 회원 일련번호
     * @return 임시저장 목록
     */
    @Transactional(readOnly = true)
    public List<RecipeResponseDTO.Summary> selectTempRecipeList(Long userSn) {
        List<RecipeResponseDTO.Summary> recipes = recipeMapper.selectTempRecipeList(userSn);
        for (RecipeResponseDTO.Summary recipe : recipes) {
            setMainImage(recipe, userSn);
        }
        return recipes;
    }

    /**
     * 열람 가능 조건과 조회수 증가를 한 SQL로 처리한 뒤 같은 트랜잭션에서 응답을 조립
     * @param recipeId 외부 레시피 ID
     * @param userSn 세션 회원 일련번호. 익명은 null
     * @return 증가한 조회수를 포함한 레시피 상세
     */
    @Transactional
    public RecipeResponseDTO.Detail retrieveRecipeInfo(String recipeId, Long userSn) {
        RecipeResponseDTO.Detail recipe = recipeMapper.incrementViewAndGetDetail(recipeId, userSn);
        if (recipe == null) {
            throw new CustomException(ErrorCode.RECIPE_NOT_FOUND);
        }

        Long recipeSn = recipe.getRecipeSeq();
        recipe.setMainImageUrls(fileService.getFileUrls(recipe.getFileGrpId(), userSn));
        recipe.setIngredients(recipeMapper.selectRecipeIngredientList(recipeSn));

        List<RecipeResponseDTO.Step> steps = recipeMapper.selectRecipeStepList(recipeSn);
        for (RecipeResponseDTO.Step step : steps) {
            step.setStepImageUrls(fileService.getFileUrls(step.getFileGrpId(), userSn));
        }
        recipe.setSteps(steps);
        recipe.setHashtags(recipeMapper.selectRecipeHashtags(recipeSn));
        return recipe;
    }

    private void setMainImage(RecipeResponseDTO.Summary recipe, Long userSn) {
        List<String> urls = fileService.getFileUrls(recipe.getFileGrpId(), userSn);
        if (!urls.isEmpty()) recipe.setMainImageUrl(urls.get(0));
    }

    /**
     * 레시피 정보 등록
     * @param userKey       로그인 유저 키
     * @param recipe       저장 요청 데이터
     * @param mainImage     메인 사진
     * @param stepImagesMap 단계별 사진 목록
     * @return 레시피 ID
     */
    @Transactional
    public String insertRecipeInfo(String userKey,
                                   RecipeRequestDTO.Recipe recipe,
                                   List<MultipartFile> mainImage,
                                   Map<Integer, List<MultipartFile>> stepImagesMap) {
        // 파일 저장
        String mainFileGrpId = null;
        if (mainImage != null && !mainImage.isEmpty()) {
            mainFileGrpId = fileService.saveFile(mainImage, null, userKey);
        }

        String recipeId = KeygenUtil.generateKey();
        recipe.setRecipeId(recipeId);
        recipe.setFileGrpId(mainFileGrpId);
        recipe.setRgtrKey(userKey);

        // 레시피 정보 등록
        recipeMapper.insertRecipeInfo(recipe);
        Long recipeSeq = recipe.getRecipeSeq();

        // 레시피 재료, 단계 정보 등록
        insertRecipeIngredient(recipe, recipeSeq);
        insertRecipeSteps(recipe, stepImagesMap, userKey, recipeSeq);
        insertRecipeHashtags(recipe.getHashtags(), recipeSeq, userKey);

        return recipeId;
    }

    /**
     * 레시피 정보 수정
     * @param userKey       로그인 유저 키
     * @param request       수정 요청 데이터
     * @param mainImages    메인 사진
     * @param stepImagesMap 단계별 사진 목록
     * @return 레시피 ID
     */
    @Transactional
    public Long updateRecipeInfo(String userKey,
                                 RecipeRequestDTO.Recipe request,
                                 List<MultipartFile> mainImages,
                                 Map<Integer, List<MultipartFile>> stepImagesMap) {
        // 레시피 정보 상세 조회
        RecipeResponseDTO.Detail recipe = recipeMapper.retrieveRecipeInfo(request.getRecipeId());
        if (recipe == null) {
            throw new CustomException(ErrorCode.RECIPE_NOT_FOUND);
        }
        Long recipeSeq = recipe.getRecipeSeq();
        request.setRecipeSeq(recipeSeq);

        request.setMdfrKey(userKey);

        String mainFileGrpId = request.getFileGrpId();

        if (mainFileGrpId != null) {
            // 기존 파일이 있을 경우 수정
            fileService.updateFiles(mainFileGrpId, mainImages, request.getDeleteFileIds(), userKey);
        } else if (mainImages != null && !mainImages.isEmpty()) {
            // 기존 파일이 없을 경우 신규 파일 저장
            mainFileGrpId = fileService.saveFile(mainImages, null, userKey);
        }
        request.setFileGrpId(mainFileGrpId);

        recipeMapper.updateRecipeInfo(request);             // 레시피 정보 수정
        recipeMapper.deleteRecipeIngredientList(recipeSeq); // 레시피 재료 목록 삭제
        recipeMapper.deleteRecipeStepList(recipeSeq);       // 레시피 단계 목록 삭제

        // 레시피 재료, 단계, 해시태그 정보 등록
        insertRecipeIngredient(request, recipeSeq);
        insertRecipeSteps(request, stepImagesMap, userKey, recipeSeq);
        insertRecipeHashtags(request.getHashtags(), recipeSeq, userKey);

        return recipe.getRecipeSeq();
    }

    /**
     * 레시피 정보 삭제
     * @param recipeId 레시피 ID
     * @param userKey  로그인 유저 키
     */
    @Transactional
    public void deleteRecipeInfo(String recipeId, String userKey) {
        // 레시피 정보 상세 조회
        RecipeResponseDTO.Detail recipe = recipeMapper.retrieveRecipeInfo(recipeId);
        if (recipe == null) {
            throw new CustomException(ErrorCode.RECIPE_NOT_FOUND);
        }

        // 레시피 재료, 단계 정보 삭제
        recipeMapper.deleteRecipeIngredientList(recipe.getRecipeSeq());
        recipeMapper.deleteRecipeStepList(recipe.getRecipeSeq());

        // 수정자 키 세팅
        RecipeRequestDTO.Recipe deleteReq = new RecipeRequestDTO.Recipe();
        deleteReq.setRecipeId(recipeId);
        deleteReq.setMdfrKey(userKey);

        // 레시피 정보 삭제
        recipeMapper.deleteRecipeInfo(deleteReq);
    }

    /*
    ========================================================
    좋아요
    ========================================================
     */
    /**
     * 레시피 좋아요 토글
     * @param recipeId 레시피 ID
     * @param userKey 유저 키
     * @return 현재 좋아요 상태 (true: 좋아요 상태, false: 취소 상태)
     */
    @Transactional
    public boolean toggleRecipeLike(String recipeId, String userKey) {
        RecipeResponseDTO.Detail recipe = recipeMapper.retrieveRecipeInfo(recipeId);
        if (recipe == null) {
            throw new CustomException(ErrorCode.RECIPE_NOT_FOUND);
        }

        LikeDTO.Request likeRequest = LikeDTO.Request.builder()
                .tgtSeq(recipe.getRecipeSeq())
                .tgtTy("RECIPE")
                .userKey(userKey)
                .build();

        LikeDTO.Response response = recipeMapper.upsertLike(likeRequest);
        return response != null && response.getLikeStatus() == 1;
    }

    /*
    ========================================================
    헬퍼 메소드
    ========================================================
     */
    /**
     * 레시피 재료 정보 등록
     * @param recipe   저장 요청 데이터
     * @param recipeSeq 레시피 시퀀스
     */
    private void insertRecipeIngredient(RecipeRequestDTO.Recipe recipe, Long recipeSeq) {
        if (recipe.getIngredients() != null) {
            for (RecipeRequestDTO.Ingredient ingredient : recipe.getIngredients()) {
                ingredient.setRecipeSeq(recipeSeq);
                recipeMapper.insertRecipeIngredient(ingredient);
            }
        }
    }

    /**
     * 레시피 단계 정보 등록
     * @param recipe       저장 요청 데이터
     * @param stepImagesMap 단계별 사진 목록
     * @param userKey       등록자 키
     * @param recipeSeq     레시피 시퀀스
     */
    private void insertRecipeSteps(RecipeRequestDTO.Recipe recipe, Map<Integer, List<MultipartFile>> stepImagesMap, String userKey, Long recipeSeq) {
        if (recipe.getSteps() != null) {
            List<RecipeRequestDTO.Step> steps = recipe.getSteps();

            for (int i = 0; i < steps.size(); i++) {
                RecipeRequestDTO.Step step = steps.get(i);

                // 단계별 사진 저장
                String stepFileGrpId = step.getFileGrpId();
                List<MultipartFile> stepImages = stepImagesMap.get(i);

                if (stepFileGrpId != null) {
                    // 기존 파일이 있을 경우 수정
                    fileService.updateFiles(stepFileGrpId, stepImages, step.getDeleteFileIds(), userKey);
                } else if (stepImages != null && !stepImages.isEmpty()) {
                    // 기존 파일이 없을 경우 신규 파일 저장
                    stepFileGrpId = fileService.saveFile(stepImages, null, userKey);
                }
                step.setFileGrpId(stepFileGrpId);
                step.setRecipeSeq(recipeSeq);

                // 레시피 단계 정보 등록
                recipeMapper.insertRecipeStep(step);
            }
        }
    }

    /**
     * 레시피 해시태그 정보 등록
     * @param hashtags  해시태그 목록
     * @param recipeSeq 레시피 시퀀스
     * @param userKey   수정자/등록자 키
     */
    private void insertRecipeHashtags(List<String> hashtags, Long recipeSeq, String userKey) {
        recipeMapper.deleteRecipeHashtags(recipeSeq); // 기존 매핑 삭제
        if (hashtags == null || hashtags.isEmpty()) {
            return;
        }

        for (String tag : hashtags) {
            // 해시태그가 기존에 존재하면 무시, 없으면 생성
            RecipeRequestDTO.HashtagDTO hashTagInfo = new RecipeRequestDTO.HashtagDTO();
            hashTagInfo.setHstgId(KeygenUtil.generateKey());
            hashTagInfo.setTagNm(tag);
            hashTagInfo.setRgtrKey(userKey);
            recipeMapper.insertHashtag(hashTagInfo);

            // 해시태그명으로 시퀀스 조회
            Long hstgSeq = recipeMapper.selectHashtagSeqByName(tag);
            if (hstgSeq != null) {
                // 레시피 해시태그 매핑 등록
                hashTagInfo.setRecipeSeq(recipeSeq);
                hashTagInfo.setHstgSeq(hstgSeq);
                recipeMapper.insertRecipeHashtag(hashTagInfo);
            }
        }
    }

    /**
     * 단계별 사진 추출
     * @param recipe          저장 요청 데이터
     * @param multipartRequest 단계별 사진을 추출하기 위한 요청 객체
     * @return 단계별 사진 목록
     */
    public Map<Integer, List<MultipartFile>> extractStepImages(RecipeRequestDTO.Recipe recipe,
                                                               MultipartHttpServletRequest multipartRequest) {
        Map<Integer, List<MultipartFile>> stepImagesMap = new HashMap<>();

        if (recipe.getSteps() != null) {
            for (int i = 0; i < recipe.getSteps().size(); i++) {
                String key = "stepImages_" + i;
                List<MultipartFile> files = multipartRequest.getFiles(key);
                if (!files.isEmpty()) {
                    stepImagesMap.put(i, files);
                }
            }
        }

        return stepImagesMap;
    }
}
