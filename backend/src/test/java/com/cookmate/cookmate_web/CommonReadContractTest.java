package com.cookmate.cookmate_web;

import com.cookmate.cookmate_web.domain.global.config.DatabaseMessageSource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * @file        CommonReadContractTest.java
 * @description 격리 PostgreSQL에서 공통 조회 API와 메시지 치환 검증
 * @author      강보람
 * @since       2026-11-23
 * @version     1.0
 */
@SpringBootTest(properties = "spring.sql.init.mode=never")
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "COOKMATE_TEST_DB_URL",
        matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/cookmate_p001_[a-z0-9]+[?]currentSchema=cookmate")
class CommonReadContractTest {

    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> System.getenv("COOKMATE_TEST_DB_URL"));
        properties.add("spring.datasource.username", () -> "cookmate");
        properties.add("spring.datasource.password", () -> "");
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private DatabaseMessageSource messageSource;
    @Autowired
    private PasswordEncoder passwords;

    private long userSn;
    private String userKey;

    @BeforeEach
    void insertAuditUser() {
        userKey = "p002_" + UUID.randomUUID().toString().substring(0, 8);
        userSn = jdbc.queryForObject("""
                INSERT INTO us_users (lgn_id, user_key, user_nm, user_brth, telno, gndr_cd, pswd, nickname)
                VALUES (?, ?, 'Fixture', '2000-01-01', '0000000000', '03', ?, ?) RETURNING user_sn
                """, Long.class, userKey, userKey, passwords.encode(UUID.randomUUID().toString()), userKey);
    }

    @Test
    void messageApiAndServerLookupShareTheActiveMessageContract() throws Exception {
        jdbc.update("""
                INSERT INTO cm_cmmn_msg (msg_cd, msg_cn, msg_domain, msg_ty, rgtr_sn, mdfr_sn, mdfcn_dt, del_yn)
                VALUES ('p002.active', 'Hello {0}', 'TEST', '01', ?, ?, CURRENT_TIMESTAMP, 'N'),
                       ('p002.deleted', 'Deleted message', 'TEST', '03', ?, NULL, NULL, 'Y')
                """, userSn, userSn, userSn);

        JsonNode messages = response("/common/messages");
        assertThat(fieldValues(messages, "msgCd")).contains("p002.active").doesNotContain("p002.deleted");
        JsonNode item = find(messages, "msgCd", "p002.active");
        assertThat(item.path("msgCn").asText()).isEqualTo("Hello {0}");
        assertThat(item.path("msgDomain").asText()).isEqualTo("TEST");
        assertThat(item.path("msgTy").isTextual()).isTrue();
        assertThat(item.path("msgTy").asText()).isEqualTo("01");
        assertThat(item.path("rgtrKey").asText()).isEqualTo(userKey);
        assertThat(item.path("mdfrKey").asText()).isEqualTo(userKey);
        assertThat(item.path("regDt").isTextual()).isTrue();
        assertThat(item.path("mdfcnDt").isTextual()).isTrue();
        assertThat(item.has("rgtrSn")).isFalse();
        assertThat(messageSource.getMessage("p002.active", new Object[]{"CookMate"}, Locale.KOREAN))
                .isEqualTo("Hello CookMate");
        assertThat(messageSource.getMessage("p002.deleted", null, "fallback", Locale.KOREAN))
                .isEqualTo("fallback");
    }

    @Test
    void codesUsePathGroupAndHideInactiveOrDeletedMasterAndDetailRows() throws Exception {
        jdbc.update("""
                INSERT INTO cm_cmmn_master_cd (grp_cd, cd_nm, rgtr_sn, use_yn, del_yn)
                VALUES ('P002_ACTIVE', 'Active', ?, 'Y', 'N'),
                       ('P002_DISABLED', 'Disabled', ?, 'N', 'N'),
                       ('P002_DELETED', 'Deleted', ?, 'Y', 'Y')
                """, userSn, userSn, userSn);
        jdbc.update("""
                INSERT INTO cm_cmmn_detail_cd (grp_cd, cd, cd_nm, sort_seq, rgtr_sn, use_yn, del_yn)
                VALUES ('P002_ACTIVE', '03', 'Third', 7, ?, 'Y', 'N'),
                       ('P002_ACTIVE', '01', 'First', 6, ?, 'Y', 'N'),
                       ('P002_ACTIVE', '02', 'Second', 7, ?, 'Y', 'N'),
                       ('P002_ACTIVE', '04', 'Disabled detail', 2, ?, 'N', 'N'),
                       ('P002_ACTIVE', '05', 'Deleted detail', 3, ?, 'Y', 'Y'),
                       ('P002_DISABLED', '01', 'Hidden by master', 1, ?, 'Y', 'N'),
                       ('P002_DELETED', '01', 'Hidden by master', 1, ?, 'Y', 'N')
                """, userSn, userSn, userSn, userSn, userSn, userSn, userSn);

        JsonNode codes = response("/common/code/P002_ACTIVE?grpCd=P002_DISABLED");
        assertThat(fieldValues(codes, "cd")).containsExactly("01", "02", "03");
        assertThat(codes.get(0).path("cd").isTextual()).isTrue();
        assertThat(codes.get(0).path("cdNm").asText()).isEqualTo("First");
        assertThat(codes.get(0).path("sortOrd").intValue()).isEqualTo(6);
        for (String group : List.of("P002_DISABLED", "P002_DELETED", "P002_MISSING")) {
            mvc.perform(get("/common/code/{grpCd}", group))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(0));
        }
    }

    @Test
    void menuSortsBySequenceAndKeepsStringParentIdAndGroupCodes() throws Exception {
        Long parentSn = jdbc.queryForObject("""
                INSERT INTO cm_menu (menu_id, menu_nm, menu_grp_cd, sort_seq, rgtr_sn)
                VALUES ('p002_parent','Parent','01',4,?) RETURNING menu_sn
                """, Long.class, userSn);
        jdbc.update("""
                INSERT INTO cm_menu (menu_id, up_menu_sn, menu_nm, menu_url, menu_grp_cd, sort_seq, rgtr_sn, use_yn, del_yn)
                VALUES ('p002_child', ?, 'Child','/recipes/list','02',4,?,'Y','N'),
                       ('p002_first', NULL,'First','/main','03',3,?,'Y','N'),
                       ('p002_disabled',NULL,'Disabled',NULL,'02',1,?,'N','N'),
                       ('p002_deleted',NULL,'Deleted',NULL,'03',2,?,'Y','Y')
                """, parentSn, userSn, userSn, userSn, userSn);

        JsonNode menus = response("/menu/list");
        assertThat(fieldValues(menus, "menuId").stream().filter(id -> id.startsWith("p002_")))
                .containsExactly("p002_first", "p002_parent", "p002_child");
        JsonNode parent = find(menus, "menuId", "p002_parent");
        JsonNode child = find(menus, "menuId", "p002_child");
        assertThat(parent.path("upMenuId").isNull()).isTrue();
        assertThat(child.path("upMenuId").asText()).isEqualTo("p002_parent");
        assertThat(child.path("menuGrpCd").isTextual()).isTrue();
        assertThat(child.path("menuGrpCd").asText()).isEqualTo("02");
        assertThat(child.path("menuUrl").asText()).isEqualTo("/recipes/list");
        assertThat(child.path("sortOrd").intValue()).isEqualTo(4);
        assertThat(child.has("menuSn")).isFalse();
    }

    private JsonNode response(String url) throws Exception {
        return json.readTree(mvc.perform(get(url)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private List<String> fieldValues(JsonNode array, String field) {
        return StreamSupport.stream(array.spliterator(), false).map(item -> item.path(field).asText()).toList();
    }

    private JsonNode find(JsonNode array, String field, String value) {
        return StreamSupport.stream(array.spliterator(), false)
                .filter(item -> value.equals(item.path(field).asText())).findFirst().orElseThrow();
    }
}
