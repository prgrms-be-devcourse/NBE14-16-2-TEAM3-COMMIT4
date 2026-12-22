// 백엔드 공통 응답 형식. 필드는 노션 API 명세서를 확인하기 전의 임시안이다.

export type ApiResponse<T> = {
  success: true;
  data: T;
};

export type FieldError = {
  field: string;
  reason: string;
};

export type ErrorResponse = {
  success: false;
  code: string;
  message: string;
  errors?: FieldError[];
};

export type CursorPageResponse<T> = {
  items: T[];
  nextCursor: string | null;
  hasNext: boolean;
};
