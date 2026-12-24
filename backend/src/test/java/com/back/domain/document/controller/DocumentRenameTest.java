package com.back.domain.document.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 문서 이름 바꾸기. */
@IntegrationTest
@AutoConfigureMockMvc
class DocumentRenameTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;
    private Long documentId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        documentId = fixture.addDocument(userId, "RESUME", "옛 이름");
        fixture.addVersion(documentId, 1, "메모", "본문");
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("이름을 바꾸면 200 과 문서 상세를 준다. last_version_no 와 남의 문서는 그대로다")
    void rename() throws Exception {
        jdbc.update("update documents set last_version_no = 7 where id = ?", documentId);
        Long others = fixture.addDocument(fixture.createUser(), "RESUME", "옛 이름");

        String body = rename(documentId, json("새 이름"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("새 이름"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        mockMvc.perform(get("/api/v1/documents/" + documentId).with(login()))
                .andExpect(content().json(body, JsonCompareMode.STRICT));
        assertThat(jdbc.queryForMap("select name, last_version_no from documents where id = ?", documentId))
                .isEqualTo(Map.of("name", "새 이름", "last_version_no", 7));
        assertThat(nameOf(others)).isEqualTo("옛 이름");
    }

    @Test
    @DisplayName("지금과 같은 이름, 다른 문서와 같은 이름, 100자 이름도 된다")
    void allowedNames() throws Exception {
        fixture.addDocument(userId, "RESUME", "겹치는 이름");

        for (String name : List.of("옛 이름", "겹치는 이름", "가".repeat(100))) {
            rename(documentId, json(name)).andExpect(status().isOk());
            assertThat(nameOf(documentId)).isEqualTo(name);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"name\": null}", "{\"name\": \"\"}", "{\"name\": \"  \"}", "", "TOO_LONG"})
    @DisplayName("이름이 없거나 비었거나 101자면 400 이고 이름은 그대로다")
    void badName(String body) throws Exception {
        rename(documentId, body.equals("TOO_LONG") ? json("가".repeat(101)) : body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));

        assertThat(nameOf(documentId)).isEqualTo("옛 이름");
    }

    @Test
    @DisplayName("없는 문서와 남의 문서는 똑같이 404 이고 이름은 그대로다")
    void notFound() throws Exception {
        Long others = fixture.addDocument(fixture.createUser(), "RESUME", "남의 문서");

        for (Long id : List.of(others, Long.MAX_VALUE)) {
            rename(id, json("새 이름"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
        assertThat(nameOf(others)).isEqualTo("남의 문서");
    }

    private String nameOf(Long id) {
        return jdbc.queryForObject("select name from documents where id = ?", String.class, id);
    }

    private static String json(String name) {
        return "{\"name\": \"" + name + "\"}";
    }

    private ResultActions rename(Long id, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/documents/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .with(login()));
    }

    private RequestPostProcessor login() {
        return authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()));
    }
}
