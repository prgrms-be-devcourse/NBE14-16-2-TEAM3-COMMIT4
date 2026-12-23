package com.back.domain.document.repository;

import static com.back.domain.document.entity.QDocument.document;
import static com.back.domain.document.entity.QDocumentVersion.documentVersion;
import static com.back.domain.document.entity.QStoredFile.storedFile;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.QDocumentVersion;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 조건이 바뀌는 문서 목록 조회. docType, cursor 는 null 이면 그 조건을 뺀다. */
@Repository
@RequiredArgsConstructor
public class DocumentQueryRepository {

    private final JPAQueryFactory queryFactory;

    /**
     * 문서와 최신 버전. 최신 버전의 id 가 큰 순이다. id 는 올릴 때마다 커져서 최근에 올린 순과 같고 겹치지 않는다.
     *
     * @param cursor 앞 쪽 마지막 문서의 최신 버전 id
     */
    public List<DocumentRow> findPage(Long userId, DocType docType, Long cursor, int limit) {
        QDocumentVersion other = new QDocumentVersion("other");
        return queryFactory
                .select(Projections.constructor(
                        DocumentRow.class,
                        document.id,
                        document.docType,
                        document.name,
                        Projections.constructor(
                                VersionInfo.class,
                                documentVersion.id,
                                documentVersion.versionNo,
                                storedFile.originalName,
                                storedFile.sizeBytes,
                                documentVersion.createdAt,
                                documentVersion.memo,
                                storedFile.extractStatus)))
                .from(documentVersion)
                .join(documentVersion.document, document)
                .join(documentVersion.storedFile, storedFile)
                .where(
                        document.userId.eq(userId),
                        documentVersion.versionNo.eq(JPAExpressions.select(other.versionNo.max())
                                .from(other)
                                .where(other.document.eq(document))),
                        docTypeIs(docType),
                        cursor == null ? null : documentVersion.id.lt(cursor))
                .orderBy(documentVersion.id.desc())
                .limit(limit)
                .fetch();
    }

    private static BooleanExpression docTypeIs(DocType docType) {
        return docType == null ? null : document.docType.eq(docType);
    }
}
