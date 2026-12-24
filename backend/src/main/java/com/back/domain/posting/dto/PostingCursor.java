package com.back.domain.posting.dto;

import com.back.domain.posting.entity.JobPosting;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * 목록의 이어 보기 위치. 마지막으로 준 공고의 "날짜_id" 이고 날짜가 없으면 "_id" 다. 접수 중인 공고의 날짜는 마감일이다. 마감된 공고는
 * 앞에 "c" 를 붙이고 날짜는 마감된 날이다.
 */
public record PostingCursor(boolean closed, LocalDate date, long id) {

    private static final String CLOSED_PREFIX = "c";

    public static PostingCursor parse(String cursor) {
        boolean closed = cursor.startsWith(CLOSED_PREFIX);
        String position = closed ? cursor.substring(CLOSED_PREFIX.length()) : cursor;
        int separator = position.indexOf('_');
        if (separator < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        try {
            String value = position.substring(0, separator);
            LocalDate date = value.isEmpty() ? null : LocalDate.parse(value);
            // MySQL DATE 가 지원하는 범위(1000~9999년) 밖의 날짜는 조회에서 500 이 된다.
            if (date != null && (date.getYear() < 1000 || date.getYear() > 9999)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            return new PostingCursor(closed, date, Long.parseLong(position.substring(separator + 1)));
        } catch (DateTimeParseException | NumberFormatException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    public static String after(JobPosting posting, LocalDate today) {
        boolean closed = !posting.isOpen(today);
        LocalDate date = closed ? posting.closedOn(today) : posting.getDeadline();
        return (closed ? CLOSED_PREFIX : "") + (date == null ? "" : date.toString()) + "_" + posting.getId();
    }
}
