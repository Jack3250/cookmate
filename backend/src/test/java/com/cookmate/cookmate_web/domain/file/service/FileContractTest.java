package com.cookmate.cookmate_web.domain.file.service;

import com.cookmate.cookmate_web.domain.file.dto.FileDTO;
import com.cookmate.cookmate_web.domain.file.mapper.FileMapper;
import com.cookmate.cookmate_web.domain.file.scheduler.FileDeleteScheduler;
import com.cookmate.cookmate_web.domain.global.error.CustomException;
import com.cookmate.cookmate_web.domain.global.error.ErrorCode;
import com.cookmate.cookmate_web.domain.users.dto.SessionUser;
import com.cookmate.cookmate_web.domain.users.dto.UserDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.CronTask;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @file        FileContractTest.java
 * @description 격리 PostgreSQL과 임시 파일 저장소에서 파일 API 검증
 * @author      강보람
 * @since       2026-11-23
 * @version     1.0
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "server.servlet.session.cookie.secure=false",
                "spring.sql.init.mode=never"})
@EnabledIfEnvironmentVariable(named = "COOKMATE_TEST_DB_URL",
        matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/cookmate_p001_[a-z0-9]+[?]currentSchema=cookmate")
class FileContractTest {

    private static final int MIB = 1024 * 1024;
    private static final Path STORAGE = tempStorage();

    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url", () -> System.getenv("COOKMATE_TEST_DB_URL"));
        props.add("spring.datasource.username", () -> "cookmate");
        props.add("spring.datasource.password", () -> "");
        props.add("file.upload-dir", STORAGE::toString);
        props.add("file.cleanup.storage-dir", STORAGE::toString);
        props.add("file.cleanup.database", () -> URI.create(System.getenv("COOKMATE_TEST_DB_URL").substring(5)).getPath().substring(1));
        props.add("file.cleanup.schema", () -> "cookmate");
        props.add("file.cleanup.role", () -> "cookmate");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private FileService files;
    @MockitoSpyBean
    private FileStorage storage;
    @MockitoSpyBean
    private FileMapper mapper;
    @Autowired
    private FileCleanupService cleaner;

    @AfterAll
    static void cleanStorage() throws IOException {
        try (var paths = Files.walk(STORAGE)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    @Test
    void uploadUsesIdentityAndSessionAndSupportsSameNamesAndConcurrentAppend() throws Exception {
        Account owner = account("01");
        Account other = account("01");
        Browser browser = login(owner);
        byte[] png = png();
        String group = group(browser, null, List.of(new Part("same.png", png)), other.key());
        long groupSn = groupSn(group);
        String firstId = fileIds(groupSn).get(0);

        assertThat(groupSn).isPositive();
        assertThat(jdbc.queryForObject("SELECT rgtr_sn FROM cm_file_group WHERE file_grp_sn=?", Long.class, groupSn))
                .isEqualTo(owner.sn());
        assertThat(jdbc.queryForObject("SELECT rgtr_sn FROM cm_file_detail WHERE file_id=?", Long.class, firstId))
                .isEqualTo(owner.sn());
        assertThat(jdbc.queryForObject("SELECT file_sn FROM cm_file_detail WHERE file_id=?", Long.class, firstId))
                .isPositive();

        var csrf = browser.csrf();
        Callable<HttpResponse<byte[]>> add = () -> browser.upload(
                group, List.of(new Part("same.png", png)), null, csrf);
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (var future : pool.invokeAll(List.of(add, add))) {
                var response = future.get(15, TimeUnit.SECONDS);
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(text(response)).isEqualTo(group);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(sortValues(groupSn)).containsExactly(1, 2, 3);
        assertThat(jdbc.queryForList("SELECT file_save_nm FROM cm_file_detail WHERE file_grp_sn=?", String.class, groupSn))
                .hasSize(3).doesNotHaveDuplicates();

        var download = browser.get("/files/download/" + firstId);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).containsExactly(png);
        assertThat(download.headers().firstValue("Content-Disposition").orElseThrow())
                .startsWith("attachment").contains("same.png");
        var image = browser.get("/files/view/" + firstId);
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(image.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(new Browser().get("/files/view/" + firstId).statusCode()).isEqualTo(404);

        assertThat(browser.delete("/files/delete/" + firstId)).isEqualTo(200);
        group(browser, group, List.of(new Part("same.png", png)), null);
        assertThat(sortValues(groupSn)).containsExactly(1, 2, 3, 4);
    }

    @Test
    void groupAndFileDeletionAreScopedAndPhysicalFilesAreRetained() throws Exception {
        Account owner = account("01");
        Account other = account("01");
        Browser browser = login(owner);
        Browser stranger = login(other);
        byte[] png = png();
        String group = group(browser, null, List.of(new Part("one.png", png), new Part("two.png", png)), null);
        String unrelated = group(browser, null, List.of(new Part("unrelated.png", png)), null);
        List<String> ids = fileIds(groupSn(group));
        String unrelatedId = fileIds(groupSn(unrelated)).get(0);
        Path retained = pathFor(ids.get(0));
        Path retainedByHistory = pathFor(ids.get(1));


        assertThat(stranger.upload(group, List.of(new Part("third.png", png)), null, stranger.csrf()).statusCode())
                .isEqualTo(403);
        assertThat(stranger.delete("/files/delete/" + ids.get(0))).isEqualTo(403);
        assertThat(stranger.delete("/files/delete/group/" + group)).isEqualTo(403);
        // 기존 레시피 첨부 어댑터에 다른 그룹 ID를 섞어도 앞선 변경까지 롤백한다.
        var context = SecurityContextHolder.createEmptyContext();
        var user = UserDTO.UserInfo.builder().userSn(owner.sn()).userKey(owner.key()).userRoleCd("01").build();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SessionUser(user), null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            assertThatThrownBy(() -> files.updateFiles(group, List.of(), List.of(ids.get(0), unrelatedId), owner.key()))
                    .isInstanceOfSatisfying(CustomException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FILE_ACCESS_DENIED));
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(browser.get("/files/view/" + ids.get(0)).statusCode()).isEqualTo(200);

        assertThat(browser.delete("/files/delete/" + ids.get(0))).isEqualTo(200);
        assertThat(browser.delete("/files/delete/" + ids.get(0))).isEqualTo(404);
        assertThat(browser.get("/files/download/" + ids.get(0)).statusCode()).isEqualTo(404);
        assertThat(browser.delete("/files/delete/group/" + group)).isEqualTo(200);
        assertThat(browser.delete("/files/delete/group/" + group)).isEqualTo(404);
        assertThat(browser.get("/files/view/" + ids.get(1)).statusCode()).isEqualTo(404);
        assertThat(browser.get("/files/view/" + unrelatedId).statusCode()).isEqualTo(200);
        assertThat(retained).exists();
        assertThat(retainedByHistory).exists();

        jdbc.update("""
                INSERT INTO rc_recipe_hst (recipe_sn,recipe_id,view_cnt,file_grp_sn,rgtr_sn,reg_dt,
                                           del_yn,recipe_status_cd,open_yn,chg_ymd,chg_hms,chg_se_cd)
                VALUES (1,?,0,?,?,CURRENT_TIMESTAMP,'N','02','Y','20261123','000000','02')
                """, "h" + uuid(), groupSn(unrelated), owner.sn());
        assertThat(browser.delete("/files/delete/" + unrelatedId)).isEqualTo(403);
        assertThat(browser.delete("/files/delete/group/" + unrelated)).isEqualTo(403);
        assertThat(browser.upload(unrelated, List.of(new Part("extra.png", png)), null, browser.csrf()).statusCode())
                .isEqualTo(403);
        assertThat(browser.get("/files/view/" + unrelatedId).statusCode()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rc_recipe_hst WHERE file_grp_sn=?",
                Integer.class, groupSn(unrelated))).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT del_yn FROM cm_file_detail WHERE file_grp_sn=?", String.class, groupSn(group)))
                .containsOnly("Y");
    }

    @Test
    void recipeAndStepVisibilityRequirePublicationAndActiveRows() throws Exception {
        Account uploader = account("01");
        Account author = account("01");
        Browser upload = login(uploader);
        Browser owner = login(author);
        Browser anonymous = new Browser();
        byte[] png = png();
        String group = group(upload, null, List.of(new Part("main.png", png)), null);
        String stepGroup = group(upload, null, List.of(new Part("step.png", png)), null);
        String imageId = fileIds(groupSn(group)).get(0);
        String stepId = fileIds(groupSn(stepGroup)).get(0);
        Long recipeSn = jdbc.queryForObject("""
                INSERT INTO rc_recipe (recipe_id, file_grp_sn, rgtr_sn, recipe_status_cd, open_yn)
                VALUES (?, ?, ?, '01', 'Y') RETURNING recipe_sn
                """, Long.class, "r" + uuid(), groupSn(group), author.sn());
        jdbc.update("INSERT INTO rc_recipe_step (recipe_sn, step_cn, file_grp_sn) VALUES (?, 'Step', ?)",
                recipeSn, groupSn(stepGroup));

        assertThat(anonymous.get("/files/view/" + imageId).statusCode()).isEqualTo(404);
        assertThat(anonymous.get("/files/download/" + stepId).statusCode()).isEqualTo(404);
        assertThat(upload.get("/files/view/" + imageId).statusCode()).isEqualTo(404);
        assertThat(owner.get("/files/download/" + imageId).statusCode()).isEqualTo(200);
        assertThat(owner.get("/files/view/" + stepId).statusCode()).isEqualTo(200);

        jdbc.update("UPDATE rc_recipe SET recipe_status_cd='02', open_yn='N' WHERE recipe_sn=?", recipeSn);
        assertThat(anonymous.get("/files/view/" + imageId).statusCode()).isEqualTo(404);
        jdbc.update("UPDATE rc_recipe SET open_yn='Y' WHERE recipe_sn=?", recipeSn);
        assertThat(anonymous.get("/files/view/" + imageId).statusCode()).isEqualTo(200);
        assertThat(anonymous.get("/files/view/" + stepId).statusCode()).isEqualTo(200);
        jdbc.update("UPDATE rc_recipe_step SET del_yn='Y' WHERE recipe_sn=?", recipeSn);
        assertThat(anonymous.get("/files/view/" + stepId).statusCode()).isEqualTo(404);

        // 첨부를 등록하지 않은 콘텐츠 소유자도 논리삭제 가능하다.
        assertThat(owner.delete("/files/delete/" + imageId)).isEqualTo(200);
        assertThat(pathFor(imageId)).exists();
        Browser administrator = login(account("02"));
        assertThat(administrator.delete("/files/delete/group/" + stepGroup)).isEqualTo(200);
    }

    @Test
    void unauthenticatedAndDisguisedAndOutOfRootFilesAreRejected() throws Exception {
        Browser anonymous = new Browser();
        byte[] png = png();
        assertThat(anonymous.upload(null, List.of(new Part("one.png", png)), null, anonymous.csrf()).statusCode())
                .isEqualTo(401);
        assertThat(anonymous.delete("/files/delete/missing-file")).isEqualTo(401);
        assertThat(anonymous.get("/files/download/missing-file").statusCode()).isEqualTo(404);

        Browser browser = login(account("01"));
        assertThat(browser.upload(null, List.of(new Part("image.png", "<html>".getBytes(StandardCharsets.UTF_8))),
                null, browser.csrf()).statusCode()).isEqualTo(400);
        assertThat(browser.upload(null, List.of(new Part("mismatch.jpg", png)), null, browser.csrf()).statusCode())
                .isEqualTo(400);
        String group = group(browser, null, List.of(new Part("stored.png", png)), null);
        long groupSn = groupSn(group);
        String id = fileIds(groupSn).get(0);
        Path original = pathFor(id);

        jdbc.update("UPDATE cm_file_detail SET file_ext='jpg' WHERE file_id=?", id);
        assertThat(browser.get("/files/view/" + id).statusCode()).isEqualTo(400);
        assertThat(browser.get("/files/download/" + id).statusCode()).isEqualTo(200);
        jdbc.update("UPDATE cm_file_detail SET file_ext='png', file_save_nm=? WHERE file_id=?",
                "../" + original.getFileName(), id);
        assertThat(browser.get("/files/download/" + id).statusCode()).isEqualTo(404);
        jdbc.update("UPDATE cm_file_detail SET file_save_nm=? WHERE file_id=?", original.getFileName().toString(), id);
        jdbc.update("UPDATE cm_file_group SET file_path='../outside' WHERE file_grp_sn=?", groupSn);
        assertThat(browser.get("/files/view/" + id).statusCode()).isEqualTo(404);
        assertThat(original).exists();
    }

    @Test
    void multipartBoundsReturn413ThroughTheRealServlet() throws Exception {
        Browser browser = login(account("01"));
        JsonNode csrf = browser.csrf();
        byte[] atLimit = Arrays.copyOf(png(), 2 * MIB);
        String group = group(browser, null, List.of(new Part("exact.png", atLimit)), null);
        assertThat(jdbc.queryForObject("SELECT file_size FROM cm_file_detail WHERE file_grp_sn=?", Long.class, groupSn(group)))
                .isEqualTo(2L * MIB);

        assertLimit(browser.upload(null, List.of(new Part("too-large.png", Arrays.copyOf(atLimit, atLimit.length + 1))),
                null, csrf));
        assertLimit(browser.upload(null, Collections.nCopies(11, new Part("many.png", png())), null, csrf));
        assertLimit(browser.upload(null, Collections.nCopies(11, new Part("total.png", atLimit)), null, csrf));
        // 각 파트는 2MiB지만 multipart 본문은 25MiB를 초과한다. HTTP BodyPublisher는 청크 전송을 사용한다.
        assertLimit(browser.upload(null, Collections.nCopies(13, new Part("request.png", atLimit)), null, csrf));

        MultipartFile measuredSize = mock(MultipartFile.class);
        when(measuredSize.getSize()).thenReturn(2L * MIB + 1);
        assertThatThrownBy(() -> files.validateUploadLimits(Collections.nCopies(10, measuredSize)))
                .isInstanceOfSatisfying(CustomException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FILE_UPLOAD_LIMIT));
    }

    @Test
    void partialDiskFailureRollsBackMetadataAndCompensatesBothNewFiles() throws Exception {
        Account owner = account("01");
        Browser browser = login(owner);
        int beforeGroups = count("cm_file_group", owner.sn());
        int beforeDetails = count("cm_file_detail", owner.sn());
        List<Path> beforeFiles = storedFiles();
        doAnswer(invocation -> {
            Object saved = invocation.callRealMethod();
            List<Path> pending = invocation.getArgument(3);
            if (pending.size() == 2) throw new IOException("Injected second write failure");
            return saved;
        }).when(storage).write(anyString(), anyString(), any(byte[].class), anyList());

        byte[] png = png();
        var response = browser.upload(null, List.of(new Part("first.png", png), new Part("second.png", png)),
                null, browser.csrf());
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(count("cm_file_group", owner.sn())).isEqualTo(beforeGroups);
        assertThat(count("cm_file_detail", owner.sn())).isEqualTo(beforeDetails);
        assertThat(storedFiles()).containsExactlyInAnyOrderElementsOf(beforeFiles);
    }

    private int count(String table, long userSn) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE rgtr_sn=?", Integer.class, userSn);
    }

    private void assertLimit(HttpResponse<byte[]> response) throws IOException {
        assertThat(response.statusCode()).isEqualTo(413);
        JsonNode error = json.readTree(response.body());
        assertThat(error.path("status").intValue()).isEqualTo(413);
        assertThat(error.path("message").asText()).contains("2MiB", "10개", "20MiB", "25MiB");
        assertThat(error.path("errors").isArray()).isTrue();
    }

    @Test
    void cleanupUsesInclusiveDeletionBoundaryAndRetainsGroupMetadata() throws Exception {
        Account author = account("01");
        LocalDateTime cutoff = cutoff();
        long group = cleanupGroup(author.sn(), "2030/01/02", "Y");
        CleanupFile fresh = cleanupFile(group, author.sn(), "Y", cutoff.plusNanos(1000));
        CleanupFile exact = cleanupFile(group, author.sn(), "Y", cutoff);
        CleanupFile old = cleanupFile(group, author.sn(), "Y", cutoff.minusDays(1));
        CleanupFile active = cleanupFile(group, author.sn(), "N", cutoff.minusDays(1));
        CleanupFile missingDate = cleanupFile(group, author.sn(), "Y", null);
        CleanupFile infinite = cleanupFile(group, author.sn(), "Y", null);
        CleanupFile inconsistent = cleanupFile(group, author.sn(), "Y", cutoff);
        jdbc.update("UPDATE cm_file_detail SET reg_dt=del_dt + INTERVAL '1 second' WHERE file_sn=?",
                inconsistent.candidate().fileSn());
        jdbc.update("UPDATE cm_file_detail SET del_dt='-infinity' WHERE file_sn=?", infinite.candidate().fileSn());

        assertThat(mapper.selectCleanupCandidates(cutoff, 0)).contains(exact.candidate(), old.candidate())
                .doesNotContain(fresh.candidate(), active.candidate(), missingDate.candidate(), infinite.candidate(), inconsistent.candidate());
        for (CleanupFile file : List.of(exact, old)) {
            assertThat(cleaner.deleteExpiredFile(file.candidate(), cutoff)).isTrue();
            assertThat(file.path()).doesNotExist();
            assertThat(metadata(file)).isZero();
            assertThat(cleaner.deleteExpiredFile(file.candidate(), cutoff)).isFalse();
        }
        for (CleanupFile file : List.of(fresh, active, missingDate, infinite, inconsistent)) {
            assertThat(cleaner.deleteExpiredFile(file.candidate(), cutoff)).isFalse();
            assertThat(file.path()).exists();
            assertThat(metadata(file)).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("SELECT del_yn FROM cm_file_group WHERE file_grp_sn=?", String.class, group))
                .isEqualTo("Y");
    }

    @Test
    void everyHistoricalAndCurrentReferenceProtectsTheWholeGroup() throws Exception {
        long actor = account("01").sn();
        LocalDateTime cutoff = cutoff();
        long[] groups = new long[10];
        List<CleanupFile> protectedFiles = new ArrayList<>();
        for (int i = 0; i < groups.length; i++) {
            groups[i] = cleanupGroup(actor, "2030/01/03", "Y");
            protectedFiles.add(cleanupFile(groups[i], actor, "Y", cutoff));
        }
        protectedFiles.add(cleanupFile(groups[0], actor, "Y", cutoff.minusDays(5)));

        jdbc.update("""
                INSERT INTO us_users_hst (user_sn,lgn_id,user_key,user_nm,user_brth,telno,gndr_cd,pswd,pswd_err_cnt,
                    nickname,file_grp_sn,reg_dt,del_yn,mrkt_agre_yn,user_role_cd,user_status_cd,chg_ymd,chg_hms,chg_se_cd)
                SELECT user_sn,lgn_id,user_key,user_nm,user_brth,telno,gndr_cd,pswd,pswd_err_cnt,nickname,
                       ?,reg_dt,'Y',mrkt_agre_yn,user_role_cd,user_status_cd,'20300103','000000','03'
                FROM us_users WHERE user_sn=?
                """, groups[0], actor);
        jdbc.update("""
                INSERT INTO rc_recipe_hst (recipe_sn,recipe_id,file_grp_sn,view_cnt,rgtr_sn,reg_dt,del_yn,
                    recipe_status_cd,open_yn,chg_ymd,chg_hms,chg_se_cd)
                VALUES (1,?,?,0,?,CURRENT_TIMESTAMP,'Y','02','N','20300103','000000','03')
                """, uuid(), groups[1], actor);
        jdbc.update("""
                INSERT INTO rc_recipe_step_hst (step_sn,recipe_sn,step_seq,step_cn,file_grp_sn,del_yn,chg_ymd,chg_hms,chg_se_cd)
                VALUES (1,1,1,'fixture',?,'Y','20300103','000000','03')
                """, groups[2]);
        jdbc.update("""
                INSERT INTO rc_recipe_review_hst (review_sn,review_id,recipe_sn,review_ttl,review_cn,rating,file_grp_sn,
                    rgtr_sn,reg_dt,del_yn,chg_ymd,chg_hms,chg_se_cd)
                VALUES (1,?,1,'fixture','fixture',5,?,?,CURRENT_TIMESTAMP,'Y','20300103','000000','03')
                """, uuid(), groups[3], actor);
        jdbc.update("""
                INSERT INTO bd_posts_hst (post_sn,post_id,bbs_sn,post_ttl,post_cn,file_grp_sn,view_cnt,rgtr_sn,
                    reg_dt,del_yn,notice_yn,pin_yn,anon_yn,open_yn,chg_ymd,chg_hms,chg_se_cd)
                VALUES (1,?,1,'fixture','fixture',?,0,?,CURRENT_TIMESTAMP,'Y','N','N','N','N','20300103','000000','03')
                """, uuid(), groups[4], actor);

        jdbc.update("UPDATE us_users SET file_grp_sn=?, del_yn='Y' WHERE user_sn=?", groups[5], actor);
        Long recipe = jdbc.queryForObject("""
                INSERT INTO rc_recipe (recipe_id,file_grp_sn,rgtr_sn,recipe_status_cd,del_yn)
                VALUES (?,?,?,'02','Y') RETURNING recipe_sn
                """, Long.class, uuid(), groups[6], actor);
        jdbc.update("INSERT INTO rc_recipe_step (recipe_sn,step_cn,file_grp_sn,del_yn) VALUES (?,'fixture',?,'Y')",
                recipe, groups[7]);
        jdbc.update("""
                INSERT INTO rc_recipe_review (review_id,recipe_sn,review_ttl,review_cn,rating,file_grp_sn,rgtr_sn,del_yn)
                VALUES (?,?,'fixture','fixture',5,?,?,'Y')
                """, uuid(), recipe, groups[8], actor);
        Long board = jdbc.queryForObject("""
                INSERT INTO bd_bbs_info (bbs_id,bbs_ty_cd,bbs_nm,rgtr_sn,view_authrt_cd,write_authrt_cd)
                VALUES (?,'01','fixture',?,'01','01') RETURNING bbs_sn
                """, Long.class, uuid(), actor);
        jdbc.update("""
                INSERT INTO bd_posts (post_id,bbs_sn,post_ttl,post_cn,file_grp_sn,rgtr_sn,del_yn)
                VALUES (?,?,'fixture','fixture',?,?,'Y')
                """, uuid(), board, groups[9], actor);

        List<FileDTO.CleanupCandidate> eligible = mapper.selectCleanupCandidates(cutoff, 0);
        for (CleanupFile file : protectedFiles) {
            assertThat(eligible).doesNotContain(file.candidate());
            assertThat(cleaner.deleteExpiredFile(file.candidate(), cutoff)).isFalse();
            assertThat(metadata(file)).isEqualTo(1);
            assertThat(Files.readAllBytes(file.path())).isEqualTo(png());
        }
    }

    @Test
    void cleanupRetriesIndependentDiskDatabaseAndReferenceFailures() throws Exception {
        long actor = account("01").sn();
        LocalDateTime cutoff = cutoff().minusHours(1);
        long group = cleanupGroup(actor, "2030/01/04", "N");
        CleanupFile cannotDelete = cleanupFile(group, actor, "Y", cutoff);
        CleanupFile dbFailure = cleanupFile(group, actor, "Y", cutoff);
        CleanupFile missing = cleanupFile(group, actor, "Y", cutoff);
        CleanupFile refFailure = cleanupFile(cleanupGroup(actor, "2030/01/05", "N"), actor, "Y", cutoff);
        Files.delete(missing.path());
        doThrow(new AccessDeniedException("fixture")).when(storage).deleteExpired(
                STORAGE.toString(), "2030/01/04", cannotDelete.path().getFileName().toString(), "png");
        doThrow(new DataAccessResourceFailureException("fixture")).when(mapper)
                .deletePhysicalFileDetail(eq(dbFailure.candidate().fileSn()), eq(group), any(LocalDateTime.class));
        doThrow(new DataAccessResourceFailureException("fixture")).when(mapper)
                .hasCleanupReference(refFailure.candidate().fileGrpSn());

        new FileDeleteScheduler(mapper, cleaner).deleteExpiredFiles();
        assertThat(metadata(missing)).isZero();
        assertThat(metadata(cannotDelete)).isEqualTo(1);
        assertThat(cannotDelete.path()).exists();
        assertThat(metadata(refFailure)).isEqualTo(1);
        assertThat(refFailure.path()).exists();
        assertThat(metadata(dbFailure)).isEqualTo(1);
        assertThat(dbFailure.path()).doesNotExist();

        org.mockito.Mockito.reset(mapper, storage);
        new FileDeleteScheduler(mapper, cleaner).deleteExpiredFiles();
        for (CleanupFile file : List.of(cannotDelete, dbFailure, refFailure)) {
            assertThat(metadata(file)).isZero();
            assertThat(file.path()).doesNotExist();
        }
    }

    @Test
    void cleanupSerializesConcurrentRunsAndRechecksNewReferences() throws Exception {
        long actor = account("01").sn();
        LocalDateTime cutoff = cutoff();
        long group = cleanupGroup(actor, "2030/01/06", "N");
        CleanupFile target = cleanupFile(group, actor, "Y", cutoff);
        var pool = Executors.newFixedThreadPool(2);
        try {
            try (var connection = jdbc.getDataSource().getConnection()) {
                connection.setAutoCommit(false);
                try (var lock = connection.prepareStatement("SELECT file_grp_sn FROM cm_file_group WHERE file_grp_sn=? FOR UPDATE")) {
                    lock.setLong(1, group);
                    lock.execute();
                }
                assertThat(pool.submit(() -> cleaner.deleteExpiredFile(target.candidate(), cutoff))
                        .get(5, TimeUnit.SECONDS)).isFalse();
                try (var attach = connection.prepareStatement("UPDATE us_users SET file_grp_sn=? WHERE user_sn=?")) {
                    attach.setLong(1, group);
                    attach.setLong(2, actor);
                    attach.executeUpdate();
                }
                connection.commit();
            }
            assertThat(cleaner.deleteExpiredFile(target.candidate(), cutoff)).isFalse();
            assertThat(target.path()).exists();

            jdbc.update("UPDATE us_users SET file_grp_sn=NULL WHERE user_sn=?", actor);
            Callable<Boolean> job = () -> cleaner.deleteExpiredFile(target.candidate(), cutoff);
            var outcomes = pool.invokeAll(List.of(job, job));
            assertThat(List.of(outcomes.get(0).get(), outcomes.get(1).get())).containsExactlyInAnyOrder(true, false);
            assertThat(cleaner.deleteExpiredFile(target.candidate(), cutoff)).isFalse();
            assertThat(metadata(target)).isZero();
            assertThat(target.path()).doesNotExist();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void cleanupRejectsUnverifiedRootsTraversalDirectoriesAndRedirects() throws Exception {
        long actor = account("01").sn();
        LocalDateTime cutoff = cutoff();
        long group = cleanupGroup(actor, "2030/01/07", "N");
        CleanupFile target = cleanupFile(group, actor, "Y", cutoff);
        assertThatThrownBy(() -> storage.deleteExpired("", "2030/01/07",
                target.path().getFileName().toString(), "png")).isInstanceOf(IOException.class);
        jdbc.update("UPDATE cm_file_group SET file_path='../outside' WHERE file_grp_sn=?", group);
        assertThatThrownBy(() -> cleaner.deleteExpiredFile(target.candidate(), cutoff)).isInstanceOf(IOException.class);
        assertThat(target.path()).exists();
        assertThat(metadata(target)).isEqualTo(1);

        jdbc.update("UPDATE cm_file_group SET file_path='2030/01/07' WHERE file_grp_sn=?", group);
        Files.delete(target.path());
        Files.createDirectory(target.path());
        assertThatThrownBy(() -> cleaner.deleteExpiredFile(target.candidate(), cutoff)).isInstanceOf(IOException.class);
        assertThat(target.path()).isDirectory();
        assertThat(metadata(target)).isEqualTo(1);

        Path redirect = STORAGE.resolve("2030/01/08");
        Path outside = Files.createTempDirectory("cookmate-p007-outside-");
        Path preserved = outside.resolve(target.path().getFileName());
        try {
            Files.write(preserved, png());
            try {
                Files.createSymbolicLink(redirect, outside);
            } catch (IOException | UnsupportedOperationException unavailable) {
                // Windows에서는 관리자 권한 없이 생성할 수 있는 디렉터리 정션도 같은 검증을 거친다.
                if (!System.getProperty("os.name").startsWith("Windows")) throw unavailable;
                Process junction = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J",
                        redirect.toString(), outside.toString()).redirectErrorStream(true).start();
                assertThat(junction.waitFor(5, TimeUnit.SECONDS)).isTrue();
                assertThat(junction.exitValue()).isZero();
            }
            jdbc.update("UPDATE cm_file_group SET file_path='2030/01/08' WHERE file_grp_sn=?", group);
            assertThatThrownBy(() -> cleaner.deleteExpiredFile(target.candidate(), cutoff)).isInstanceOf(IOException.class);
            assertThat(Files.readAllBytes(preserved)).isEqualTo(png());
            assertThat(metadata(target)).isEqualTo(1);
        } finally {
            Files.deleteIfExists(redirect);
            Files.deleteIfExists(preserved);
            Files.delete(outside);
        }
    }

    @Test
    void cleanupRequiresTheDatabaseEvenWithAVerifiedStorageMarker() throws Exception {
        long actor = account("01").sn();
        LocalDateTime cutoff = cutoff();
        CleanupFile file = cleanupFile(cleanupGroup(actor, "2030/01/09", "N"), actor, "Y", cutoff);
        String actual = jdbc.queryForObject("SELECT current_database()", String.class);
        assertThat(mapper.isCleanupDatabase(actual, "cookmate", "cookmate")).isTrue();
        assertThat(mapper.isCleanupDatabase(actual, "cookmate_tobe", "cookmate")).isFalse();
        assertThat(mapper.isCleanupDatabase(actual, "cookmate", "cookmate_tobe_dev")).isFalse();
        var unsafe = new FileCleanupService(mapper, storage, STORAGE.toString(), actual, "cookmate_tobe", "cookmate");
        assertThatThrownBy(() -> unsafe.deleteExpiredFile(file.candidate(), cutoff)).isInstanceOf(IllegalStateException.class);
        assertThat(metadata(file)).isEqualTo(1);
        assertThat(file.path()).exists();
    }

    @Test
    void schedulerRegistersOnlyWhenEnabledAndUsesTheExistingCron() {
        var context = new ApplicationContextRunner().withUserConfiguration(FileDeleteScheduler.class)
                .withBean(FileMapper.class, () -> mapper)
                .withBean(FileCleanupService.class, () -> cleaner);
        context.run(app -> assertThat(app).doesNotHaveBean(FileDeleteScheduler.class));
        context.withPropertyValues("file.cleanup.enabled=true").run(app -> {
            assertThat(app).hasSingleBean(FileDeleteScheduler.class);
            var tasks = app.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks();
            assertThat(tasks).singleElement().satisfies(task ->
                    assertThat(((CronTask) task.getTask()).getExpression()).isEqualTo("0 0 3 * * *"));
        });
    }

    private LocalDateTime cutoff() {
        return mapper.selectCleanupCutoff().truncatedTo(ChronoUnit.MICROS);
    }

    private long cleanupGroup(long actor, String folder, String deleted) {
        return jdbc.queryForObject("""
                INSERT INTO cm_file_group (file_grp_id,file_path,rgtr_sn,del_yn)
                VALUES (?,?,?,?) RETURNING file_grp_sn
                """, Long.class, uuid(), folder, actor, deleted);
    }

    private CleanupFile cleanupFile(long group, long actor, String deleted, LocalDateTime deletedAt) throws IOException {
        Files.writeString(STORAGE.resolve(".cookmate-tobe-storage"), "cookmate-tobe");
        String folder = jdbc.queryForObject("SELECT file_path FROM cm_file_group WHERE file_grp_sn=?", String.class, group);
        String name = UUID.randomUUID() + ".png";
        Path path = Files.createDirectories(STORAGE.resolve(folder)).resolve(name);
        Files.write(path, png());
        Long sn = jdbc.queryForObject("""
                INSERT INTO cm_file_detail (file_grp_sn,file_id,file_org_nm,file_save_nm,file_ext,rgtr_sn,del_yn,reg_dt,del_dt)
                VALUES (?,?,'fixture.png',?,'png',?,?,LOCALTIMESTAMP - INTERVAL '120 days',?) RETURNING file_sn
                """, Long.class, group, uuid(), name, actor, deleted, deletedAt);
        return new CleanupFile(new FileDTO.CleanupCandidate(sn, group), path);
    }

    private int metadata(CleanupFile file) {
        return jdbc.queryForObject("SELECT count(*) FROM cm_file_detail WHERE file_sn=?",
                Integer.class, file.candidate().fileSn());
    }

    private record CleanupFile(FileDTO.CleanupCandidate candidate, Path path) {}

    private Account account(String role) {
        String key = "p003_" + uuid();
        String password = UUID.randomUUID().toString();
        Long sn = jdbc.queryForObject("""
                INSERT INTO us_users (lgn_id,user_key,user_nm,user_brth,telno,gndr_cd,pswd,nickname,user_role_cd)
                VALUES (?,?,'Fixture','2000-01-01','0000000000','03',?,?,?) RETURNING user_sn
                """, Long.class, key, key, passwords.encode(password), key, role);
        return new Account(sn, key, password);
    }

    private Browser login(Account account) throws Exception {
        Browser browser = new Browser();
        var request = HttpRequest.newBuilder(uri("/users/login")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of(
                        "loginId", account.key(), "pswd", account.password()))));
        assertThat(browser.send(request, browser.csrf()).statusCode()).isEqualTo(200);
        return browser;
    }

    private String group(Browser browser, String id, List<Part> parts, String spoofUserKey) throws Exception {
        var response = browser.upload(id, parts, spoofUserKey, browser.csrf());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(text(response)).matches("[a-zA-Z0-9]{20}");
        return text(response);
    }

    private long groupSn(String id) {
        return jdbc.queryForObject("SELECT file_grp_sn FROM cm_file_group WHERE file_grp_id=?", Long.class, id);
    }

    private List<String> fileIds(long groupSn) {
        return jdbc.queryForList("SELECT file_id FROM cm_file_detail WHERE file_grp_sn=? ORDER BY file_sort_seq",
                String.class, groupSn);
    }

    private List<Integer> sortValues(long groupSn) {
        return jdbc.queryForList("SELECT file_sort_seq FROM cm_file_detail WHERE file_grp_sn=? ORDER BY file_sort_seq",
                Integer.class, groupSn);
    }

    private Path pathFor(String id) {
        String relative = jdbc.queryForObject("""
                SELECT g.file_path || '/' || d.file_save_nm FROM cm_file_detail d
                JOIN cm_file_group g USING (file_grp_sn) WHERE file_id=?
                """, String.class, id);
        return STORAGE.resolve(relative);
    }

    private static List<Path> storedFiles() throws IOException {
        try (var paths = Files.walk(STORAGE)) {
            return paths.filter(Files::isRegularFile).toList();
        }
    }

    private static Path tempStorage() {
        try {
            return Files.createTempDirectory("cookmate-p003-files-");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] png() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return bytes.toByteArray();
    }

    private URI uri(String route) {
        return URI.create("http://127.0.0.1:" + port + route);
    }

    private static String text(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    private static String uuid() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record Account(long sn, String key, String password) {}
    private record Part(String name, byte[] content) {}

    private class Browser {
        private final HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .connectTimeout(Duration.ofSeconds(5)).build();

        HttpResponse<byte[]> get(String route) throws Exception {
            return send(HttpRequest.newBuilder(uri(route)).GET(), null);
        }

        int delete(String route) throws Exception {
            return send(HttpRequest.newBuilder(uri(route)).DELETE(), csrf()).statusCode();
        }

        JsonNode csrf() throws Exception {
            var response = get("/users/csrf");
            assertThat(response.statusCode()).isEqualTo(200);
            return json.readTree(response.body());
        }

        HttpResponse<byte[]> upload(String groupId, List<Part> files, String spoofUserKey, JsonNode csrf) throws Exception {
            String boundary = "Cookmate" + uuid();
            List<byte[]> body = new ArrayList<>();
            if (groupId != null) textPart(body, boundary, "fileGrpId", groupId);
            if (spoofUserKey != null) textPart(body, boundary, "rgtrKey", spoofUserKey);
            for (Part file : files) {
                body.add(bytes("--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\""
                        + file.name() + "\"\r\nContent-Type: image/png\r\n\r\n"));
                body.add(file.content());
                body.add(bytes("\r\n"));
            }
            body.add(bytes("--" + boundary + "--\r\n"));
            return send(HttpRequest.newBuilder(uri("/files/upload"))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArrays(body)), csrf);
        }

        private void textPart(List<byte[]> bytes, String boundary, String name, String value) {
            bytes.add(bytes("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name
                    + "\"\r\n\r\n" + value + "\r\n"));
        }

        private byte[] bytes(String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }

        private HttpResponse<byte[]> send(HttpRequest.Builder request, JsonNode csrf) throws Exception {
            if (csrf != null) request.header(csrf.path("headerName").asText(), csrf.path("token").asText());
            return client.send(request.timeout(Duration.ofSeconds(25)).build(), HttpResponse.BodyHandlers.ofByteArray());
        }
    }
}
