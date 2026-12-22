package com.back.global.response;

import java.util.List;

/**
 * 커서 방식 목록 응답. 다음 목록은 {@code nextCursor}를 넘겨 이어서 받는다.
 *
 * <p>필드는 노션 API 명세서를 확인하기 전의 임시안이다.
 */
public record CursorPageResponse<T>(List<T> items, String nextCursor, boolean hasNext) {

    public static <T> CursorPageResponse<T> of(List<T> items, String nextCursor) {
        return new CursorPageResponse<>(List.copyOf(items), nextCursor, nextCursor != null);
    }

    public static <T> CursorPageResponse<T> last(List<T> items) {
        return of(items, null);
    }
}
