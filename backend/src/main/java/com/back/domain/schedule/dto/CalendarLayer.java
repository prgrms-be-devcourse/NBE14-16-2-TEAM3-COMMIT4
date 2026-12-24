package com.back.domain.schedule.dto;

import com.back.domain.posting.dto.PostingView;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum CalendarLayer {
    MY(PostingView.SAVED),
    RECOMMENDED(PostingView.RECOMMENDED),
    ALL(PostingView.ALL);

    private final PostingView postingView;
}
