package com.back.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.back.domain.document.dto.VersionCompareResponse.Line;
import com.back.domain.document.dto.VersionCompareResponse.LineType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LineDiffTest {

    /** 보통 1초도 안 걸린다. 느린 CI 에서도 흔들리지 않게 넉넉히 둔다. */
    private static final Duration LIMIT = Duration.ofSeconds(10);

    /** 비교 한도(1만 줄)보다 일부러 길게 둔다. 1만 줄은 느린 방법으로도 1초쯤이라 느려진 것을 잡지 못한다. */
    private static final int LONG_TEXT_LINES = 50_000;

    private final Random random = new Random(9);

    @Test
    @DisplayName("바뀐 줄은 뺀 줄 다음에 더한 줄로 나온다")
    void changedLine() {
        assertThat(LineDiff.diff(List.of("경력", "인턴 3개월", "학력"), List.of("경력", "인턴 6개월", "학력", "자격증")))
                .containsExactly(
                        Line.of(LineType.SAME, "경력"),
                        Line.of(LineType.REMOVED, "인턴 3개월"),
                        Line.of(LineType.ADDED, "인턴 6개월"),
                        Line.of(LineType.SAME, "학력"),
                        Line.of(LineType.ADDED, "자격증"));
    }

    @Test
    @DisplayName("한쪽이나 양쪽이 비어 있어도 된다")
    void empty() {
        assertThat(LineDiff.diff(List.of(), List.of())).isEmpty();
        assertThat(LineDiff.diff(List.of("a"), List.of())).containsExactly(Line.of(LineType.REMOVED, "a"));
        assertThat(LineDiff.diff(List.of(), List.of("a"))).containsExactly(Line.of(LineType.ADDED, "a"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 1_000})
    @DisplayName("무작위 글 5000쌍: 결과로 옛 글과 새 글을 되살릴 수 있고, 중간에 끊지 않으면 같은 줄이 가장 많다")
    void randomTexts(int maxEdits) {
        for (int round = 0; round < 5_000; round++) {
            List<String> before = randomLines(random.nextInt(25), 1 + random.nextInt(12));
            List<String> after = randomLines(random.nextInt(25), 1 + random.nextInt(12));

            List<Line> result = LineDiff.diff(before, after, maxEdits);

            assertRestorable(result, before, after);
            if (maxEdits == 1_000) {
                assertThat(result.stream().filter(line -> line.type() == LineType.SAME))
                        .hasSize(longestCommon(before, after));
            }
        }
    }

    @Test
    @DisplayName("5만 줄이 모두 다른 글도 금방 끝난다")
    void allDifferent() {
        assertFast(uniqueLines("옛 줄 "), uniqueLines("새 줄 "));
    }

    @Test
    @DisplayName("5만 줄의 순서만 섞은 글도 금방 끝난다")
    void shuffled() {
        List<String> after = new ArrayList<>(uniqueLines("줄 "));
        Collections.shuffle(after, random);
        assertFast(uniqueLines("줄 "), after);
    }

    @Test
    @DisplayName("같은 줄이 계속 반복되는 5만 줄짜리 글도 금방 끝난다")
    void repeated() {
        assertFast(randomLines(LONG_TEXT_LINES, 3), randomLines(LONG_TEXT_LINES, 3));
    }

    private static void assertFast(List<String> before, List<String> after) {
        assertRestorable(assertTimeoutPreemptively(LIMIT, () -> LineDiff.diff(before, after)), before, after);
    }

    /** SAME 과 REMOVED 는 옛 글, SAME 과 ADDED 는 새 글이어야 한다. */
    private static void assertRestorable(List<Line> result, List<String> before, List<String> after) {
        // 실패했을 때 5만 줄을 출력하지 않게 참인지만 본다
        assertThat(textsWithout(LineType.ADDED, result).equals(before)).isTrue();
        assertThat(textsWithout(LineType.REMOVED, result).equals(after)).isTrue();
    }

    private static List<String> textsWithout(LineType type, List<Line> lines) {
        return lines.stream()
                .filter(line -> line.type() != type)
                .map(Line::text)
                .toList();
    }

    private static List<String> uniqueLines(String prefix) {
        return IntStream.range(0, LONG_TEXT_LINES).mapToObj(i -> prefix + i).toList();
    }

    private List<String> randomLines(int size, int kinds) {
        return IntStream.range(0, size)
                .mapToObj(i -> "줄 " + random.nextInt(kinds))
                .toList();
    }

    /** 가장 단순한 방법으로 구한 정답. 표를 모두 채우므로 짧은 글에만 쓴다. */
    private static int longestCommon(List<String> before, List<String> after) {
        int[][] table = new int[before.size() + 1][after.size() + 1];
        for (int i = 1; i <= before.size(); i++) {
            for (int j = 1; j <= after.size(); j++) {
                table[i][j] = before.get(i - 1).equals(after.get(j - 1))
                        ? table[i - 1][j - 1] + 1
                        : Math.max(table[i - 1][j], table[i][j - 1]);
            }
        }
        return table[before.size()][after.size()];
    }
}
