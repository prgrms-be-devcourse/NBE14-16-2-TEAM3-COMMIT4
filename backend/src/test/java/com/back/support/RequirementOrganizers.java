package com.back.support;

import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.config.AiProperties;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.ai.repository.AiCallLogRepository;
import com.back.domain.ai.service.AiCallService;
import com.back.domain.ai.service.AiUsageService;
import com.back.domain.posting.crawl.PostingBodyReader;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.posting.repository.PostingRequirementSkillRepository;
import com.back.domain.posting.requirement.RequirementCopier;
import com.back.domain.posting.requirement.RequirementOrganizer;
import com.back.domain.posting.requirement.RequirementProperties;
import com.back.domain.reference.repository.SkillRepository;
import com.back.domain.reference.repository.TalentTagRepository;
import com.back.domain.user.repository.UserRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 가짜 AI 를 끼운 요건 정리기를 만든다. */
@TestComponent
public class RequirementOrganizers {

    @Autowired
    private AiCallLogRepository aiCallLogRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Validator validator;

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private PostingRequirementRepository requirementRepository;

    @Autowired
    private PostingRequirementSkillRepository requirementSkillRepository;

    @Autowired
    private SkillRepository skillRepository;

    @Autowired
    private TalentTagRepository talentTagRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private RequirementCopier requirementCopier;

    @Autowired
    private ApplicationEventPublisher events;

    public RequirementOrganizer organizer(
            AiClient aiClient, boolean realPostingsEnabled, PostingBodyReader bodyReader) {
        return organizer(aiClient, realPostingsEnabled, Integer.MAX_VALUE, bodyReader);
    }

    public RequirementOrganizer organizer(
            AiClient aiClient, boolean realPostingsEnabled, int collectedDailyCap, PostingBodyReader bodyReader) {
        Clock clock = Clock.system(ZoneId.of("Asia/Seoul"));
        AiProperties properties = new AiProperties(
                Map.of(AiCallType.BASE_REVIEW, 3, AiCallType.ANALYSIS, 5), null, Duration.ofSeconds(5), true);
        AiCallService aiCallService = new AiCallService(
                aiClient,
                new AiUsageService(aiCallLogRepository, userRepository, properties, clock),
                aiCallLogRepository,
                transaction,
                objectMapper,
                validator,
                properties,
                clock,
                new SimpleMeterRegistry());
        return new RequirementOrganizer(
                aiClient,
                aiCallService,
                new RequirementProperties(realPostingsEnabled, collectedDailyCap),
                bodyReader,
                requirementCopier,
                aiCallLogRepository,
                clock,
                jobPostingRepository,
                requirementRepository,
                requirementSkillRepository,
                skillRepository,
                talentTagRepository,
                transaction,
                entityManager,
                redis,
                events);
    }
}
