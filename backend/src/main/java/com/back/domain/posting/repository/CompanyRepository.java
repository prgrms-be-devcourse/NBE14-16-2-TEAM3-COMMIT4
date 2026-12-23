package com.back.domain.posting.repository;

import com.back.domain.posting.entity.Company;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface CompanyRepository extends JpaRepository<Company, Long> {

    Optional<Company> findFirstByNameOrderById(String name);

    /** 어떤 공고도 쓰지 않는 그 이름의 회사를 지운다. */
    @Modifying(flushAutomatically = true)
    @Query(
            value = "delete from companies where id in (:ids)"
                    + " and not exists (select 1 from job_postings p where p.company_id = companies.id)",
            nativeQuery = true)
    void deleteUnusedByIds(List<Long> ids);
}
