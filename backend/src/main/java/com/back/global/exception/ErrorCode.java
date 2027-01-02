package com.back.global.exception;

import java.util.EnumSet;
import java.util.Set;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * 에러 코드. {@code code}는 응답의 {@code error.code}로 나가고, API 명세의 이름을 그대로 쓴다.
 *
 * <p>도메인별 코드도 이 enum 에 명세의 이름으로 더한다.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    // 공통 (API 명세 0-4). 명세에 없는 상태(403, 405, 406, 409, 413, 415)는 상태 이름을 코드로 쓴다.
    // fromStatus() 는 상태 코드가 같은 첫 값을 고르므로, 도메인 코드는 모두 공통 코드 뒤에 둔다.
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "입력값을 확인해 주세요."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "FORBIDDEN", "권한이 없어요."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "찾는 대상이 없어요."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "지원하지 않는 요청 방식이에요."),
    NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "NOT_ACCEPTABLE", "지원하지 않는 응답 형식이에요."),
    PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "PAYLOAD_TOO_LARGE", "요청 크기가 너무 커요."),
    CONFLICT(HttpStatus.CONFLICT, "CONFLICT", "지금 상태와 맞지 않는 요청이에요."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "지원하지 않는 요청 형식이에요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "서버에 문제가 생겼어요. 잠시 뒤에 다시 시도해 주세요."),

    // 로그인 (API 명세 0-1, 0-4). 프론트는 TOKEN_EXPIRED 를 보고 토큰을 다시 받는다.
    // 토큰 없이 부른 401 은 LOGIN_REQUIRED 다. 예전의 UNAUTHORIZED(COMMON_401)는 이것으로 합쳤다.
    LOGIN_REQUIRED(HttpStatus.UNAUTHORIZED, "LOGIN_REQUIRED", "로그인이 필요해요."),
    TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "TOKEN_EXPIRED", "로그인이 만료됐어요. 다시 로그인해 주세요."),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "로그인 정보가 올바르지 않아요. 다시 로그인해 주세요."),

    // 로그인, 토큰 다시 받기 (API 명세 1-3, 1-4)
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 맞지 않아요."),
    SOCIAL_ACCOUNT(HttpStatus.UNAUTHORIZED, "SOCIAL_ACCOUNT", "소셜 로그인으로 가입한 계정이에요. 가입한 소셜 계정으로 로그인해 주세요."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "로그인이 만료됐어요. 다시 로그인해 주세요."),

    // AI (API 명세 0-4, 4-5)
    AI_CONSENT_REQUIRED(HttpStatus.CONFLICT, "AI_CONSENT_REQUIRED", "외부 AI 처리에 먼저 동의해 주세요."),
    DAILY_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT_EXCEEDED", "오늘 쓸 수 있는 횟수를 다 썼어요."),
    REQUIREMENTS_NOT_READY(HttpStatus.CONFLICT, "REQUIREMENTS_NOT_READY", "이 공고는 아직 요건이 정리되지 않아 분석할 수 없어요."),
    DAILY_AI_CALL_LIMIT_EXCEEDED(
            HttpStatus.TOO_MANY_REQUESTS, "DAILY_AI_CALL_LIMIT_EXCEEDED", "오늘 AI를 부를 수 있는 횟수를 다 썼어요."),
    NO_DOCUMENT_SELECTED(HttpStatus.BAD_REQUEST, "NO_DOCUMENT_SELECTED", "분석할 문서를 하나 이상 골라 주세요."),
    ANALYSIS_IN_PROGRESS(HttpStatus.CONFLICT, "ANALYSIS_IN_PROGRESS", "이미 분석하고 있어요."),

    // 가입 (API 명세 1-1, 1-2). 인증 코드 코드는 휴대폰 인증(0-A, 0-B)도 같이 쓴다.
    EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "EMAIL_ALREADY_EXISTS", "이미 가입한 이메일이에요."),
    PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "PASSWORD_MISMATCH", "비밀번호와 비밀번호 확인이 달라요."),
    REQUIRED_TERMS_NOT_AGREED(HttpStatus.BAD_REQUEST, "REQUIRED_TERMS_NOT_AGREED", "필수 약관에 동의해 주세요."),
    INVALID_VERIFICATION_CODE(HttpStatus.BAD_REQUEST, "INVALID_VERIFICATION_CODE", "인증 코드가 맞지 않아요."),
    VERIFICATION_CODE_EXPIRED(HttpStatus.BAD_REQUEST, "VERIFICATION_CODE_EXPIRED", "인증 코드를 쓸 수 없어요. 새 코드를 받아 주세요."),
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS", "잠시 뒤에 다시 시도해 주세요."),

    // 휴대폰 인증 (API 명세 0-A)
    INVALID_PHONE_NUMBER(HttpStatus.BAD_REQUEST, "INVALID_PHONE_NUMBER", "휴대폰 번호 형식이 아니에요."),

    // 커리어 프로필 (API 명세 0-E, 0-F, 3-16)
    PHONE_NOT_VERIFIED(HttpStatus.CONFLICT, "PHONE_NOT_VERIFIED", "휴대폰 인증을 먼저 해 주세요."),
    UNKNOWN_SKILL(HttpStatus.BAD_REQUEST, "UNKNOWN_SKILL", "목록에 없는 스킬이 있어요."),
    UNKNOWN_REGION(HttpStatus.BAD_REQUEST, "UNKNOWN_REGION", "목록에 없는 지역이 있어요."),

    // 비밀번호 재설정 (API 명세 1-8, 1-9).
    // 소셜 계정은 명세 1-8 이 409 라서, 로그인(1-3)의 SOCIAL_ACCOUNT(401)와 code 는 같고 상태만 다른 상수를 따로 둔다.
    EMAIL_NOT_FOUND(HttpStatus.NOT_FOUND, "EMAIL_NOT_FOUND", "가입하지 않은 이메일이에요."),
    SOCIAL_ACCOUNT_NO_PASSWORD(
            HttpStatus.CONFLICT, "SOCIAL_ACCOUNT", "소셜 로그인으로 가입한 계정이라 비밀번호가 없어요. 가입한 소셜 계정으로 로그인해 주세요."),
    INVALID_RESET_TOKEN(HttpStatus.BAD_REQUEST, "INVALID_RESET_TOKEN", "재설정 링크가 맞지 않거나 만료됐어요. 링크를 다시 받아 주세요."),

    // 인증 메일 (API 명세 1-1, 1-8). 1분 안에 다시 요청한 것(TOO_MANY_REQUESTS)과 달리 보낸 메일이 없다.
    MAIL_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "MAIL_LIMIT_EXCEEDED", "지금은 인증 메일을 더 보낼 수 없어요. 나중에 다시 시도해 주세요."),

    // 내 계정 (API 명세 1-12)
    WRONG_CURRENT_PASSWORD(HttpStatus.BAD_REQUEST, "WRONG_CURRENT_PASSWORD", "현재 비밀번호가 맞지 않아요."),

    // 소셜 로그인 (API 명세 1-6, 1-7). SOCIAL_EMAIL_REQUIRED 와 EMAIL_REGISTERED_WITH_SOCIAL 은 명세에 아직 없다 (제안).
    SOCIAL_AUTH_FAILED(HttpStatus.BAD_REQUEST, "SOCIAL_AUTH_FAILED", "소셜 로그인에 실패했어요. 다시 시도해 주세요."),
    SOCIAL_EMAIL_REQUIRED(HttpStatus.BAD_REQUEST, "SOCIAL_EMAIL_REQUIRED", "가입하려면 인증된 이메일이 필요해요. 이메일 제공에 동의해 주세요."),
    EMAIL_REGISTERED_WITH_PASSWORD(
            HttpStatus.CONFLICT, "EMAIL_REGISTERED_WITH_PASSWORD", "이미 이메일로 가입한 계정이 있어요. 이메일로 로그인해 주세요."),
    EMAIL_REGISTERED_WITH_SOCIAL(
            HttpStatus.CONFLICT, "EMAIL_REGISTERED_WITH_SOCIAL", "다른 소셜 계정으로 가입한 이메일이에요. 그 계정으로 로그인해 주세요."),
    INVALID_SIGNUP_TOKEN(HttpStatus.UNAUTHORIZED, "INVALID_SIGNUP_TOKEN", "가입 시간이 지났어요. 소셜 로그인부터 다시 해 주세요."),

    // 파일 (API 명세 0-7)
    UNSUPPORTED_FILE_TYPE(
            HttpStatus.BAD_REQUEST,
            "UNSUPPORTED_FILE_TYPE",
            "지원하지 않는 파일 형식이에요. PDF, Word, HTML, PowerPoint 파일만 올릴 수 있어요."),
    FILE_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "파일 하나는 30MB까지 올릴 수 있어요."),
    STORAGE_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "STORAGE_LIMIT_EXCEEDED", "저장 공간 200MB를 넘어서 파일을 올릴 수 없어요."),

    // 문서와 버전 삭제 (API 명세 3-7, 3-8)
    VERSION_ATTACHED(
            HttpStatus.CONFLICT, "VERSION_ATTACHED", "지원에 붙인 버전은 지울 수 없어요. 지원에서 다른 버전으로 바꾸거나 지원을 삭제하면 지울 수 있어요."),
    VERSION_IS_BASE(HttpStatus.CONFLICT, "VERSION_IS_BASE", "베이스 버전은 지울 수 없어요. 다른 버전을 베이스로 정하면 지울 수 있어요."),
    DOCUMENT_ATTACHED(
            HttpStatus.CONFLICT,
            "DOCUMENT_ATTACHED",
            "지원에 붙인 버전이 있어서 문서를 지울 수 없어요. 지원에서 다른 문서로 바꾸거나 지원을 삭제하면 지울 수 있어요."),

    // 베이스 문서 (API 명세 3-15)
    REVIEW_REQUIRED(HttpStatus.CONFLICT, "REVIEW_REQUIRED", "검토한 버전만 베이스로 정할 수 있어요. 먼저 검토해 주세요."),

    // 문서 검토 (API 명세 3-12, 3-13)
    REVIEW_NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW_NOT_FOUND", "아직 검토하지 않은 버전이에요."),
    DOC_TYPE_NOT_REVIEWABLE(HttpStatus.BAD_REQUEST, "DOC_TYPE_NOT_REVIEWABLE", "이력서, 포트폴리오, 자기소개서만 검토할 수 있어요."),
    REVIEW_ALREADY_EXISTS(HttpStatus.CONFLICT, "REVIEW_ALREADY_EXISTS", "이미 검토 결과가 있어요. 결과를 고쳐 주세요."),
    REVIEW_IN_PROGRESS(HttpStatus.CONFLICT, "REVIEW_IN_PROGRESS", "이 문서를 이미 검토하고 있어요."),

    // 이력서로 채우기 (API 명세 0-F, 3-16)
    NOT_A_RESUME(HttpStatus.BAD_REQUEST, "NOT_A_RESUME", "이력서로만 커리어 정보를 채울 수 있어요."),

    // 버전 비교 (API 명세 3-10)
    TEXT_NOT_EXTRACTED(HttpStatus.CONFLICT, "TEXT_NOT_EXTRACTED", "글자를 읽지 못한 파일이라 비교할 수 없어요."),
    COMPARE_TOO_LARGE(HttpStatus.CONFLICT, "COMPARE_TOO_LARGE", "문서가 너무 길어서 비교할 수 없어요."),

    // 지원 (API 명세 5-1)
    ALREADY_SAVED(HttpStatus.CONFLICT, "ALREADY_SAVED", "이미 담은 공고예요."),

    // 지원 상태 (API 명세 5-6)
    SAME_STATUS(HttpStatus.CONFLICT, "SAME_STATUS", "이미 그 상태예요."),
    NO_DOCUMENTS_ATTACHED(HttpStatus.CONFLICT, "NO_DOCUMENTS_ATTACHED", "붙인 문서가 없어요. 그래도 상태를 바꿀까요?"),

    // 지원의 문서 (API 명세 5-9, 5-10)
    DOCUMENTS_LOCKED(HttpStatus.CONFLICT, "DOCUMENTS_LOCKED", "지원한 공고라 고칠 수 없어요."),
    DOC_TYPE_MISMATCH(HttpStatus.BAD_REQUEST, "DOC_TYPE_MISMATCH", "이 칸에 붙일 수 없는 종류의 문서예요."),

    // 공고 (API 명세 2-1)
    CAREER_PROFILE_REQUIRED(HttpStatus.CONFLICT, "CAREER_PROFILE_REQUIRED", "커리어 정보를 먼저 입력해 주세요."),

    // 맞춤 요약 (API 명세 4-1)
    BASE_RESUME_REQUIRED(HttpStatus.CONFLICT, "BASE_RESUME_REQUIRED", "베이스 이력서를 정하면 볼 수 있어요."),
    REQUIREMENTS_FAILED(HttpStatus.CONFLICT, "REQUIREMENTS_FAILED", "이 공고의 요건을 읽지 못했어요."),

    // 공고 가져오기 (API 명세 2-3, 2-4)
    INVALID_URL(HttpStatus.BAD_REQUEST, "INVALID_URL", "주소를 확인해 주세요. https 로 시작하는 채용 공고 주소를 넣어 주세요."),
    POSTING_NOT_FOUND(HttpStatus.UNPROCESSABLE_CONTENT, "POSTING_NOT_FOUND", "공고를 찾을 수 없어요."),
    POSTING_UNREADABLE(HttpStatus.UNPROCESSABLE_CONTENT, "POSTING_UNREADABLE", "이 주소는 읽지 못했어요."),
    IMPORT_IN_PROGRESS(HttpStatus.CONFLICT, "IMPORT_IN_PROGRESS", "앞에서 가져오는 공고를 처리하고 있어요."),
    DAILY_IMPORT_LIMIT_EXCEEDED(
            HttpStatus.TOO_MANY_REQUESTS, "DAILY_IMPORT_LIMIT_EXCEEDED", "오늘 새로 가져올 수 있는 공고를 다 가져왔어요.");

    /** fromStatus() 가 고를 수 있는 공통 코드. 도메인 코드는 넣지 않는다. */
    private static final Set<ErrorCode> COMMON = EnumSet.of(
            INVALID_INPUT,
            LOGIN_REQUIRED,
            FORBIDDEN,
            NOT_FOUND,
            METHOD_NOT_ALLOWED,
            NOT_ACCEPTABLE,
            PAYLOAD_TOO_LARGE,
            CONFLICT,
            TOO_MANY_REQUESTS,
            UNSUPPORTED_MEDIA_TYPE,
            INTERNAL_ERROR);

    private final HttpStatus status;
    private final String code;
    private final String message;

    /** 상태 코드에 맞는 공통 에러 코드. 맞는 것이 없으면 4xx는 INVALID_INPUT, 그 밖은 INTERNAL_ERROR. */
    public static ErrorCode fromStatus(HttpStatusCode statusCode) {
        return COMMON.stream()
                .filter(errorCode -> errorCode.status.value() == statusCode.value())
                .findFirst()
                .orElse(statusCode.is4xxClientError() ? INVALID_INPUT : INTERNAL_ERROR);
    }
}
