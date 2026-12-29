package com.back.domain.schedule.service;

import com.back.domain.posting.dto.PostingView;
import com.back.domain.posting.repository.PostingDeadline;
import com.back.domain.posting.repository.PostingQueryRepository;
import com.back.domain.schedule.dto.CalendarLayer;
import com.back.domain.schedule.dto.CalendarResponse;
import com.back.domain.schedule.dto.CalendarResponse.Event;
import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.repository.ScheduleRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CalendarService {

    private static final int MAX_DAYS = 62;
    public static final Comparator<Event> BY_TIME = Comparator.comparing(Event::date)
            .thenComparing(Event::startTime, Comparator.nullsLast(Comparator.naturalOrder()));

    private final ScheduleRepository scheduleRepository;
    private final PostingQueryRepository postingQueryRepository;

    public CalendarResponse getEvents(Long userId, LocalDate from, LocalDate to, Set<CalendarLayer> layers) {
        if (to.isBefore(from) || to.isAfter(from.plusDays(MAX_DAYS - 1))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "시작일부터 최대 " + MAX_DAYS + "일까지 조회할 수 있습니다.");
        }
        if (layers.contains(null)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "layers에 빈 값을 넣을 수 없습니다.");
        }
        List<Schedule> schedules =
                layers.contains(CalendarLayer.MY) ? scheduleRepository.findBetween(userId, from, to) : List.of();
        Set<Long> overlappingIds = scheduleRepository.findOverlappingIds(schedules);
        Set<PostingView> views =
                layers.stream().map(CalendarLayer::getPostingView).collect(Collectors.toSet());
        return new CalendarResponse(Stream.concat(
                        schedules.stream()
                                .map(schedule -> Event.from(schedule, overlappingIds.contains(schedule.getId()))),
                        postingQueryRepository.findDeadlines(userId, from, to, views).stream()
                                .map(deadline -> Event.of(deadline, layerOf(deadline, layers))))
                .sorted(BY_TIME)
                .toList());
    }

    private static CalendarLayer layerOf(PostingDeadline deadline, Set<CalendarLayer> layers) {
        if (layers.contains(CalendarLayer.MY) && deadline.applicationId() != null) {
            return CalendarLayer.MY;
        }
        if (layers.contains(CalendarLayer.RECOMMENDED) && deadline.recommended()) {
            return CalendarLayer.RECOMMENDED;
        }
        return CalendarLayer.ALL;
    }
}
