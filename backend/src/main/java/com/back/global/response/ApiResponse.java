package com.back.global.response;

/**
 * 성공 응답의 공통 형식. 실패는 {@link ErrorResponse}, 본문이 없는 성공은 204로 응답한다.
 *
 * <p>필드는 노션 API 명세서를 확인하기 전의 임시안이다.
 */
public record ApiResponse<T>(boolean success, T data) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data);
    }
}
