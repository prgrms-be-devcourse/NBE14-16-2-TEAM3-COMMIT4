package com.back.domain.posting.repository;

import com.back.domain.posting.entity.Company;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CompanyRepository extends JpaRepository<Company, Long> {

    Optional<Company> findFirstByNameOrderById(String name);
}
