package com.back.domain.user.repository;

import com.back.domain.user.entity.TermsAgreement;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TermsAgreementRepository extends JpaRepository<TermsAgreement, Long> {

    List<TermsAgreement> findByUserId(long userId);
}
