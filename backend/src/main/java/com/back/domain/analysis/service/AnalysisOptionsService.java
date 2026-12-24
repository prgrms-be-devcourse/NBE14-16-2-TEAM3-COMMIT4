package com.back.domain.analysis.service;

import com.back.domain.analysis.dto.AnalysisOptionsResponse;
import com.back.domain.analysis.dto.AnalysisOptionsResponse.Option;
import com.back.domain.analysis.dto.AnalysisOptionsResponse.Source;
import com.back.domain.document.entity.BaseDocument;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.VersionChoice;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AnalysisOptionsService {

    private final BaseDocumentRepository baseDocumentRepository;
    private final DocumentVersionRepository documentVersionRepository;

    public AnalysisOptionsResponse getOptions(Long userId, Long postingId) {
        Map<DocType, Long> baseVersionIds = baseDocumentRepository.findByUserId(userId).stream()
                .collect(Collectors.toMap(
                        BaseDocument::getDocType,
                        base -> base.getDocumentVersion().getId()));
        List<VersionChoice> versions = documentVersionRepository.findChoices(userId);

        Map<DocType, List<Option>> choices = versions.stream()
                .collect(Collectors.groupingBy(
                        VersionChoice::docType,
                        Collectors.mapping(version -> option(version, baseVersionIds), Collectors.toList())));
        Map<Long, Option> options = choices.values().stream()
                .flatMap(List::stream)
                .collect(Collectors.toMap(Option::versionId, Function.identity()));
        return new AnalysisOptionsResponse(
                postingId,
                new AnalysisOptionsResponse.Defaults(
                        options.get(baseVersionIds.get(DocType.RESUME)),
                        options.get(baseVersionIds.get(DocType.PORTFOLIO)),
                        options.get(baseVersionIds.get(DocType.COVER_LETTER))),
                new AnalysisOptionsResponse.Choices(
                        choices.getOrDefault(DocType.RESUME, List.of()),
                        choices.getOrDefault(DocType.PORTFOLIO, List.of()),
                        choices.getOrDefault(DocType.COVER_LETTER, List.of())));
    }

    private static Option option(VersionChoice version, Map<DocType, Long> baseVersionIds) {
        String label = version.documentName() + " v" + version.versionNo();
        if (version.versionId().equals(baseVersionIds.get(version.docType()))) {
            label += " (베이스)";
        }
        return new Option(Source.DOCUMENT_VERSION, version.versionId(), label);
    }
}
