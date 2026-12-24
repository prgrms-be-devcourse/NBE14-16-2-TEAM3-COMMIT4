package com.back.domain.reference.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JobCategoryTest {

    /** 값은 DB 에 이름 그대로 저장되고 job_category 칸은 VARCHAR(20) 이다. */
    @Test
    @DisplayName("직무는 26개이고 저장 칸에 들어가는 길이다")
    void values() {
        assertThat(Arrays.stream(JobCategory.values()).map(Enum::name))
                .containsExactlyInAnyOrder(
                        "BACKEND",
                        "FRONTEND",
                        "FULLSTACK",
                        "MOBILE",
                        "DATA",
                        "INFRA",
                        "DEV_OTHER",
                        "PLANNING",
                        "MARKETING",
                        "DESIGN",
                        "CONTENT",
                        "HR_ADMIN",
                        "ACCOUNTING",
                        "LEGAL",
                        "FINANCE",
                        "SALES",
                        "CUSTOMER_SUPPORT",
                        "LOGISTICS",
                        "PRODUCTION",
                        "ENGINEERING",
                        "CONSTRUCTION",
                        "HEALTHCARE",
                        "EDUCATION",
                        "PUBLIC_WELFARE",
                        "PERSONAL_SERVICE",
                        "OTHER")
                .allMatch(name -> name.length() <= 20);
    }
}
