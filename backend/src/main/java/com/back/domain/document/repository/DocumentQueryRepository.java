package com.back.domain.document.repository;

import static com.back.domain.document.entity.QDocument.document;
import static com.back.domain.document.entity.QDocumentVersion.documentVersion;
import static com.back.domain.document.entity.QStoredFile.storedFile;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.QDocumentVersion;
import com.back.domain.document.entity.QStoredFile;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 조건이 바뀌는 문서 목록 조회. docType, query, cursor 는 null 이면 그 조건을 뺀다. */
@Repository
@RequiredArgsConstructor
public class DocumentQueryRepository {

    private final JPAQueryFactory queryFactory;

    /**
     * 문서와 최신 버전. 최신 버전의 id 가 큰 순이다. id 는 올릴 때마다 커져서 최근에 올린 순과 같고 겹치지 않는다.
     *
     * @param cursor 앞 쪽 마지막 문서의 최신 버전 id
     */
    public List<DocumentRow> findPage(Long userId, DocType docType, String query, Long cursor, int limit) {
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
                        matches(query),
                        cursor == null ? null : documentVersion.id.lt(cursor))
                .orderBy(documentVersion.id.desc())
                .limit(limit)
                .fetch();
    }

    public long count(Long userId, DocType docType, String query) {
        return queryFactory
                .select(document.count())
                .from(document)
                .where(document.userId.eq(userId), docTypeIs(docType), matches(query))
                .fetchOne();
    }

    private static BooleanExpression docTypeIs(DocType docType) {
        return docType == null ? null : document.docType.eq(docType);
    }

    /**
     * 문서 이름이나, 어느 버전이든 메모나 본문에 그 말이 있는지. 본문은 DB 안에서만 훑고 가져오지 않는다.
     *
     * <p>색인 없이 내 문서의 글을 모두 훑는다. 느려지면 FULLTEXT(ngram) 색인을 더한다.
     */
    private static BooleanExpression matches(String query) {
        if (query == null) {
            return null;
        }
        QDocumentVersion version = new QDocumentVersion("searched");
        QStoredFile file = new QStoredFile("searchedFile");
        return document.name
                .contains(query)
                .or(JPAExpressions.selectOne()
                        .from(version)
                        .join(version.storedFile, file)
                        .where(
                                version.document.eq(document),
                                version.memo.contains(query).or(file.extractedText.contains(query)))
                        .exists());
    }
}
