package com.back.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.auth.controller.RefreshTokenCookie;
import com.back.domain.auth.repository.EmailCodeRepository;
import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.auth.service.AuthService;
import com.back.domain.auth.service.AuthService.IssuedTokens;
import com.back.domain.user.repository.PhoneCodeRepository;
import com.back.domain.user.repository.PhoneCodeRepository.ConsumeResult;
import com.back.domain.user.repository.UserRepository;
import com.back.domain.user.repository.WithdrawalRepository;
import com.back.domain.user.service.WithdrawalService;
import com.back.support.IntegrationTest;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/** 회원 탈퇴 (명세 1-13). 커밋된 결과를 보려고 테스트에 {@code @Transactional} 을 붙이지 않고, 끝나면 넣은 것을 지운다. */
@IntegrationTest
@AutoConfigureMockMvc
class WithdrawalTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AuthService authService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EmailCodeRepository emailCodeRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private PhoneCodeRepository phoneCodeRepository;

    @Autowired
    private WithdrawalRepository withdrawalRepository;

    @Autowired
    private WithdrawalService withdrawalService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private String unique;
    private long skillId;
    private long companyId;
    private long postingId;
    private long requirementId;

    @BeforeEach
    void setUp() {
        unique = UUID.randomUUID().toString();
        skillId = insert("insert into skills (name) values (?)", unique);
        companyId = insert("insert into companies (name) values (?)", unique);
        postingId = insert(
                "insert into job_postings (company_id, source_type, title, source_url) values (?, 'CRAWLED', '수집 공고', ?)",
                companyId,
                unique);
        requirementId = insert(
                "insert into posting_requirements (posting_id, kind, content) values (?, 'REQUIRED', '요건')", postingId);
    }

    @AfterEach
    void tearDown() {
        for (Long userId :
                jdbc.queryForList("select id from users where email like ?", Long.class, "%" + unique + "%")) {
            withdrawalService.withdraw(userId);
        }
        jdbc.update("delete from file_deletions where storage_key like ?", unique + "%");
        jdbc.update("delete from ai_call_logs where model = ?", unique.substring(0, 30));
        jdbc.update("delete from job_postings where company_id = ?", companyId);
        jdbc.update("delete from companies where id = ?", companyId);
        jdbc.update("delete from skills where id = ?", skillId);
    }

    @Test
    @DisplayName("모든 표에 데이터가 있는 계정도 남김없이 지우고, 다른 회원의 데이터는 그대로 둔다")
    void deletesEverything() throws Exception {
        long other = insertFullUser("other");
        Map<String, Long> before = countAllTables();
        long userId = insertFullUser("me");
        // 준비한 데이터에 지우는 순서가 필요한 관계(지원 → 문서 → 파일)가 정말 들어 있는지 확인한다.
        for (String table : List.of("documents", "stored_files")) {
            assertThatThrownBy(() -> jdbc.update("delete from " + table + " where user_id = ?", userId))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        mockMvc.perform(withdraw(login(userId)))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge(RefreshTokenCookie.NAME, 0));

        Map<String, Long> after = countAllTables();
        // 남는 것은 익명이 된 AI 호출 기록 한 줄과, 지울 실제 파일 두 개를 적은 줄뿐이다.
        before.merge("ai_call_logs", 1L, Long::sum);
        before.merge("file_deletions", 2L, Long::sum);
        assertThat(after).isEqualTo(before);
        assertThat(jdbc.queryForList(
                        "select user_id from ai_call_logs where model = ? order by id",
                        Long.class,
                        unique.substring(0, 30)))
                .containsExactly(other, null);
        assertThat(jdbc.queryForList(
                        "select storage_key from file_deletions where storage_key like ?", String.class, unique + "%"))
                .containsExactlyInAnyOrder(unique + "-me-1", unique + "-me-2");
    }

    @Test
    @DisplayName("탈퇴하면 모든 기기의 Refresh 토큰을 쓸 수 없고, 한 번 더 불러도 204")
    void logsOutEverywhere() throws Exception {
        long userId = insertUser("me");
        IssuedTokens thisDevice = login(userId);
        IssuedTokens otherDevice = login(userId);

        mockMvc.perform(withdraw(thisDevice)).andExpect(status().isNoContent());

        for (IssuedTokens tokens : List.of(thisDevice, otherDevice)) {
            assertThat(refreshTokenRepository.consume(tokens.refreshToken())).isEmpty();
            mockMvc.perform(post("/api/v1/auth/token/refresh")
                            .cookie(new Cookie(RefreshTokenCookie.NAME, tokens.refreshToken())))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
        }
        mockMvc.perform(withdraw(thisDevice)).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("탈퇴하기 전에 받은 비밀번호 재설정 링크는 쓸 수 없다")
    void invalidatesResetLink() throws Exception {
        long userId = insertUser("me");
        String token = "reset-" + unique;
        passwordResetTokenRepository.save(token, userId, Duration.ofMinutes(5));
        passwordResetTokenRepository.replacePrevious(token, userId, Duration.ofMinutes(5));

        mockMvc.perform(withdraw(login(userId))).andExpect(status().isNoContent());

        assertThat(passwordResetTokenRepository.consume(token)).isEmpty();
    }

    @Test
    @DisplayName("탈퇴하면 휴대폰 번호와 인증 코드도 남지 않는다")
    void deletesPhoneCode() throws Exception {
        long userId = insertUser("me");
        phoneCodeRepository.save(userId, "01012345678", "193847", Duration.ofMinutes(3));

        mockMvc.perform(withdraw(login(userId))).andExpect(status().isNoContent());

        assertThat(phoneCodeRepository.consume(userId, "01012345678", "193847", 5))
                .isEqualTo(ConsumeResult.EXPIRED);
    }

    @Test
    @DisplayName("같은 이메일로 다시 가입하면 새 계정이 된다")
    void signupAgain() throws Exception {
        String email = email("me");
        signup(email);
        long first = userId(email);
        mockMvc.perform(withdraw(login(first))).andExpect(status().isNoContent());

        signup(email);

        assertThat(userId(email)).isGreaterThan(first);
    }

    @Test
    @DisplayName("로그인하지 않으면 401 LOGIN_REQUIRED")
    void requiresLogin() throws Exception {
        mockMvc.perform(delete("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
    }

    @Test
    @DisplayName("탈퇴 직전에 올라가던 파일을 기다렸다가, 그 파일도 지울 목록에 넣는다")
    void waitsForUpload() throws Exception {
        long userId = insertUser("me");
        CompletableFuture<Void> withdrawal = transactionTemplate.execute(status -> {
            jdbc.queryForList("select id from users where id = ? for update", userId);
            CompletableFuture<Void> started = CompletableFuture.runAsync(() -> withdrawalService.withdraw(userId));
            assertThatThrownBy(() -> started.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            insertFile(userId, unique + "-late");
            return started;
        });

        withdrawal.get(10, TimeUnit.SECONDS);

        assertThat(count("users where id = " + userId)).isZero();
        assertThat(count("file_deletions where storage_key = '" + unique + "-late'"))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("Redis 가 멈춰 토큰을 지우지 못해도 탈퇴는 성공으로 끝난다")
    void redisDown() {
        long userId = insertUser("me");
        RefreshTokenRepository broken = mock();
        doThrow(new QueryTimeoutException("redis")).when(broken).deleteAllByUserId(anyLong());

        new WithdrawalService(
                        withdrawalRepository,
                        broken,
                        passwordResetTokenRepository,
                        phoneCodeRepository,
                        transactionTemplate)
                .withdraw(userId);

        assertThat(count("users where id = " + userId)).isZero();
    }

    private IssuedTokens login(long userId) {
        return authService.issueTokens(userRepository.findById(userId).orElseThrow());
    }

    private static MockHttpServletRequestBuilder withdraw(IssuedTokens tokens) {
        return delete("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken());
    }

    private void signup(String email) throws Exception {
        emailCodeRepository.save(email, "123456", Duration.ofMinutes(3));
        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "emailCode": "123456", "nickname": "지원",
                                 "password": "Abcd123!", "passwordConfirm": "Abcd123!",
                                 "agreements": {"service": true, "privacy": true, "recommendNotification": true}}
                                """.formatted(email)))
                .andExpect(status().isCreated());
    }

    private String email(String name) {
        return name + "-" + unique + "@example.com";
    }

    private long userId(String email) {
        return jdbc.queryForObject("select id from users where email = ?", Long.class, email);
    }

    private long insertUser(String name) {
        return insert("insert into users (email, nickname) values (?, '탈퇴')", email(name));
    }

    private long insertFile(long userId, String storageKey) {
        return insert("""
                insert into stored_files (user_id, storage_key, original_name, size_bytes, mime_type, extract_status)
                values (?, ?, 'a.pdf', 10, 'application/pdf', 'SUCCESS')
                """, userId, storageKey);
    }

    /** 회원에 딸린 모든 표에 한 줄 이상 넣는다. */
    private long insertFullUser(String name) {
        long userId = insertUser(name);
        String email = email(name);
        run("insert into social_accounts (user_id, provider, provider_user_id) values (?, 'KAKAO', ?)", userId, email);
        run("insert into terms_agreements (user_id, terms_type, agreed) values (?, 'SERVICE', true)", userId);
        run("insert into notification_settings (user_id, recommend_enabled) values (?, true)", userId);
        run("insert into notification_timings (user_id, kind, days_before) values (?, 'SCHEDULE', 3)", userId);

        run("insert into career_profiles (user_id, career_years) values (?, 1)", userId);
        run("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", userId);
        run("insert into career_profile_company_sizes (user_id, company_size) values (?, 'LARGE')", userId);
        run("insert into career_profile_regions (user_id, region_id) select ?, min(id) from regions", userId);
        run("insert into career_profile_skills (user_id, skill_id) values (?, ?)", userId, skillId);

        // 직접 가져온 공고
        long ownPosting = insert("""
                insert into job_postings (company_id, owner_user_id, source_type, title, source_url)
                values (?, ?, 'USER', '가져온 공고', ?)
                """, companyId, userId, unique);
        run("insert into job_posting_skills (posting_id, skill_id) values (?, ?)", ownPosting, skillId);
        long ownRequirement = insert(
                "insert into posting_requirements (posting_id, kind, content) values (?, 'REQUIRED', '요건')",
                ownPosting);
        run("insert into posting_requirement_skills (requirement_id, skill_id) values (?, ?)", ownRequirement, skillId);

        // 문서와 AI 가 읽은 결과
        long file1 = insertFile(userId, unique + "-" + name + "-1");
        long file2 = insertFile(userId, unique + "-" + name + "-2");
        long document = insert("insert into documents (user_id, doc_type, name) values (?, 'RESUME', '이력서')", userId);
        long version = insert(
                "insert into document_versions (document_id, version_no, stored_file_id) values (?, 1, ?)",
                document,
                file1);
        run(
                "insert into base_documents (user_id, doc_type, document_version_id) values (?, 'RESUME', ?)",
                userId,
                version);
        long normalized =
                insert("insert into normalized_documents (document_version_id, method) values (?, 'AI')", version);
        run(
                "insert into normalized_document_skills (normalized_document_id, skill_id, origin) values (?, ?, 'AI')",
                normalized,
                skillId);
        run(
                "insert into normalized_document_job_categories (normalized_document_id, job_category, origin) values (?, 'BACKEND', 'AI')",
                normalized);
        run(
                "insert into normalized_document_regions (normalized_document_id, region_id, origin) select ?, min(id), 'AI' from regions",
                normalized);
        run(
                "insert into normalized_document_talent_tags (normalized_document_id, talent_tag_id, origin) select ?, min(id), 'AI' from talent_tags",
                normalized);
        run(
                "insert into normalized_document_experiences (normalized_document_id, content, origin) values (?, '경험', 'AI')",
                normalized);

        // 지원 둘. 하나는 수집 공고, 하나는 가져온 공고다. 공고 안 버전은 두 번째 파일을 쓰고 그것을 제출했다.
        run("insert into applications (user_id, posting_id) values (?, ?)", userId, ownPosting);
        long application = insert(
                "insert into applications (user_id, posting_id, status) values (?, ?, 'APPLIED')", userId, postingId);
        long history = insert(
                "insert into application_status_histories (application_id, status) values (?, 'APPLIED')", application);
        long attached = insert(
                "insert into application_documents (application_id, doc_type, source_version_id) values (?, 'RESUME', ?)",
                application,
                version);
        run(
                "insert into application_document_versions (application_document_id, version_no, stored_file_id) values (?, 2, ?)",
                attached,
                file2);
        run(
                "insert into submitted_documents (status_history_id, doc_type, stored_file_id, version_label) values (?, 'RESUME', ?, 'v2')",
                history,
                file2);
        run("""
                insert into schedules (application_id, status_history_id, kind, title, schedule_date)
                values (?, ?, 'INTERVIEW', '면접', '2027-01-04')
                """, application, history);
        run(
                "insert into notifications (user_id, type, title, application_id) values (?, 'SCHEDULE', '알림', ?)",
                userId,
                application);

        // 추천과 AI 분석
        run("""
                insert into recommendation_scores
                    (user_id, posting_id, required_score, preferred_score, talent_score, total_score, is_recommended)
                values (?, ?, 60, 0, 0, 60, true)
                """, userId, postingId);
        run(
                "insert into recommendation_matches (user_id, posting_id, requirement_id, matched) values (?, ?, ?, true)",
                userId,
                postingId,
                requirementId);
        long analysis = insert("""
                insert into tailored_analyses (user_id, posting_id, application_id, bundle_key, status)
                values (?, ?, ?, repeat('a', 64), 'DONE')
                """, userId, postingId, application);
        run(
                "insert into tailored_analysis_documents (analysis_id, doc_type, stored_file_id, version_label) values (?, 'RESUME', ?, 'v2')",
                analysis,
                file2);
        run("""
                insert into tailored_analysis_items (analysis_id, requirement_id, requirement_kind, result)
                values (?, ?, 'REQUIRED', 'CONFIRMED')
                """, analysis, requirementId);
        run("""
                insert into ai_call_logs
                    (user_id, call_type, document_version_id, posting_id, result, counted, model, started_at, finished_at)
                values (?, 'ANALYSIS', ?, ?, 'SUCCESS', true, ?, now(6), now(6))
                """, userId, version, ownPosting, unique.substring(0, 30));
        return userId;
    }

    private void run(String sql, Object... args) {
        assertThat(jdbc.update(sql, args)).isEqualTo(1);
    }

    private long insert(String sql, Object... args) {
        return transactionTemplate.execute(status -> {
            run(sql, args);
            return jdbc.queryForObject("select last_insert_id()", Long.class);
        });
    }

    private Map<String, Long> countAllTables() {
        Map<String, Long> counts = new TreeMap<>();
        jdbc.queryForList(
                        "select table_name from information_schema.tables where table_schema = database() and table_type = 'BASE TABLE'",
                        String.class)
                .forEach(table -> counts.put(table, count("`" + table + "`")));
        return counts;
    }

    private long count(String fromClause) {
        return jdbc.queryForObject("select count(*) from " + fromClause, Long.class);
    }
}
