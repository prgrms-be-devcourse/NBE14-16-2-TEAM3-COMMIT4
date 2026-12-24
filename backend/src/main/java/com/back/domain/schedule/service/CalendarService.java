package com.back.domain.schedule.service;

import com.back.domain.posting.repository.PostingQueryRepository;
import com.back.domain.schedule.dto.CalendarLayer;
import com.back.domain.schedule.dto.CalendarResponse;
import com.back.domain.schedule.dto.CalendarResponse.Event;
import com.back.domain.schedule.repository.ScheduleRepository;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CalendarService {

    private static final Comparator<Event> BY_TIME = Comparator.comparing(Event::date)
            .thenComparing(Event::startTime, Comparator.nullsLast(Comparator.naturalOrder()));

    private final ScheduleRepository scheduleRepository;
    private final PostingQueryRepository postingQueryRepository;

    public CalendarResponse getEvents(Long userId, LocalDate from, LocalDate to) {
        return new CalendarResponse(Stream.concat(
                        scheduleRepository.findBetween(userId, from, to).stream()
                                .map(Event::from),
                        postingQueryRepository.findDeadlines(userId, from, to).stream()
                                .map(deadline -> Event.of(deadline, CalendarLayer.MY)))
                .sorted(BY_TIME)
                .toList());
    }
}
