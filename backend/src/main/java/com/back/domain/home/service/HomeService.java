package com.back.domain.home.service;

import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.service.ApplicationQueryService;
import com.back.domain.career.dto.CareerProfileResponse;
import com.back.domain.career.service.CareerProfileService;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.DocumentRepository;
import com.back.domain.home.dto.HomeResponse;
import com.back.domain.home.dto.HomeResponse.BlockedReason;
import com.back.domain.home.dto.HomeResponse.Day;
import com.back.domain.home.dto.HomeResponse.DayItem;
import com.back.domain.home.dto.HomeResponse.Headline;
import com.back.domain.home.dto.HomeResponse.NextItem;
import com.back.domain.home.dto.HomeResponse.Onboarding;
import com.back.domain.home.dto.HomeResponse.Recommendations;
import com.back.domain.home.dto.HomeResponse.Step;
import com.back.domain.home.dto.HomeResponse.StepKey;
import com.back.domain.home.dto.HomeResponse.Summary;
import com.back.domain.home.dto.HomeResponse.UnavailableReason;
import com.back.domain.home.dto.HomeResponse.UpcomingItem;
import com.back.domain.posting.dto.PostingSummaryResponse;
import com.back.domain.posting.dto.PostingView;
import com.back.domain.posting.repository.PostingDeadline;
import com.back.domain.posting.repository.PostingQueryRepository;
import com.back.domain.posting.service.PostingQueryService;
import com.back.domain.reference.dto.ReferenceResponse;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.schedule.dto.CalendarLayer;
import com.back.domain.schedule.dto.CalendarResponse.Event;
import com.back.domain.schedule.dto.CalendarResponse.EventType;
import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.repository.ScheduleRepository;
import com.back.domain.schedule.service.CalendarService;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class HomeService {

    private static final int DAYS = 7;
    private static final int UPCOMING_LIMIT = 5;
    private static final int RECOMMENDATION_LIMIT = 4;
    private static final int CONDITION_NAME_LIMIT = 2;
    private static final Set<ApplicationStatus> FINISHED =
            EnumSet.of(ApplicationStatus.FINAL_PASSED, ApplicationStatus.REJECTED);

    private final ApplicationQueryService applicationQueryService;
    private final UserRepository userRepository;
    private final DocumentRepository documentRepository;
    private final BaseDocumentRepository baseDocumentRepository;
    private final CareerProfileService careerProfileService;
    private final PostingQueryService postingQueryService;
    private final ScheduleRepository scheduleRepository;
    private final PostingQueryRepository postingQueryRepository;
    private final Clock clock;

    public HomeResponse getHome(Long userId) {
        User user = userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TOKEN));
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        LocalDate lastDay = today.plusDays(DAYS - 1);
        List<Schedule> schedules = scheduleRepository.findBetween(userId, today, lastDay);
        List<PostingDeadline> deadlines =
                postingQueryRepository.findDeadlines(userId, today, lastDay, Set.of(PostingView.SAVED));
        List<Event> events = Stream.concat(
                        schedules.stream()
                                .filter(schedule -> !FINISHED.contains(
                                        schedule.getApplication().getStatus()))
                                // 홈은 겹침을 보여 주지 않는다
                                .map(schedule -> Event.from(schedule, null)),
                        deadlines.stream()
                                .filter(deadline -> !FINISHED.contains(deadline.applicationStatus()))
                                .map(deadline -> Event.of(deadline, CalendarLayer.MY)))
                .sorted(CalendarService.BY_TIME)
                .toList();
        Map<ApplicationStatus, Long> statusCounts = applicationQueryService.countByStatus(userId);
        Set<DocType> documentTypes = documentRepository.countByType(userId).stream()
                .map(DocumentRepository.TypeCount::getDocType)
                .collect(Collectors.toSet());
        boolean hasApplication = statusCounts.values().stream().anyMatch(count -> count > 0);
        boolean profileFilled = careerProfileService.isFilled(userId);
        return new HomeResponse(
                user.getNickname(),
                documentTypes.isEmpty() && !hasApplication,
                headline(events, now),
                onboarding(userId, documentTypes, profileFilled, hasApplication),
                summary(statusCounts, schedules, deadlines),
                week(today, events, deadlines),
                events.stream().limit(UPCOMING_LIMIT).map(UpcomingItem::from).toList(),
                statusCounts,
                recommendations(userId, today, profileFilled));
    }

    private static List<Day> week(LocalDate today, List<Event> events, List<PostingDeadline> deadlines) {
        Map<Long, String> companyNames = deadlines.stream()
                .collect(Collectors.toMap(PostingDeadline::applicationId, PostingDeadline::companyName));
        return today.datesUntil(today.plusDays(DAYS))
                .map(date -> Day.of(
                        date,
                        date.equals(today),
                        events.stream()
                                .filter(event -> event.date().equals(date))
                                .map(event -> DayItem.of(
                                        event,
                                        event.type() == EventType.DEADLINE
                                                ? companyNames.get(event.applicationId()) + " 마감"
                                                : event.title()))
                                .toList()))
                .toList();
    }

    private Onboarding onboarding(
            Long userId, Set<DocType> documentTypes, boolean profileFilled, boolean hasApplication) {
        List<Step> steps = List.of(
                new Step(StepKey.UPLOAD_RESUME, documentTypes.contains(DocType.RESUME), null),
                new Step(StepKey.CAREER_PROFILE, profileFilled, null),
                new Step(StepKey.SAVE_POSTING, hasApplication, null),
                new Step(
                        StepKey.ADD_SCHEDULE,
                        scheduleRepository.existsByApplicationUserId(userId),
                        hasApplication ? null : BlockedReason.NO_SAVED_POSTING));
        return new Onboarding(documentTypes.isEmpty() || !hasApplication, steps, (int)
                steps.stream().filter(Step::done).count());
    }

    private Recommendations recommendations(Long userId, LocalDate today, boolean profileFilled) {
        if (!profileFilled) {
            return new Recommendations(null, List.of(), UnavailableReason.CAREER_PROFILE_REQUIRED);
        }
        if (baseDocumentRepository.findVersionId(userId, DocType.RESUME).isEmpty()) {
            return new Recommendations(null, List.of(), UnavailableReason.BASE_RESUME_REQUIRED);
        }
        List<PostingSummaryResponse> items = postingQueryService.summarize(
                userId, postingQueryRepository.findRecommended(userId, today, RECOMMENDATION_LIMIT));
        return new Recommendations(
                conditionText(careerProfileService.get(userId)),
                items,
                items.isEmpty() ? UnavailableReason.NO_RECOMMENDATIONS : null);
    }

    private static String conditionText(CareerProfileResponse profile) {
        String jobCategories = shorten(
                profile.jobCategories().stream().map(JobCategory::getLabel).toList());
        String career = profile.careerYears() == 0 ? "신입" : "경력 " + profile.careerYears() + "년";
        String regions =
                shorten(profile.regions().stream().map(ReferenceResponse::name).toList());
        return Stream.of(jobCategories, career, regions)
                .filter(part -> !part.isEmpty())
                .collect(Collectors.joining(" · "));
    }

    private static String shorten(List<String> names) {
        String shown = names.stream().limit(CONDITION_NAME_LIMIT).collect(Collectors.joining(", "));
        int hidden = names.size() - CONDITION_NAME_LIMIT;
        return hidden > 0 ? shown + " 외 " + hidden + "개" : shown;
    }

    private static Summary summary(
            Map<ApplicationStatus, Long> statusCounts,
            List<Schedule> schedulesIncludingFinished,
            List<PostingDeadline> deadlines) {
        return new Summary(
                statusCounts.get(ApplicationStatus.PREPARING),
                statusCounts.get(ApplicationStatus.APPLIED)
                        + statusCounts.get(ApplicationStatus.DOC_PASSED)
                        + statusCounts.get(ApplicationStatus.INTERVIEW),
                deadlines.stream()
                        .filter(deadline -> deadline.applicationStatus() == ApplicationStatus.PREPARING)
                        .count(),
                schedulesIncludingFinished.size());
    }

    private static Headline headline(List<Event> events, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        Event latestStarted = events.isEmpty() ? null : events.getLast();
        Event next = events.stream()
                .filter(event -> !hasStarted(event, now))
                .findFirst()
                .orElse(latestStarted);
        return new Headline(next == null ? null : NextItem.from(next), events.size(), (int)
                events.stream().filter(event -> event.date().equals(today)).count());
    }

    private static boolean hasStarted(Event event, LocalDateTime now) {
        return event.date().equals(now.toLocalDate())
                && event.startTime() != null
                && event.startTime().isBefore(now.toLocalTime());
    }
}
