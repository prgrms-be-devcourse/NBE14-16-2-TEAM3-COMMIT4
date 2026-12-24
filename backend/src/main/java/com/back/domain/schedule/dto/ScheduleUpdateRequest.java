package com.back.domain.schedule.dto;

import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.entity.ScheduleKind;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Optional;
import lombok.Getter;

/**
 * 보내지 않은 칸은 null 이다. 비울 수 있는 칸은 Optional 이고, null 을 보내면 빈 Optional 이 된다.
 *
 * <p>record 로 바꾸면 Jackson 이 보내지 않은 칸도 빈 Optional 로 채워서 둘을 구별할 수 없다.
 */
@Getter
public class ScheduleUpdateRequest {

    private ScheduleKind kind;
    private Optional<@Size(max = Schedule.MAX_TITLE_LENGTH, message = "제목은 100자까지 쓸 수 있어요.") String> title;
    private LocalDate date;
    private Optional<LocalTime> startTime;
    private Optional<LocalTime> endTime;
}
