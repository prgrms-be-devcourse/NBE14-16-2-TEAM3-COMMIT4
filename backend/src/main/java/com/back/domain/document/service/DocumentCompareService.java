package com.back.domain.document.service;

import com.back.domain.document.dto.CompareMode;
import com.back.domain.document.dto.VersionCompareResponse;
import com.back.domain.document.dto.VersionCompareResponse.Line;
import com.back.domain.document.dto.VersionCompareResponse.LineType;
import com.back.domain.document.entity.ExtractStatus;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.VersionTextInfo;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 버전 비교 (명세 3-10).
 *
 * <p>일부러 {@code @Transactional} 을 붙이지 않는다. 조회마다 DB 연결을 바로 돌려주고, 오래 걸릴 수 있는 비교는 연결 없이 한다.
 */
@Service
@RequiredArgsConstructor
public class DocumentCompareService {

    /** 버전 하나의 한도. 작은 파일에서도 글이 아주 길게 나올 수 있어서 파일 크기 대신 글자와 줄(빈 줄 빼고)을 센다. */
    static final int MAX_TEXT_LENGTH = 200_000;

    static final int MAX_LINES = 10_000;

    /** CHANGES 에서 바뀐 줄의 앞뒤로 함께 보여 줄 줄 수. */
    private static final int CONTEXT_LINES = 2;

    /**
     * 본문을 읽고 비교하는 일은 한 번에 2개까지만 한다. 나머지는 차례를 기다린다. 힙 256MB 서버에서 가장 긴 문서를 200명이 한꺼번에
     * 비교하면 이것 없이는 메모리가 모자란다. 하나가 보통 0.1초 안에 끝나서 기다리는 시간은 짧다.
     */
    private static final int MAX_CONCURRENT = 2;

    /** 자모로 풀린 한글 한 글자: 첫소리, 가운뎃소리, 있으면 받침. */
    private static final Pattern HANGUL_JAMO = Pattern.compile("[\u1100-\u1112][\u1161-\u1175][\u11A8-\u11C2]?");

    private final Semaphore slots = new Semaphore(MAX_CONCURRENT, true);
    private final DocumentVersionRepository documentVersionRepository;

    public VersionCompareResponse compare(Long userId, Long documentId, Long fromId, Long toId, CompareMode mode) {
        List<VersionTextInfo> infos =
                documentVersionRepository.findTextInfos(documentId, userId, List.of(fromId, toId));
        VersionTextInfo from = find(infos, fromId);
        VersionTextInfo to = find(infos, toId);
        rejectIfAny(infos, info -> info.extractStatus() == ExtractStatus.FAILED, ErrorCode.TEXT_NOT_EXTRACTED);
        // 너무 긴 본문은 서버로 가져오지도 않는다
        rejectIfAny(infos, info -> info.textLength() > MAX_TEXT_LENGTH, ErrorCode.COMPARE_TOO_LARGE);

        List<Line> lines;
        slots.acquireUninterruptibly();
        try {
            lines = readAndDiff(infos, fromId, toId);
        } finally {
            slots.release();
        }
        return new VersionCompareResponse(
                new VersionCompareResponse.Version(from.id(), from.versionNo()),
                new VersionCompareResponse.Version(to.id(), to.versionNo()),
                mode == CompareMode.FULL ? lines : onlyChanges(lines));
    }

    private List<Line> readAndDiff(List<VersionTextInfo> infos, Long fromId, Long toId) {
        List<String> fromLines = readLines(fromId);
        List<String> toLines = readLines(toId);
        rejectIfAny(
                infos,
                info -> (info.id().equals(fromId) ? fromLines : toLines).size() > MAX_LINES,
                ErrorCode.COMPARE_TOO_LARGE);

        return LineDiff.diff(fromLines, toLines);
    }

    private static VersionTextInfo find(List<VersionTextInfo> infos, Long versionId) {
        return infos.stream()
                .filter(info -> info.id().equals(versionId))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private static void rejectIfAny(
            List<VersionTextInfo> infos, Predicate<VersionTextInfo> rejected, ErrorCode errorCode) {
        List<Long> versionIds =
                infos.stream().filter(rejected).map(VersionTextInfo::id).toList();
        if (!versionIds.isEmpty()) {
            throw new BusinessException(errorCode, Map.of("versionIds", versionIds));
        }
    }

    /**
     * 앞뒤 공백을 떼고 빈 줄을 뺀 줄들. 한도를 넘으면 하나 더까지만 읽고 멈춘다.
     *
     * <p>한글이 자모로 풀린 글(NFD)도 같은 글로 보이게 합친 글자(NFC)로 맞춘다. 줄 수는 바뀌지 않는다. 글 전체를 한 번에 바꾸지
     * 않는 까닭은, 글자에 붙는 기호를 길게 이은 글에서 시간이 길이의 제곱으로 늘기 때문이다.
     */
    private List<String> readLines(Long versionId) {
        Optional<String> text = documentVersionRepository.findExtractedText(versionId);
        return text.map(value -> HANGUL_JAMO
                        .matcher(value)
                        .replaceAll(jamo -> Normalizer.normalize(jamo.group(), Normalizer.Form.NFC)))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND)) // 그 사이 지워진 버전
                .lines()
                .map(DocumentCompareService::trim)
                .filter(line -> !line.isEmpty())
                .limit(MAX_LINES + 1L)
                .toList();
    }

    /** strip() 은 HTML 과 Word 에 흔한 줄 바꿈 없는 공백(&nbsp;)을 떼지 않아서 직접 뗀다. */
    private static String trim(String line) {
        int start = 0;
        int end = line.length();
        while (start < end && isSpace(line.charAt(start))) {
            start++;
        }
        while (start < end && isSpace(line.charAt(end - 1))) {
            end--;
        }
        return line.substring(start, end);
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /** 바뀐 줄과 앞뒤 2줄만 남기고, 뺀 곳에는 몇 줄을 뺐는지 넣는다. */
    private static List<Line> onlyChanges(List<Line> lines) {
        List<Line> result = new ArrayList<>();
        int shownUntil = 0; // 여기 앞까지는 넣었거나 건너뛰었다
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).type() == LineType.SAME) {
                continue;
            }
            int start = Math.max(shownUntil, i - CONTEXT_LINES);
            addSkipped(result, start - shownUntil);
            int end = Math.min(lines.size(), i + CONTEXT_LINES + 1);
            result.addAll(lines.subList(start, end));
            shownUntil = end;
        }
        addSkipped(result, lines.size() - shownUntil);
        return result;
    }

    private static void addSkipped(List<Line> result, int count) {
        if (count > 0) {
            result.add(Line.skipped(count));
        }
    }
}
