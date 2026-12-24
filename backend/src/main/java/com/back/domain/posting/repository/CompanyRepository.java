package com.back.domain.posting.repository;

import com.back.domain.posting.entity.Company;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface CompanyRepository extends JpaRepository<Company, Long> {

    Optional<Company> findFirstByNameOrderById(String name);

    List<Company> findByNameOrderById(String name);

    /** 이름이 글자 그대로 같은 회사. DB 는 대소문자를 구분하지 않아 그대로 쓰면 사용자가 친 표기가 다른 사람의 공고에 보일 수 있다. */
    default Optional<Company> findByExactName(String name) {
        return findByNameOrderById(name).stream()
                .filter(company -> company.getName().equals(name))
                .findFirst();
    }

    /** 어떤 공고도 쓰지 않는 그 이름의 회사를 지운다. */
    @Modifying(flushAutomatically = true)
    @Query(
            value = "delete from companies where id in (:ids)"
                    + " and not exists (select 1 from job_postings p where p.company_id = companies.id)",
            nativeQuery = true)
    void deleteUnusedByIds(List<Long> ids);
}
