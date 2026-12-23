package com.back.domain.posting.entity;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.ai.entity.AiCallLog;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.analysis.entity.TailoredAnalysisDocument;
import com.back.domain.analysis.entity.TailoredAnalysisItem;
import com.back.domain.recommendation.entity.RecommendationMatch;
import com.back.domain.recommendation.entity.RecommendationScore;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.entity.Skill;
import com.back.domain.reference.entity.TalentTag;
import com.back.support.IntegrationTest;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 공고, 추천, 분석, AI 호출 엔티티의 칸을 실제 MySQL 의 칸과 하나씩 비교한다.
 *
 * <p>ddl-auto=validate 는 길이와 NULL 을 보지 않고, 엔티티에 빠뜨린 칸도 알려 주지 않아서 따로 확인한다.
 */
@IntegrationTest
class BPartColumnMappingTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @ParameterizedTest
    @ValueSource(
            classes = {
                Skill.class,
                Region.class,
                TalentTag.class,
                Company.class,
                JobPosting.class,
                JobPostingSkill.class,
                PostingRequirement.class,
                PostingRequirementSkill.class,
                RecommendationScore.class,
                RecommendationMatch.class,
                TailoredAnalysis.class,
                TailoredAnalysisDocument.class,
                TailoredAnalysisItem.class,
                AiCallLog.class
            })
    @DisplayName("엔티티의 칸 이름, NULL, 길이, 소수 자릿수가 DB 와 같다")
    void columnsMatchDatabase(Class<?> entity) {
        String table = entity.getAnnotation(Table.class).name();

        assertThat(entityColumns(entity)).isNotEmpty().isEqualTo(databaseColumns(table));
    }

    /** 칸 이름 → "NULL 여부와 크기". 크기는 글자 칸이면 길이, 소수 칸이면 자릿수다. */
    private Map<String, String> entityColumns(Class<?> entity) {
        Map<String, String> columns = new TreeMap<>();
        Arrays.stream(entity.getDeclaredFields()).forEach(field -> {
            JoinColumn join = field.getAnnotation(JoinColumn.class);
            Column column = field.getAnnotation(Column.class);
            if (join != null) {
                columns.put(join.name(), describe(join.nullable(), ""));
            } else if (column != null) {
                columns.put(column.name(), describe(column.nullable(), size(field, column)));
            } else if (field.isAnnotationPresent(Id.class)) {
                columns.put(field.getName(), describe(false, ""));
            }
        });
        return columns;
    }

    private String size(Field field, Column column) {
        if (field.getType() == BigDecimal.class) {
            return column.precision() + "," + column.scale();
        }
        if (!column.columnDefinition().isEmpty()) {
            return column.columnDefinition().toLowerCase(Locale.ROOT);
        }
        return field.getType() == String.class || field.getType().isEnum() ? String.valueOf(column.length()) : "";
    }

    private Map<String, String> databaseColumns(String table) {
        Map<String, String> columns = new TreeMap<>();
        jdbcTemplate.query(
                """
                select column_name as name, is_nullable as nullable, data_type as type,
                       character_maximum_length as len, numeric_precision as prec, numeric_scale as sc
                from information_schema.columns
                where table_schema = database() and table_name = ?
                """,
                row -> {
                    String type = row.getString("type");
                    String size = switch (type) {
                        case "varchar", "char" -> row.getString("len");
                        case "decimal" -> row.getString("prec") + "," + row.getString("sc");
                        case "text", "mediumtext", "longtext" -> type;
                        default -> "";
                    };
                    columns.put(row.getString("name"), describe("YES".equals(row.getString("nullable")), size));
                },
                table);
        return columns;
    }

    private String describe(boolean nullable, String size) {
        return ((nullable ? "NULL " : "NOT NULL ") + size).trim();
    }
}
