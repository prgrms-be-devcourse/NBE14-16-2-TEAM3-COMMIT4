// 백엔드 공통 응답 형식. 실패 응답은 API 명세 0-4를 따른다.

export type ApiResponse<T> = {
  success: true;
  data: T;
};

export type FieldError = {
  field: string;
  reason: string;
};

/** 실패 응답. `details`와 `fieldErrors`는 값이 있을 때만 온다. */
export type ErrorResponse = {
  error: {
    code: string;
    message: string;
    details?: Record<string, unknown>;
    fieldErrors?: FieldError[];
  };
};

export type CursorPageResponse<T> = {
  items: T[];
  nextCursor: string | null;
  hasNext: boolean;
};
