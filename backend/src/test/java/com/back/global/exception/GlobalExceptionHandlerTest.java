package com.back.global.exception;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("BusinessException 은 에러 코드의 상태와 코드로 응답한다")
    void businessException() throws Exception {
        mockMvc.perform(get("/test/not-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.error.message").value(ErrorCode.NOT_FOUND.getMessage()))
                .andExpect(jsonPath("$.error.details").doesNotExist())
                .andExpect(jsonPath("$.error.fieldErrors").doesNotExist());
    }

    @Test
    @DisplayName("BusinessException 에 details 를 넣으면 error.details 로 나간다")
    void businessExceptionWithDetails() throws Exception {
        mockMvc.perform(get("/test/details"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.error.details.applicationIds[0]").value(3))
                .andExpect(jsonPath("$.error.details.applicationIds[1]").value(7));
    }

    @Test
    @DisplayName("details 에 null 값이 있어도 원래 상태(500 이 아님)로 응답하고 null 도 그대로 나간다")
    void businessExceptionWithNullDetail() throws Exception {
        mockMvc.perform(get("/test/null-detail"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.error.details.provider").value("KAKAO"))
                .andExpect(jsonPath("$.error.details", org.hamcrest.Matchers.hasKey("reason")))
                .andExpect(jsonPath("$.error.details.reason").isEmpty());
    }

    @Test
    @DisplayName("입력값 검증에 실패하면 400 과 실패한 필드 목록을 돌려준다")
    void validation() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("name"));
    }

    @Test
    @DisplayName("지원하지 않는 Content-Type 은 415 로 응답한다")
    void unsupportedMediaType() throws Exception {
        mockMvc.perform(post("/test/validate").contentType(MediaType.TEXT_PLAIN).content("name"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    @DisplayName("필수 헤더가 없으면 400 으로 응답한다")
    void missingHeader() throws Exception {
        mockMvc.perform(get("/test/header"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("지원하지 않는 요청 방식은 405 와 Allow 헤더로 응답한다")
    void methodNotAllowed() throws Exception {
        mockMvc.perform(post("/test/not-found"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, "GET"))
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    @DisplayName("예상하지 못한 예외는 500 으로 응답하고 내부 메시지를 숨긴다")
    void unexpected() throws Exception {
        mockMvc.perform(get("/test/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.error.message").value(ErrorCode.INTERNAL_ERROR.getMessage()));
    }

    @Test
    @DisplayName("스프링이 낸 409 는 저장 공간 에러가 아니라 공통 코드로 응답한다")
    void springConflict() throws Exception {
        mockMvc.perform(get("/test/spring-conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.message").value(ErrorCode.INVALID_INPUT.getMessage()));
    }

    @Test
    @DisplayName("직접 던진 STORAGE_LIMIT_EXCEEDED 는 그대로 나간다")
    void storageLimit() throws Exception {
        mockMvc.perform(get("/test/storage-limit"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STORAGE_LIMIT_EXCEEDED"));
    }

    @RestController
    static class TestController {

        @GetMapping("/test/not-found")
        void notFound() {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }

        @GetMapping("/test/details")
        void details() {
            throw new BusinessException(
                    ErrorCode.NOT_FOUND, java.util.Map.of("applicationIds", java.util.List.of(3, 7)));
        }

        @GetMapping("/test/null-detail")
        void nullDetail() {
            java.util.Map<String, Object> details = new java.util.LinkedHashMap<>();
            details.put("provider", "KAKAO");
            details.put("reason", null);
            throw new BusinessException(ErrorCode.NOT_FOUND, details);
        }

        @PostMapping("/test/validate")
        void validate(@Valid @RequestBody NameRequest request) {}

        @GetMapping("/test/header")
        void header(@RequestHeader("X-Required") String value) {}

        @GetMapping("/test/spring-conflict")
        void springConflict() {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }

        @GetMapping("/test/storage-limit")
        void storageLimit() {
            throw new BusinessException(ErrorCode.STORAGE_LIMIT_EXCEEDED);
        }

        @GetMapping("/test/boom")
        void boom() {
            throw new IllegalStateException("내부 정보");
        }
    }

    record NameRequest(@NotBlank String name) {}
}
