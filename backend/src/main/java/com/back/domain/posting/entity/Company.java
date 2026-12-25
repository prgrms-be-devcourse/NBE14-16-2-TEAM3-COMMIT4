package com.back.domain.posting.entity;

import com.back.domain.reference.entity.CompanySize;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 공고를 낸 회사. */
@Getter
@Entity
@Table(name = "companies")
// 추천 계산이 공고 200건의 회사 크기를 볼 때 한 번에 읽는다
@BatchSize(size = 200)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Company {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "logo_url", length = 500)
    private String logoUrl;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "company_size", length = 10)
    private CompanySize companySize;

    public Company(String name, String logoUrl, CompanySize companySize) {
        this.name = name;
        this.logoUrl = logoUrl;
        this.companySize = companySize;
    }
}
