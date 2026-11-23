import client from './axiosConfig';

/**
 * 로그인 API
 * @param {Object} loginData 로그인 정보(아이디, 비밀번호)
 * @returns {Promise<Object>} 응답 데이터
 */
export const loginApi = async (loginData) => {
  const response = await client.post('/users/login', loginData);
  return response.data;
};

/**
 * 로그아웃 API
 * @returns {Promise<void>}
 */
export const logoutApi = async () => {
  await client.post('/users/logout');
};

/**
 * 회원가입 API
 * @param {FormData} formData 회원가입 폼 데이터 (프로필 이미지 포함)
 * @returns {Promise<Object>} 응답 데이터
 */
export const registerApi = async (formData) => {
  const response = await client.post('/users/regist', formData, {
    headers: {
      'Content-Type': 'multipart/form-data',
    },
  });
  return response.data;
};

/**
 * 아이디 중복 확인 API
 * @param {string} loginId 확인할 아이디
 * @returns {Promise<boolean>} 사용 가능 여부
 */
export const checkIdApi = async (loginId) => {
  const response = await client.get('/users/check-id', {
    params: { loginId },
  });
  return response.data;
};

/**
 * 닉네임 중복 확인 API
 * @param {string} nickname 확인할 닉네임
 * @returns {Promise<boolean>} 사용 가능 여부
 */
export const checkNicknameApi = async (nickname) => {
  const response = await client.get('/users/check-nickname', {
    params: { nickname },
  });
  return response.data;
};

/**
 * 이메일 중복 확인 API
 * @param {string} email 확인할 이메일
 * @return {Promise<boolean>} 사용 가능 여부
 */
export const checkEmailApi = async (email) => {
  const response = await client.get('/users/check-email', {
    params: { email },
  });
  return response.data;
};

/**
 * 내 정보 조회 API (세션 복구용)
 * @param {AbortSignal} [signal] 세션 복구 요청 취소 신호
 * @return {Promise<Object>} 현재 로그인된 유저 정보
 */
export const getMeApi = async (signal) => {
  const response = await client.get('/users/me', { signal });
  return response.data;
};

/**
 * 아이디 찾기 API
 * @param {Object} data { userNm, email }
 * @return {Promise<String>} 마스킹된 아이디
 */
export const findIdApi = async (data) => {
  const response = await client.post('/users/find-id', data);
  return response.data;
};

/**
 * 비밀번호 찾기 (임시 발급) API
 * @param {Object} data { loginId, email }
 * @return {Promise<String>} 임시 발급된 비밀번호
 */
export const findPwApi = async (data) => {
  const response = await client.post('/users/find-pw', data);
  return response.data;
};
