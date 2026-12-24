package com.back.domain.document.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** 두 버전을 줄 단위로 비교한 결과 (명세 3-10). */
public record VersionCompareResponse(Version from, Version to, List<Line> lines) {

    public record Version(Long id, int versionNo) {}

    /**
     * 결과 한 줄.
     *
     * @param text SKIPPED 에는 없다
     * @param count 생략한 줄 수. SKIPPED 에만 있다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Line(LineType type, String text, Integer count) {

        public static Line of(LineType type, String text) {
            return new Line(type, text, null);
        }

        public static Line skipped(int count) {
            return new Line(LineType.SKIPPED, null, count);
        }
    }

    public enum LineType {
        SAME,
        REMOVED,
        ADDED,
        SKIPPED
    }
}
