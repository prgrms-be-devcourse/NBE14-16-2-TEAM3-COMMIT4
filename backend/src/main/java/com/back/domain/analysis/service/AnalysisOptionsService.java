package com.back.domain.analysis.service;

import com.back.domain.ai.config.AiProperties;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.ai.service.AiUsageService;
import com.back.domain.analysis.dto.AnalysisOptionsResponse;
import com.back.domain.analysis.dto.AnalysisOptionsResponse.Option;
import com.back.domain.analysis.dto.AnalysisOptionsResponse.Source;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationDocument;
import com.back.domain.application.repository.ApplicationDocumentRepository;
import com.back.domain.application.repository.ApplicationDocumentVersionRepository;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.application.repository.ApplicationVersionChoice;
import com.back.domain.document.entity.BaseDocument;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.DocumentVersion;
import com.back.domain.document.entity.ExtractStatus;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.VersionChoice;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.RequirementStatus;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AnalysisOptionsService {

    private final JobPostingRepository jobPostingRepository;
    private final UserRepository userRepository;
    private final AiUsageService aiUsageService;
    private final AiProperties aiProperties;
    private final BaseDocumentRepository baseDocumentRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationDocumentRepository applicationDocumentRepository;
    private final ApplicationDocumentVersionRepository applicationDocumentVersionRepository;

    public AnalysisOptionsResponse getOptions(Long userId, Long postingId, Long applicationId) {
        JobPosting posting = jobPostingRepository
                .findVisibleWithCompany(postingId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        Optional<Application> application = findApplication(userId, postingId, applicationId);
        // 404 를 다 본 뒤에 본다. 남의 것이 있는지 이 응답으로 드러나면 안 된다.
        if (posting.getRequirementStatus() == RequirementStatus.PENDING) {
            throw new BusinessException(ErrorCode.REQUIREMENTS_NOT_READY);
        }
        Map<DocType, Long> baseVersionIds = baseDocumentRepository.findByUserId(userId).stream()
                .collect(Collectors.toMap(
                        BaseDocument::getDocType,
                        base -> base.getDocumentVersion().getId()));
        List<VersionChoice> versions = documentVersionRepository.findChoices(userId);

        Map<DocType, List<Option>> choices = new EnumMap<>(DocType.class);
        // id 는 source 안에서만 겹치지 않는다.
        Map<Long, Option> documentOptions = new HashMap<>();
        Map<DocType, Option> defaults = new EnumMap<>(DocType.class);
        for (VersionChoice version : versions) {
            Option option = option(version, baseVersionIds);
            documentOptions.put(version.versionId(), option);
        }
        baseVersionIds.forEach((docType, versionId) -> defaults.put(docType, documentOptions.get(versionId)));
        application.ifPresent(found -> addApplicationDocuments(found.getId(), documentOptions, choices, defaults));
        // 글자를 못 읽은 파일은 처음 값으로 넣지 않는다. 다른 버전으로 바꿔 넣으면 붙인 것과 다른 문서가 나간다.
        defaults.values().removeIf(option -> !option.readable());
        // 공고 안 버전이 먼저 오고 내 문서의 버전이 뒤에 온다.
        versions.forEach(version -> add(choices, version.docType(), documentOptions.get(version.versionId())));

        return new AnalysisOptionsResponse(
                postingId,
                new AnalysisOptionsResponse.Defaults(
                        defaults.get(DocType.RESUME),
                        defaults.get(DocType.PORTFOLIO),
                        defaults.get(DocType.COVER_LETTER)),
                new AnalysisOptionsResponse.Choices(
                        choices.getOrDefault(DocType.RESUME, List.of()),
                        choices.getOrDefault(DocType.PORTFOLIO, List.of()),
                        choices.getOrDefault(DocType.COVER_LETTER, List.of())),
                aiUsageService.today(userId).get(AiCallType.ANALYSIS),
                consentRequired(userId));
    }

    /** 문서를 AI 로 보내지 않는 동안에는 동의를 묻지 않는다. 바로 요청해야 멈췄다는 답을 받는다 (CM4-130). */
    private boolean consentRequired(Long userId) {
        User user = userRepository
                .findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED)); // 로그인한 뒤 탈퇴한 사용자
        return aiProperties.memberDocumentsEnabled() && user.getAiConsentAt() == null;
    }

    /** 공고 상세에서 열면 applicationId 가 없다. 그래도 담은 공고면 그 지원에 붙인 문서가 처음 값이다. */
    private Optional<Application> findApplication(Long userId, Long postingId, Long applicationId) {
        if (applicationId == null) {
            return applicationRepository.findByUserIdAndPostingId(userId, postingId);
        }
        return Optional.of(applicationRepository
                .findByIdAndUserId(applicationId, userId)
                .filter(application -> application.getPosting().getId().equals(postingId))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND)));
    }

    /** 붙인 문서가 있는 종류는 처음 값을 바꾼다. 공고 안 버전이 있으면 최신 것, 없으면 붙인 원본 버전이다. */
    private void addApplicationDocuments(
            Long applicationId,
            Map<Long, Option> documentOptions,
            Map<DocType, List<Option>> choices,
            Map<DocType, Option> defaults) {
        Map<DocType, DocumentVersion> sources =
                applicationDocumentRepository.findByApplicationId(applicationId).stream()
                        .collect(Collectors.toMap(
                                ApplicationDocument::getDocType, ApplicationDocument::getSourceVersion));
        sources.forEach((docType, source) -> defaults.put(docType, documentOptions.get(source.getId())));

        // 최신 버전부터 온다.
        for (ApplicationVersionChoice version : applicationDocumentVersionRepository.findChoices(applicationId)) {
            DocumentVersion source = sources.get(version.docType());
            Option option = new Option(
                    Source.APPLICATION_VERSION,
                    version.versionId(),
                    "%s v%d에서 시작, 공고 안 v%d"
                            .formatted(source.getDocument().getName(), source.getVersionNo(), version.versionNo()),
                    version.extractStatus() == ExtractStatus.SUCCESS);
            if (!choices.containsKey(version.docType())) {
                defaults.put(version.docType(), option);
            }
            add(choices, version.docType(), option);
        }
    }

    private static void add(Map<DocType, List<Option>> choices, DocType docType, Option option) {
        choices.computeIfAbsent(docType, key -> new ArrayList<>()).add(option);
    }

    private static Option option(VersionChoice version, Map<DocType, Long> baseVersionIds) {
        String label = version.documentName() + " v" + version.versionNo();
        if (version.versionId().equals(baseVersionIds.get(version.docType()))) {
            label += " (베이스)";
        }
        return new Option(
                Source.DOCUMENT_VERSION, version.versionId(), label, version.extractStatus() == ExtractStatus.SUCCESS);
    }
}
