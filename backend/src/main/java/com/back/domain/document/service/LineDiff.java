package com.back.domain.document.service;

import com.back.domain.document.dto.VersionCompareResponse.Line;
import com.back.domain.document.dto.VersionCompareResponse.LineType;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * 두 글을 줄 단위로 비교한다. git diff 와 같은 Myers 방법이다.
 *
 * <p>SAME 과 REMOVED 를 이으면 옛 글, SAME 과 ADDED 를 이으면 새 글이 된다. 이것은 항상 맞다.
 *
 * <p>아주 많이 바뀐 긴 글에서도 느려지지 않게 두 가지를 한다. 한쪽에만 있는 줄은 먼저 빼고, 바뀐 줄이 MAX_EDITS 를 넘으면 거기까지
 * 확정하고 새로 시작한다. 그래서 시간은 줄 수에 비례하고 메모리는 몇 MB 로 묶인다. 대신 이때는 SAME 이 될 수 있는 줄 일부가 REMOVED 와
 * ADDED 로 나올 수 있다.
 */
final class LineDiff {

    private static final int MAX_EDITS = 1_000;

    private LineDiff() {}

    static List<Line> diff(List<String> before, List<String> after) {
        return diff(before, after, MAX_EDITS);
    }

    /** 테스트에서 maxEdits 를 작게 줄 때 쓴다. 1 이상이어야 한다. */
    static List<Line> diff(List<String> before, List<String> after, int maxEdits) {
        BitSet sameBefore = new BitSet(before.size());
        BitSet sameAfter = new BitSet(after.size());
        markSame(before, after, maxEdits, sameBefore, sameAfter);

        List<Line> lines = new ArrayList<>(before.size() + after.size() - sameBefore.cardinality());
        int i = 0;
        int j = 0;
        while (i < before.size() || j < after.size()) {
            if (i < before.size() && !sameBefore.get(i)) {
                lines.add(Line.of(LineType.REMOVED, before.get(i++)));
            } else if (j < after.size() && !sameAfter.get(j)) {
                lines.add(Line.of(LineType.ADDED, after.get(j++)));
            } else {
                lines.add(Line.of(LineType.SAME, after.get(j++)));
                i++;
            }
        }
        return lines;
    }

    /** 서로 짝이 된 줄을 표시한다. 두 표시의 개수는 같고, 앞에서부터 차례로 짝이다. */
    private static void markSame(
            List<String> before, List<String> after, int maxEdits, BitSet sameBefore, BitSet sameAfter) {
        // 같은 줄에는 같은 번호를 붙여서 글자 대신 숫자를 비교한다
        Map<String, Integer> numbers = new HashMap<>();
        int[] beforeNumbers = toNumbers(before, numbers);
        int[] afterNumbers = toNumbers(after, numbers);
        // 한쪽에만 있는 줄은 SAME 이 될 수 없으니 뺀다. 남은 줄의 원래 자리를 들고 있는다
        int[] a = positionsIn(beforeNumbers, afterNumbers);
        int[] b = positionsIn(afterNumbers, beforeNumbers);

        int startA = 0;
        int startB = 0;
        while (startA < a.length && startB < b.length) {
            int sizeA = a.length - startA;
            int sizeB = b.length - startB;
            // reached.get(d)[i]: d 번 고쳐서 대각선 k = x - y = 2i - d 위로 가장 멀리 간 x (옛 글에서 지난 줄 수)
            List<int[]> reached = new ArrayList<>();
            int bestX = 0;
            int bestI = 0;
            int bestD = 0;
            boolean finished = false;
            for (int d = 0; d <= maxEdits && !finished; d++) {
                int[] current = new int[d + 1];
                int farthest = -1;
                for (int i = 0; i <= d; i++) {
                    int x = startX(reached, d, i);
                    int y = x - (2 * i - d);
                    while (x < sizeA && y < sizeB && beforeNumbers[a[startA + x]] == afterNumbers[b[startB + y]]) {
                        x++;
                        y++;
                    }
                    current[i] = x;
                    if (x <= sizeA && y <= sizeB && x + y > farthest) {
                        farthest = x + y;
                        bestX = x;
                        bestI = i;
                        bestD = d;
                    }
                }
                reached.add(current);
                finished = farthest == sizeA + sizeB;
            }

            // 가장 멀리 간 곳에서 거꾸로 돌아오며, 고치지 않고 지나온 줄을 SAME 으로 표시한다
            int x = bestX;
            int i = bestI;
            for (int d = bestD; d >= 0; d--) {
                int startX = startX(reached, d, i);
                int k = 2 * i - d;
                for (int same = startX; same < x; same++) {
                    sameBefore.set(a[startA + same]);
                    sameAfter.set(b[startB + same - k]);
                }
                if (d > 0) {
                    int[] previous = reached.get(d - 1);
                    if (i == d || previous[i] != startX) {
                        i--; // 옛 글의 줄을 빼고 온 길
                    }
                    x = previous[i];
                }
            }
            startA += bestX;
            startB += bestX - (2 * bestI - bestD);
        }
    }

    /** d 번째로 고친 직후의 x. 새 글의 줄을 더하면(같은 i) 그대로이고, 옛 글의 줄을 빼면(i - 1) 하나 늘어난다. */
    private static int startX(List<int[]> reached, int d, int i) {
        if (d == 0) {
            return 0;
        }
        int[] previous = reached.get(d - 1);
        int added = i < d ? previous[i] : -1;
        int removed = i > 0 ? previous[i - 1] + 1 : -1;
        return Math.max(added, removed);
    }

    private static int[] toNumbers(List<String> lines, Map<String, Integer> numbers) {
        return lines.stream()
                .mapToInt(line -> {
                    Integer next = numbers.size();
                    Integer existing = numbers.putIfAbsent(line, next);
                    return existing == null ? next : existing;
                })
                .toArray();
    }

    /** lines 가운데 other 에도 있는 줄의 자리. */
    private static int[] positionsIn(int[] lines, int[] other) {
        BitSet exists = new BitSet();
        for (int number : other) {
            exists.set(number);
        }
        return IntStream.range(0, lines.length)
                .filter(position -> exists.get(lines[position]))
                .toArray();
    }
}
