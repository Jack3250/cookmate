const MIB = 1024 * 1024;
const MAX_FILE_BYTES = 2 * MIB;
const MAX_FILES = 10;
const MAX_FILES_BYTES = 20 * MIB;
const MAX_MULTIPART_BYTES = 25 * MIB;

export const IMAGE_FILE_ACCEPT = '.jpg,.jpeg,.png,.gif';
export const FILE_UPLOAD_HINT = 'JPG, JPEG, PNG, GIF · 개당 2MiB · 최대 10개, 합계 20MiB · 요청 전체 25MiB';

/**
 * 이미지 선택 시 확장자와 한 파일의 크기를 검사한다.
 * @param {File} file 선택한 파일
 * @returns {string} 오류 안내. 유효하면 빈 문자열
 */
export function imageFileError(file) {
  if (file.size > MAX_FILE_BYTES) return '파일 하나는 2MiB를 초과할 수 없습니다.';
  if (file.size === 0 || !/\.(?:jpe?g|png|gif)$/i.test(file.name)) {
    return 'JPG, JPEG, PNG, GIF 형식의 이미지 파일을 선택해 주세요.';
  }
  return '';
}

/**
 * 대표 이미지와 단계 이미지 및 multipart 전체 전송 크기를 검사한다.
 * @param {FormData} formData 전송할 레시피 multipart
 * @returns {Promise<string>} 오류 안내. 유효하면 빈 문자열
 */
export async function recipeUploadError(formData) {
  const files = [...formData].filter(([name, part]) => name !== 'data' && part instanceof File)
    .map(([, file]) => file);
  if (files.length > MAX_FILES) return '한 요청에 파일을 최대 10개까지 첨부할 수 있습니다.';
  if (files.reduce((total, file) => total + file.size, 0) > MAX_FILES_BYTES) {
    return '첨부 파일 크기의 합계는 20MiB를 초과할 수 없습니다.';
  }
  const fileError = files.map(imageFileError).find(Boolean);
  if (fileError) return fileError;

  const encoded = await new Response(formData).blob();
  return encoded.size > MAX_MULTIPART_BYTES ? 'multipart 전체 요청은 25MiB를 초과할 수 없습니다.' : '';
}
