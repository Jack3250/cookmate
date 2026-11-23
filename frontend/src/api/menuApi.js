import client from './axiosConfig';

/**
 * 전체 사용 가능한 메뉴 목록 조회 API
 * @param {AbortSignal} [signal] 메뉴 조회 취소 신호
 * @returns {Promise<Array>} 전체 메뉴 목록
 */
export const selectMenuList = async (signal) => {
  const response = await client.get('/menu/list', { signal });
  return response.data;
};
