package com.back.domain.posting.dto;

import com.back.domain.posting.entity.JobPosting;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/** 목록의 이어 보기 위치. 마지막으로 준 공고의 "마감일_id" 이고, 상시 채용은 마감일이 비어 "_id" 다. */
public record PostingCursor(LocalDate deadline, long id) {

    public static PostingCursor parse(String cursor) {
        int separator = cursor.indexOf('_');
        if (separator < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        try {
            String value = cursor.substring(0, separator);
            LocalDate deadline = value.isEmpty() ? null : LocalDate.parse(value);
            // MySQL DATE 가 지원하는 범위(1000~9999년) 밖의 날짜는 조회에서 500 이 된다.
            if (deadline != null && (deadline.getYear() < 1000 || deadline.getYear() > 9999)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            return new PostingCursor(deadline, Long.parseLong(cursor.substring(separator + 1)));
        } catch (DateTimeParseException | NumberFormatException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    public static String after(JobPosting posting) {
        LocalDate deadline = posting.getDeadline();
        return (deadline == null ? "" : deadline.toString()) + "_" + posting.getId();
    }
}
