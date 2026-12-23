package com.back.domain.analysis.entity;

import com.back.domain.document.entity.DocType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 분석에 쓴 문서 하나. 종류마다 하나씩이고 ETC 는 DB 가 막는다. */
@Getter
@Entity
@Table(name = "tailored_analysis_documents")
@IdClass(TailoredAnalysisDocumentId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TailoredAnalysisDocument {

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_id", nullable = false)
    private TailoredAnalysis analysis;

    @Id
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "doc_type", nullable = false, length = 15)
    private DocType docType;

    /** 분석한 파일. 파일을 지우면 DB 가 null 로 바꾼다. 다른 담당의 테이블이라 id 값만 들고 있는다. */
    @Column(name = "stored_file_id")
    private Long storedFileId;

    /** 화면에 보여 줄 이름. 예: 이력서 v3. 파일을 지워도 남는다. */
    @Column(name = "version_label", nullable = false, length = 50)
    private String versionLabel;

    public TailoredAnalysisDocument(
            TailoredAnalysis analysis, DocType docType, Long storedFileId, String versionLabel) {
        this.analysis = analysis;
        this.docType = docType;
        this.storedFileId = storedFileId;
        this.versionLabel = versionLabel;
    }
}
