package com.back.domain.schedule.repository;

import com.back.domain.schedule.entity.Schedule;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ScheduleRepository extends JpaRepository<Schedule, Long> {

    @Query("""
            select s from Schedule s
            where s.application.id = :applicationId
            order by s.date, s.startTime nulls last, s.id
            """)
    List<Schedule> findByApplicationId(Long applicationId);

    @Query("""
            select s from Schedule s join fetch s.application a
            where a.userId = :userId and s.date between :from and :to
            order by s.id
            """)
    List<Schedule> findBetween(Long userId, LocalDate from, LocalDate to);

    boolean existsByApplicationUserId(Long userId);

    @Query("""
            select s from Schedule s join fetch s.application a
            where s.date in :dates
              and s.updatedAt < :before
              and a.status not in (FINAL_PASSED, REJECTED)
            order by s.id
            """)
    List<Schedule> findAlertTargets(Collection<LocalDate> dates, LocalDateTime before);

    Optional<Schedule> findByIdAndApplicationUserId(Long id, Long userId);

    @Modifying
    @Query("delete from Schedule s where s.id = :id and s.application.userId = :userId")
    int deleteByIdAndUserId(Long id, Long userId);

    // 겹침 기준. 저장 응답과 조회의 겹침 표시가 함께 쓴다
    String OVERLAPPING_PAIRS = """
            from Schedule mine
            join Schedule other on other.date = mine.date and other.id <> mine.id
            where other.application.userId = mine.application.userId
              and (other.startTime = mine.startTime
                   or (other.startTime < coalesce(mine.endTime, mine.startTime)
                       and mine.startTime < coalesce(other.endTime, other.startTime)))
            """;

    @Query("select other " + OVERLAPPING_PAIRS + " and mine.id = :scheduleId order by other.startTime, other.id")
    List<Schedule> findOverlaps(Long scheduleId);

    @Query("select distinct mine.id " + OVERLAPPING_PAIRS + " and mine.id in :scheduleIds")
    Set<Long> findOverlappingIdsIn(Collection<Long> scheduleIds);

    default Set<Long> findOverlappingIds(List<Schedule> schedules) {
        return schedules.isEmpty()
                ? Set.of()
                : findOverlappingIdsIn(schedules.stream().map(Schedule::getId).toList());
    }
}
