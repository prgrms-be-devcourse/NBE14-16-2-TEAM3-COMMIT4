package com.back.domain.document.entity;

import com.back.domain.reference.entity.Region;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 검토 결과의 지역 하나. */
@Getter
@Embeddable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NormalizedDocumentRegion {

    // 이름을 늘 함께 쓴다. EAGER 로 두면 목록을 읽을 때 한 번에 가져온다.
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "region_id", nullable = false)
    private Region region;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "origin", nullable = false, length = 4)
    private ItemOrigin origin;

    public NormalizedDocumentRegion(Region region, ItemOrigin origin) {
        this.region = region;
        this.origin = origin;
    }
}
