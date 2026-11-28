import { useRef, useState } from 'react';
import { gfnToast } from '../utils/toastUtils';

/**
 * 토글 응답이 도착하면 현재 회원의 상태와 표시 건수를 갱신한다.
 * 대상이 바뀔 때 호출 컴포넌트의 key로 초기 상세 상태를 다시 적용한다.
 */
export function useLike({ initialIsLiked, initialLikeCnt, toggleApi, targetName = '해당 항목' }) {
  const [like, setLike] = useState({ isLiked: initialIsLiked ?? false, likeCnt: initialLikeCnt ?? 0 });
  const [pending, setPending] = useState(false);
  const inFlight = useRef(false);

  const handleLikeClick = async () => {
    if (inFlight.current) return;
    inFlight.current = true;
    setPending(true);

    try {
      const serverStatus = await toggleApi();
      setLike(previous => ({
        isLiked: serverStatus,
        likeCnt: previous.isLiked === serverStatus
          ? previous.likeCnt
          : Math.max(0, previous.likeCnt + (serverStatus ? 1 : -1)),
      }));
      if (serverStatus) gfnToast('like.success', [targetName]);
    } catch (error) {
      if (error.response?.status === 401) gfnToast('auth.login.required');
      else gfnToast('sys.process.error', ['좋아요']);
    } finally {
      inFlight.current = false;
      setPending(false);
    }
  };

  return { ...like, pending, handleLikeClick };
}
