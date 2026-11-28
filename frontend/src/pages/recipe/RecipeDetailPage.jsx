import React, { useEffect, useState } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { retrieveRecipeInfo, deleteRecipeInfo, toggleRecipeLike } from '../../api/recipeApi';
import useCodeStore from '../../stores/useCodeStore';
import useUserStore from '../../stores/useUserStore';
import { gfnToast } from '../../utils/toastUtils';
import { gfnConfirm } from '../../utils/confirmUtils';
import { useLike } from '../../hooks/useLike';
import RecipeHeader from '../../components/recipe/RecipeHeader';
import IngredientList from '../../components/recipe/IngredientList';
import StepList from '../../components/recipe/StepList';
import LikeButton from '../../components/common/LikeButton';

function RecipeLikeButton({ recipeId, recipe }) {
  const { isLiked, likeCnt, pending, handleLikeClick } = useLike({
    initialIsLiked: recipe.isLiked,
    initialLikeCnt: recipe.likeCnt,
    toggleApi: () => toggleRecipeLike(recipeId),
    targetName: '레시피'
  });

  return <LikeButton isLiked={isLiked} likeCnt={likeCnt} disabled={pending} onClick={handleLikeClick} />;
}

/**
 * 레시피 상세 조회 페이지 컴포넌트
 */
function RecipeDetailPage() {
  const { recipeId } = useParams();
  const navigate = useNavigate();

  const [result, setResult] = useState(null);
  const loading = result?.recipeId !== recipeId;
  const recipe = loading ? null : result.recipe;
  const isLoggedIn = useUserStore((state) => state.isLoggedIn);

  // 공통코드 스토어 바인딩
  const fetchCodes = useCodeStore((state) => state.fetchCodes);
  const getCodeName = useCodeStore((state) => state.getCodeName);

  useEffect(() => {
    const controller = new AbortController();

    const loadRecipeDetail = async () => {
      try {
        await Promise.all([
          fetchCodes('CATEGORY_CD'),
          fetchCodes('RECIPE_DIFFICULT_CD')
        ]);
        if (controller.signal.aborted) return;

        const data = await retrieveRecipeInfo(recipeId, controller.signal);
        if (!controller.signal.aborted) setResult({ recipeId, recipe: data });
      } catch {
        if (!controller.signal.aborted) setResult({ recipeId, recipe: null });
      }
    };

    loadRecipeDetail();
    return () => controller.abort();
  }, [recipeId, fetchCodes]);

  /**
   * 레시피 삭제 처리 함수
   */
  const handleDelete = async () => {
    if (await gfnConfirm('confirm.delete', ['레시피'])) { // 정말로 이 {0}를 삭제하시겠습니까?
      try {
        await deleteRecipeInfo(recipeId);
        gfnToast('common.success.delete', ['레시피']); // {0}이(가) 성공적으로 삭제되었습니다.
        navigate(-1); // 이전 페이지로 돌아감
      } catch (error) {
        console.error('레시피 삭제 실패:', error);
        gfnToast('common.fail.delete', ['레시피']); // {0} 삭제에 실패했습니다.
      }
    }
  };

  // 로딩 상태 렌더링
  if (loading) {
    return (
      <div className="bg-surface-light dark:bg-surface-dark border border-border-light dark:border-border-dark rounded-lg p-6 min-h-[600px] flex flex-col items-center justify-center">
        <div className="animate-spin rounded-full h-10 w-10 border-t-2 border-b-2 border-primary"></div>
        <span className="mt-3 text-sm text-gray-500">레시피 상세 정보를 맛있게 차리는 중입니다...</span>
      </div>
    );
  }

  // 레시피 데이터가 없을 때의 예외 처리
  if (!recipe) {
    return (
      <div className="bg-surface-light dark:bg-surface-dark border border-border-light dark:border-border-dark rounded-lg p-6 min-h-[600px] flex flex-col items-center justify-center">
        <span className="material-icons text-6xl text-gray-300 dark:text-zinc-600 mb-4">error</span>
        <p className="text-gray-500 dark:text-gray-400 font-medium">레시피를 찾을 수 없습니다.</p>
        <button
          onClick={() => navigate('/recipes/list')}
          className="mt-6 px-6 py-2 bg-primary hover:bg-green-600 text-white font-bold rounded-lg shadow-sm text-sm transition-colors"
        >
          목록으로 돌아가기
        </button>
      </div>
    );
  }

  return (
    <div className="bg-surface-light dark:bg-surface-dark border border-border-light dark:border-border-dark rounded-lg p-6 lg:p-10 shadow-sm min-h-[600px]">

      {/* 1. 상단 헤더 컴포넌트 */}
      <RecipeHeader
        recipe={recipe}
        getCodeName={getCodeName}
        canManage={isLoggedIn && recipe.isOwner === true}
        onEdit={() => navigate(`/recipes/edit/${recipe.recipeId}`)}
        onDelete={handleDelete}
      />

      {/* 메인 대표 이미지 */}
      <div className="mb-8 rounded-xl overflow-hidden shadow-sm bg-gray-100 dark:bg-zinc-800 flex justify-center items-center">
        {recipe.mainImageUrls && recipe.mainImageUrls.length > 0 ? (
          <img
            alt={recipe.recipeTtl}
            src={recipe.mainImageUrls[0]}
            className="w-full max-h-[480px] object-cover hover:scale-[1.01] transition-transform duration-500"
          />
        ) : (
          <div className="w-full h-80 flex flex-col items-center justify-center text-gray-300 dark:text-zinc-600 bg-gray-50 dark:bg-zinc-800">
            <span className="material-icons text-7xl">broken_image</span>
            <span className="text-xs mt-2">대표 이미지가 없는 레시피입니다.</span>
          </div>
        )}
      </div>

      {/* 요리 소개 및 설명 */}
      <section className="mb-6">
        <h3 className="text-lg font-bold text-gray-800 dark:text-gray-100 mb-3 flex items-center gap-1">
          <span className="material-icons text-primary">chat_bubble_outline</span>
          요리 소개
        </h3>
        <p className="text-sm text-gray-600 dark:text-gray-300 bg-gray-50 dark:bg-zinc-800/40 p-4 rounded-xl leading-relaxed whitespace-pre-wrap">
          {recipe.recipeCn || '소개글이 작성되지 않았습니다.'}
        </p>
      </section>

      {/* 재료 리스트 컴포넌트 */}
      <IngredientList ingredients={recipe.ingredients} />

      {/* 조리 순서 컴포넌트 */}
      <StepList steps={recipe.steps} />

      {/* 해시태그 */}
      {recipe.hashtags && recipe.hashtags.length > 0 && (
        <div className="flex flex-wrap gap-2 mb-10">
          {recipe.hashtags.map((tag, idx) => (
            <span key={idx} className="px-3 py-1 bg-gray-100 dark:bg-zinc-700 text-gray-600 dark:text-gray-300 text-sm font-medium rounded-full">
              #{tag}
            </span>
          ))}
        </div>
      )}

      {/* 좋아요 및 소셜 액션 버튼 영역 */}
      <div className="flex justify-center items-center mt-12 mb-4 border-t border-gray-200 dark:border-zinc-700 pt-10">
        <RecipeLikeButton key={recipeId} recipeId={recipeId} recipe={recipe} />
      </div>

    </div>
  );
}

export default RecipeDetailPage;
