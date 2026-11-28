package com.cookmate.cookmate_web.domain.recipe.service;

import com.cookmate.cookmate_web.domain.common.util.KeygenUtil;
import com.cookmate.cookmate_web.domain.file.service.FileService;
import com.cookmate.cookmate_web.domain.global.error.CustomException;
import com.cookmate.cookmate_web.domain.global.error.ErrorCode;
import com.cookmate.cookmate_web.domain.common.dto.LikeDTO;
import com.cookmate.cookmate_web.domain.recipe.dto.RecipeRequestDTO;
import com.cookmate.cookmate_web.domain.recipe.dto.RecipeResponseDTO;
import com.cookmate.cookmate_web.domain.recipe.mapper.RecipeMapper;
import com.cookmate.cookmate_web.domain.recipe.dto.RecipeWriteDTO;
import com.cookmate.cookmate_web.domain.users.dto.SessionUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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

    private static final String INSERTED = "01";
    private static final String UPDATED = "02";
    private static final String DELETED = "03";

    @Transactional
    public String insertRecipeInfo(SessionUser actor, RecipeRequestDTO.Recipe request,
                                   List<MultipartFile> mainImages, Map<Integer, List<MultipartFile>> stepImages) {
        validateRecipe(request);
        String id = KeygenUtil.generateKey();
        RecipeWriteDTO.Values values = recipeValues(null, actor, request, mainImages);
        RecipeWriteDTO.Parent recipe = new RecipeWriteDTO.Parent(null, id, actor.getUserSn(), values);
        if (recipeMapper.insertRecipeInfo(recipe) != 1 || recipe.getId() == null) {
            throw new IllegalStateException("Recipe insert did not return its identity");
        }
        Long recipeSn = recipe.getId();
        saveIngredients(recipeSn, request.getIngredients(), List.of());
        saveSteps(recipeSn, request.getSteps(), stepImages, List.of(), actor);
        saveTags(recipeSn, request.getHashtags(), List.of(), actor.getUserSn());
        validateCompleted(recipeSn, values);
        recipeMapper.snapshotRecipe(recipeSn, INSERTED);
        return id;
    }

    @Transactional
    public Long updateRecipeInfo(SessionUser actor, RecipeRequestDTO.Recipe request,
                                 List<MultipartFile> mainImages, Map<Integer, List<MultipartFile>> stepImages) {
        RecipeWriteDTO.Row current = ownedRecipe(request.getRecipeId(), actor);
        validateRecipe(request);
        Long recipeSn = current.id();
        RecipeWriteDTO.Values values = recipeValues(current, actor, request, mainImages);
        boolean ingredientsChanged = request.getIngredients() != null &&
                saveIngredients(recipeSn, request.getIngredients(), recipeMapper.listIngredients(recipeSn));
        boolean stepsChanged = request.getSteps() != null &&
                saveSteps(recipeSn, request.getSteps(), stepImages, recipeMapper.listSteps(recipeSn), actor);
        boolean tagsChanged = request.getHashtags() != null &&
                saveTags(recipeSn, request.getHashtags(), recipeMapper.listTagLinks(recipeSn), actor.getUserSn());

        validateCompleted(recipeSn, values);
        if (ingredientsChanged || stepsChanged || tagsChanged || !values.equals(current.values())) {
            recipeMapper.snapshotRecipe(recipeSn, UPDATED);
            recipeMapper.updateRecipeInfo(new RecipeWriteDTO.Parent(recipeSn, request.getRecipeId(), actor.getUserSn(), values));
        }
        return recipeSn;
    }

    @Transactional
    public void deleteRecipeInfo(String recipeId, SessionUser actor) {
        RecipeWriteDTO.Row current = ownedRecipe(recipeId, actor);
        Long recipeSn = current.id();
        fileService.lockRecipeAttachment(current.group());
        recipeMapper.snapshotRecipe(recipeSn, DELETED);
        for (RecipeWriteDTO.Ingredient row : recipeMapper.listIngredients(recipeSn)) {
            removeIngredient(row.id());
        }
        for (RecipeWriteDTO.Step row : recipeMapper.listSteps(recipeSn)) {
            removeStep(row);
        }
        for (RecipeWriteDTO.TagLink link : recipeMapper.listTagLinks(recipeSn)) {
            if ("N".equals(link.deleted())) removeTagLink(recipeSn, link.tagSn());
        }
        recipeMapper.deleteRecipeInfo(recipeSn, actor.getUserSn());
    }

    private RecipeWriteDTO.Row ownedRecipe(String recipeId, SessionUser actor) {
        RecipeWriteDTO.Row row = recipeMapper.lockOwnedRecipe(recipeId, actor.getUserSn());
        if (row == null) throw new CustomException(ErrorCode.RECIPE_NOT_FOUND);
        return row;
    }

    private RecipeWriteDTO.Values recipeValues(RecipeWriteDTO.Row current, SessionUser actor,
                                               RecipeRequestDTO.Recipe request, List<MultipartFile> images) {
        Long group = fileService.reviseRecipeAttachment(current == null ? null : current.group(),
                blankToNull(request.getFileGrpId()), request.isFileGroupSpecified(),
                images, request.getDeleteFileIds(), actor);
        String open = request.getOpenYn() == null ? (current == null ? "N" : current.open()) : request.getOpenYn();
        Integer time = request.getCookingTime();
        if (Integer.valueOf(0).equals(time)) time = null;
        return new RecipeWriteDTO.Values(request.getRecipeTtl().strip(), blankToNull(request.getDishNm()),
                request.getRecipeCn(), time, blankToNull(request.getRecipeDifficultCd()), blankToNull(request.getCategoryCd()),
                request.getRecipeStatus(), open, group);
    }

    private void validateRecipe(RecipeRequestDTO.Recipe request) {
        require(blankToNull(request.getRecipeTtl()) != null && fits(request.getRecipeTtl(), 100));
        require(fits(request.getDishNm(), 100));
        require("01".equals(request.getRecipeStatus()) || "02".equals(request.getRecipeStatus()));
        require(request.getOpenYn() == null || "Y".equals(request.getOpenYn()) || "N".equals(request.getOpenYn()));
        require(request.getCookingTime() == null || request.getCookingTime() >= 0);
        validateCode("CATEGORY_CD", request.getCategoryCd());
        validateCode("RECIPE_DIFFICULT_CD", request.getRecipeDifficultCd());
    }

    private void validateCode(String group, String code) {
        if (blankToNull(code) != null) require(code.matches("[0-9]{2}") && recipeMapper.isActiveCode(group, code));
    }

    private void validateCompleted(Long recipeSn, RecipeWriteDTO.Values recipe) {
        if (!"02".equals(recipe.status())) return;
        require(recipe.dish() != null && recipe.category() != null && recipe.difficulty() != null
                && recipe.time() != null && recipe.time() > 0 && recipe.group() != null);
        List<RecipeWriteDTO.Step> steps = recipeMapper.listSteps(recipeSn);
        require(!recipeMapper.listIngredients(recipeSn).isEmpty() && !steps.isEmpty()
                && steps.stream().allMatch(step -> !step.content().isBlank() || step.group() != null));
    }

    private boolean saveIngredients(Long recipeSn, List<RecipeRequestDTO.Ingredient> input,
                                    List<RecipeWriteDTO.Ingredient> current) {
        if (input == null) return false;
        boolean changed = false;
        for (int i = 0; i < input.size(); i++) {
            RecipeRequestDTO.Ingredient next = input.get(i);
            require(next != null && blankToNull(next.getIngrdNm()) != null && fits(next.getIngrdNm(), 100)
                    && fits(next.getIngrdAmt(), 50) && fits(next.getIngrdUnt(), 20));
            RecipeWriteDTO.Ingredient previous = i < current.size() ? current.get(i) : null;
            RecipeWriteDTO.Ingredient row = new RecipeWriteDTO.Ingredient(previous == null ? null : previous.id(),
                    next.getIngrdNm().strip(), blankToNull(next.getIngrdAmt()), blankToNull(next.getIngrdUnt()), i + 1);
            if (previous == null) {
                var inserted = new RecipeWriteDTO.Child<>(null, recipeSn, row);
                recipeMapper.insertRecipeIngredient(inserted);
                recipeMapper.snapshotIngredient(inserted.getId(), INSERTED);
            } else if (!row.equals(previous)) {
                recipeMapper.snapshotIngredient(row.id(), UPDATED);
                recipeMapper.updateRecipeIngredient(row);
            } else {
                continue;
            }
            changed = true;
        }
        for (int i = input.size(); i < current.size(); i++) {
            removeIngredient(current.get(i).id());
            changed = true;
        }
        return changed;
    }

    private void removeIngredient(Long id) {
        recipeMapper.snapshotIngredient(id, DELETED);
        recipeMapper.deleteRecipeIngredient(id);
    }

    private boolean saveSteps(Long recipeSn, List<RecipeRequestDTO.Step> input, Map<Integer, List<MultipartFile>> images,
                               List<RecipeWriteDTO.Step> current, SessionUser actor) {
        if (input == null) return false;
        Map<Long, RecipeWriteDTO.Step> byId = new HashMap<>();
        Map<Integer, RecipeWriteDTO.Step> byOrder = new HashMap<>();
        for (RecipeWriteDTO.Step step : current) {
            byId.put(step.id(), step);
            byOrder.putIfAbsent(step.order(), step);
        }
        boolean usesStepIds = input.stream().anyMatch(step -> step != null && step.getStepSn() != null);
        Set<Long> keptIds = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        boolean changed = false;
        for (int i = 0; i < input.size(); i++) {
            RecipeRequestDTO.Step next = input.get(i);
            require(next != null && next.getStepNo() != null && next.getStepNo() > 0 && orders.add(next.getStepNo()));
            RecipeWriteDTO.Step previous = null;
            if (next.getStepSn() != null) {
                previous = byId.get(next.getStepSn());
                require(previous != null);
            } else if (!usesStepIds) {
                previous = byOrder.get(next.getStepNo());
            }
            Long id = previous == null ? null : previous.id();
            require(id == null || keptIds.add(id));

            Long group = fileService.reviseRecipeAttachment(previous == null ? null : previous.group(),
                    blankToNull(next.getFileGrpId()), next.isFileGroupSpecified(), images.get(i), next.getDeleteFileIds(), actor);
            String content = next.getStepCn() == null ? "" : next.getStepCn();

            RecipeWriteDTO.Step row = new RecipeWriteDTO.Step(id, next.getStepNo(), content, group);
            if (previous == null) {
                var inserted = new RecipeWriteDTO.Child<>(null, recipeSn, row);
                recipeMapper.insertRecipeStep(inserted);
                recipeMapper.snapshotStep(inserted.getId(), INSERTED);
            } else if (!row.equals(previous)) {
                recipeMapper.snapshotStep(id, UPDATED);
                recipeMapper.updateRecipeStep(row);
            } else {
                continue;
            }
            changed = true;
        }
        for (RecipeWriteDTO.Step previous : current) {
            if (keptIds.contains(previous.id())) continue;
            removeStep(previous);
            changed = true;
        }
        return changed;
    }

    private void removeStep(RecipeWriteDTO.Step step) {
        fileService.lockRecipeAttachment(step.group());
        recipeMapper.snapshotStep(step.id(), DELETED);
        recipeMapper.deleteRecipeStep(step.id());
    }

    private boolean saveTags(Long recipeSn, List<String> input, List<RecipeWriteDTO.TagLink> current, Long actor) {
        if (input == null) return false;
        Set<String> names = new LinkedHashSet<>();
        for (String name : input) {
            require(name != null);
            String normalized = name.strip().replaceFirst("^#", "").strip();
            require(!normalized.isBlank() && fits(normalized, 50));
            names.add(normalized);
        }
        require(names.size() <= 10);

        Map<String, Long> ids = new HashMap<>();
        // 여러 레시피가 같은 새 태그를 만들 때 유니크 키 잠금 순서를 맞춘다.
        for (String name : names.stream().sorted().toList()) {
            Long tagSn = recipeMapper.findActiveHashtag(name);
            if (tagSn == null) {
                recipeMapper.insertHashtag(KeygenUtil.generateKey(), name, actor);
                tagSn = recipeMapper.findActiveHashtag(name);
                require(tagSn != null);
            }
            ids.put(name, tagSn);
        }

        Map<Long, String> existing = new HashMap<>();
        Set<Long> desired = new HashSet<>(ids.values());
        boolean changed = false;
        for (RecipeWriteDTO.TagLink link : current) {
            existing.put(link.tagSn(), link.deleted());
            if ("N".equals(link.deleted()) && !desired.contains(link.tagSn())) {
                removeTagLink(recipeSn, link.tagSn());
                changed = true;
            }
        }
        for (String name : names) {
            Long tagSn = ids.get(name);
            String previous = existing.get(tagSn);
            if (previous == null) {
                recipeMapper.insertRecipeHashtag(recipeSn, tagSn);
                recipeMapper.snapshotTagLink(recipeSn, tagSn, INSERTED);
            } else if ("Y".equals(previous)) {
                recipeMapper.snapshotTagLink(recipeSn, tagSn, UPDATED);
                recipeMapper.updateRecipeHashtag(recipeSn, tagSn, "N");
            } else {
                continue;
            }
            changed = true;
        }
        return changed;
    }

    private void removeTagLink(Long recipeSn, Long tagSn) {
        recipeMapper.snapshotTagLink(recipeSn, tagSn, DELETED);
        recipeMapper.updateRecipeHashtag(recipeSn, tagSn, "Y");
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private boolean fits(String value, int length) {
        return value == null || value.codePointCount(0, value.length()) <= length;
    }

    private void require(boolean valid) {
        if (!valid) throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
    }

    public Map<Integer, List<MultipartFile>> extractStepImages(RecipeRequestDTO.Recipe recipe,
                                                               MultipartHttpServletRequest request) {
        Map<Integer, List<MultipartFile>> images = new HashMap<>();
        int count = recipe.getSteps() == null ? 0 : recipe.getSteps().size();
        for (int i = 0; i < count; i++) {
            List<MultipartFile> files = request.getFiles("stepImages_" + i);
            if (!files.isEmpty()) images.put(i, files);
        }
        require(request.getMultiFileMap().keySet().stream()
                .filter(name -> name.startsWith("stepImages"))
                .count() == images.size());
        return images;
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

}
