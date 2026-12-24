package com.back.domain.schedule.repository;

import com.back.domain.schedule.entity.Schedule;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ScheduleRepository extends JpaRepository<Schedule, Long> {

    @Query("""
            select s from Schedule s
            where s.application.id = :applicationId
            order by s.date, s.startTime nulls last, s.id
            """)
    List<Schedule> findByApplicationId(Long applicationId);
}
