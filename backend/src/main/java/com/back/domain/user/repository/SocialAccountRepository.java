package com.back.domain.user.repository;

import com.back.domain.user.entity.SocialAccount;
import com.back.domain.user.entity.SocialProvider;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SocialAccountRepository extends JpaRepository<SocialAccount, Long> {

    /** DB 는 대소문자를 가리지 않고 찾는다. 로그인에는 {@link #findExact}를 쓴다. */
    Optional<SocialAccount> findByProviderAndProviderUserId(SocialProvider provider, String providerUserId);

    Optional<SocialAccount> findFirstByUserIdOrderById(long userId);

    /** 대소문자까지 같은 계정만 찾는다. 네이버와 구글의 ID 는 대소문자를 가리는 글이라, 다른 사람의 계정이 나오면 안 된다. */
    default Optional<SocialAccount> findExact(SocialProvider provider, String providerUserId) {
        return findByProviderAndProviderUserId(provider, providerUserId)
                .filter(account -> account.getProviderUserId().equals(providerUserId));
    }
}
