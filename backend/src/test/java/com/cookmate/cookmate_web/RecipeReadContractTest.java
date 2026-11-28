
package com.cookmate.cookmate_web;

import com.cookmate.cookmate_web.domain.file.service.FileService;
import com.cookmate.cookmate_web.domain.file.service.FileCleanupService;
import com.cookmate.cookmate_web.domain.file.dto.FileDTO;
import com.cookmate.cookmate_web.domain.file.mapper.FileMapper;
import com.cookmate.cookmate_web.domain.users.dto.SessionUser;
import com.cookmate.cookmate_web.domain.recipe.mapper.RecipeMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;

/**
 * @file        RecipeReadContractTest.java
 * @description 격리 PostgreSQL에서 공개 조회, 조회수 및 첨부 권한 검증
 * @author      강보람
 * @since       2026-11-23
 * @version     1.0
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "server.servlet.session.cookie.secure=false",
                "spring.sql.init.mode=never"})
@EnabledIfEnvironmentVariable(named = "COOKMATE_TEST_DB_URL",
        matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/cookmate_p001_[a-z0-9]+[?]currentSchema=cookmate")
class RecipeReadContractTest {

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
    @MockitoSpyBean
    private FileService fileService;
    @Autowired
    private FileCleanupService fileCleanup;
    @Autowired
    private FileMapper fileMapper;
    @MockitoSpyBean
    private RecipeMapper recipeMapper;

    @AfterAll
    static void cleanFixtureStorage() throws IOException {
        try (var paths = Files.walk(STORAGE)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    @Test
    void publicListKeepsStableFiltersCountsAndLikeTypes() throws Exception {
        Account author = account("01");
        Account fan = account("01");
        Browser anonymous = new Browser();
        String marker = "list" + shortId();
        LocalDateTime recent = LocalDateTime.now().minusHours(1).withNano(0);
        Recipe first = recipe(author, marker + " first", "02", "Y", "N", null, recent, "01", "02", 3);
        Recipe second = recipe(author, marker + " second", "02", "Y", "N", null, recent, "01", "02", 9);
        Recipe older = recipe(author, marker + " older", "02", "Y", "N", null, recent.minusDays(5), "02", "03", 0);
        recipe(author, marker + " private", "02", "N", "N", null, recent, "01", "02", 0);
        recipe(author, marker + " draft", "01", "Y", "N", null, recent, "01", "02", 0);
        recipe(author, marker + " deleted", "02", "Y", "Y", null, recent, "01", "02", 0);
        like(first, fan, "01", "N");
        like(second, fan, "02", "N");
        like(second, fan, "01", "Y");

        String list="/recipe/list?searchKeyword=" + marker;
        JsonNode latest = ok(anonymous.get(list + "&sortType=latest&pageSize=1"));
        assertThat(latest.path("totalCount").intValue()).isEqualTo(3);
        assertThat(latest.path("totalPageCount").intValue()).isEqualTo(3);
        assertThat(values(latest.path("list"), "recipeId")).containsExactly(second.id());
        assertThat(latest.path("list").get(0).path("likeCnt").intValue()).isZero();
        assertThat(latest.path("list").get(0).path("totalCount").intValue()).isEqualTo(3);
        assertThat(values(ok(anonymous.get(list + "&sortType=latest&pageSize=1&page=2")).path("list"), "recipeId"))
                .containsExactly(first.id());
        JsonNode beyond = ok(anonymous.get(list + "&page=2147483647&pageSize=100"));
        assertThat(beyond.path("totalCount").intValue()).isEqualTo(3);
        assertThat(beyond.path("list").isEmpty()).isTrue();
        assertThat(values(ok(anonymous.get(list + "&sortType=popular")).path("list"), "recipeId"))
                .containsExactly(first.id(), second.id(), older.id());
        assertThat(values(ok(anonymous.get(list + "&sortType=views")).path("list"), "recipeId"))
                .containsExactly(second.id(), first.id(), older.id());
        assertThat(values(ok(anonymous.get(list + "&sortType=comment")).path("list"), "recipeId"))
                .containsExactly(second.id(), first.id(), older.id());
        JsonNode filtered = ok(anonymous.get(list + "&categoryCd=01&recipeDifficultCd=02&dateRange=1D"));
        assertThat(filtered.path("totalCount").intValue()).isEqualTo(2);
        assertThat(values(ok(anonymous.get(list + "&categoryCd=02&recipeDifficultCd=03&dateRange=1W")).path("list"),
                "recipeId")).containsExactly(older.id());

        ingredient(first, marker + "spice", "1/2", 1, "N");
        ingredient(first, marker + "removed", "10", 1, "Y");
        hashtag(first, marker + "tag", "Y", "N", "N");
        hashtag(first, marker + "hidden", "N", "N", "N");
        hashtag(first, marker + "unlinked", "Y", "N", "Y");
        assertThat(values(ok(anonymous.get("/recipe/list?searchKeyword=" + marker + "spice")).path("list"), "recipeId"))
                .containsExactly(first.id());
        assertThat(values(ok(anonymous.get("/recipe/list?searchKeyword=" + marker + "tag")).path("list"), "recipeId"))
                .containsExactly(first.id());
        for (String suffix : List.of("removed", "hidden", "unlinked")) {
            assertThat(ok(anonymous.get("/recipe/list?searchKeyword=" + marker + suffix)).path("totalCount").intValue())
                    .isZero();
        }
        for (String invalid : List.of("page=0", "pageSize=101", "page=nonNumeric", "dateRange=7D",
                "sortType=notSupported", "categoryCd=invalid")) {
            assertThat(anonymous.get("/recipe/list?" + invalid).statusCode()).isEqualTo(400);
        }
        assertThat(views(first)).isEqualTo(3);
        assertThat(views(second)).isEqualTo(9);
    }

    @Test
    void detailAndDraftsRespectPublicOrOwnerAccessAndReturnOrderedChildren() throws Exception {
        Account author = account("01");
        Account other = account("01");
        Account admin = account("02");
        Browser authorBrowser = login(author);
        Browser otherBrowser = login(other);
        Browser adminBrowser = login(admin);
        Browser anonymous = new Browser();
        LocalDateTime recent = LocalDateTime.now().minusMinutes(10);
        Recipe published = recipe(author, "Public detail", "02", "Y", "N", null, recent, "01", "02", 0);
        Recipe hidden = recipe(author, "Hidden detail", "02", "N", "N", null, recent, "01", "02", 0);
        Recipe draft = recipe(author, "Draft detail", "01", "Y", "N", null, recent, "01", "02", 0);
        Recipe deleted = recipe(author, "Deleted detail", "02", "Y", "Y", null, recent, "01", "02", 0);
        Recipe anotherDraft = recipe(other, "Other draft", "01", "N", "N", null, recent, "01", "02", 0);
        ingredient(published, "late", "약간", 2, "N");
        ingredient(published, "early", "1/2", 1, "N");
        ingredient(published, "early tie", "2", 1, "N");
        ingredient(published, "deleted", "3", 0, "Y");
        step(published, null, 3, "last", "N");
        step(published, null, 1, "first", "N");
        step(published, null, 1, "first tie", "N");
        step(published, null, 2, "deleted", "Y");
        String unique = shortId();
        hashtag(published, unique + "visible1", "Y", "N", "N");
        hashtag(published, unique + "hidden", "N", "N", "N");
        hashtag(published, unique + "visible2", "Y", "N", "N");
        hashtag(published, unique + "deleted", "Y", "Y", "N");
        hashtag(published, unique + "unlinked", "Y", "N", "Y");
        like(published, author, "01", "N");
        like(published, other, "02", "N");

        JsonNode publicDetail = ok(anonymous.get(detail(published)));
        assertThat(publicDetail.path("viewCnt").intValue()).isEqualTo(1);
        assertThat(publicDetail.path("isLiked").booleanValue()).isFalse();
        assertThat(publicDetail.path("isOwner").booleanValue()).isFalse();
        assertThat(publicDetail.path("recipeSeq").longValue()).isEqualTo(published.sn());
        assertThat(publicDetail.path("recipeStatus").asText()).isEqualTo("02");
        assertThat(values(publicDetail.path("ingredients"), "ingrdNm")).containsExactly("early", "early tie", "late");
        assertThat(publicDetail.path("ingredients").get(0).path("ingrdAmt").isTextual()).isTrue();
        assertThat(values(publicDetail.path("ingredients"), "ingrdAmt")).containsExactly("1/2", "2", "약간");
        assertThat(values(publicDetail.path("steps"), "stepCn")).containsExactly("first", "first tie", "last");
        assertThat(publicDetail.path("steps").get(0).path("stepNo").intValue()).isEqualTo(1);
        assertThat(json.convertValue(publicDetail.path("hashtags"), String[].class))
                .containsExactly(unique + "visible1", unique + "visible2");

        JsonNode signedIn = ok(authorBrowser.get(detail(published)));
        assertThat(signedIn.path("viewCnt").intValue()).isEqualTo(2);
        assertThat(signedIn.path("isOwner").booleanValue()).isTrue();
        assertThat(signedIn.path("isLiked").booleanValue()).isTrue();
        JsonNode asOther = ok(otherBrowser.get(detail(published)));
        assertThat(asOther.path("likeCnt").intValue()).isEqualTo(1);
        assertThat(asOther.path("isLiked").booleanValue()).isFalse();
        assertThat(asOther.path("viewCnt").intValue()).isEqualTo(3);

        for (Recipe restricted : List.of(hidden, draft)) {
            assertThat(anonymous.get(detail(restricted)).statusCode()).isEqualTo(404);
            assertThat(otherBrowser.get(detail(restricted)).statusCode()).isEqualTo(404);
            assertThat(adminBrowser.get(detail(restricted)).statusCode()).isEqualTo(404);
            assertThat(views(restricted)).isZero();
            assertThat(ok(authorBrowser.get(detail(restricted))).path("viewCnt").intValue()).isEqualTo(1);
        }
        assertThat(authorBrowser.get(detail(deleted)).statusCode()).isEqualTo(404);
        assertThat(anonymous.get("/recipe/detail/missing-" + unique).statusCode()).isEqualTo(404);
        assertThat(views(deleted)).isZero();

        String temp = "/recipe/selectTempRecipeList";
        assertThat(anonymous.get(temp).statusCode()).isEqualTo(401);
        assertThat(values(ok(authorBrowser.get(temp)), "recipeId")).containsExactly(draft.id());
        assertThat(values(ok(otherBrowser.get(temp)), "recipeId")).containsExactly(anotherDraft.id());
        assertThat(views(draft)).isEqualTo(1);
        assertThat(history(published)).isZero();
        assertThat(history(hidden)).isZero();
    }

    @Test
    void concurrentAndRepeatedViewsReturnUniqueUpdatedCountsWithoutHistory() throws Exception {
        Account author = account("01");
        Browser anonymous = new Browser();
        Recipe recipe = recipe(author, "Concurrency", "02", "Y", "N", null, LocalDateTime.now(), "01", "02", 0);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            calls.add(() -> ok(anonymous.get(detail(recipe))).path("viewCnt").intValue());
        }
        var pool = Executors.newFixedThreadPool(8);
        List<Integer> counts = new ArrayList<>();
        try {
            for (var future : pool.invokeAll(calls)) counts.add(future.get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertThat(counts).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        assertThat(ok(anonymous.get(detail(recipe))).path("viewCnt").intValue()).isEqualTo(13);
        assertThat(ok(anonymous.get(detail(recipe))).path("viewCnt").intValue()).isEqualTo(14);
        assertThat(views(recipe)).isEqualTo(14);
        assertThat(history(recipe)).isZero();
    }

    @Test
    void failedResponseAssemblyRollsBackViewCount() throws Exception {
        Account author = account("01");
        Attachment attachment = image(author);
        Recipe recipe = recipe(author, "Read failure", "02", "Y", "N", attachment.sn(),
                LocalDateTime.now(), "01", "02", 0);
        doThrow(new IllegalStateException("fixture response assembly failure"))
                .when(fileService).getFileUrls(attachment.groupId(), null);
        assertThat(new Browser().get(detail(recipe)).statusCode()).isEqualTo(500);
        assertThat(views(recipe)).isZero();
        assertThat(history(recipe)).isZero();
    }

    @Test
    void sharedAndDeletedFileLinksCannotBypassContentVisibility() throws Exception {
        Account first = account("01");
        Account second = account("01");
        Account admin = account("02");
        Browser anonymous = new Browser();
        Browser firstBrowser = login(first);
        Browser secondBrowser = login(second);
        Browser administrator = login(admin);

        Attachment shared = image(first);
        Attachment publicStep = image(first);
        Attachment privateMain = image(second);
        Attachment deletedRecipeImage = image(first);
        Attachment deletedFile = image(first);
        LocalDateTime recent = LocalDateTime.now();
        Recipe published = recipe(first, "Visible", "02", "Y", "N", shared.sn(), recent, "01", "02", 0);
        Recipe restricted = recipe(second, "Hidden", "02", "N", "N", privateMain.sn(), recent, "01", "02", 0);
        recipe(first, "Deleted", "02", "Y", "Y", deletedRecipeImage.sn(), recent, "01", "02", 0);
        recipe(first, "Deleted attachment", "02", "Y", "N", deletedFile.sn(), recent, "01", "02", 0);
        step(published, publicStep.sn(), 1, "Public step", "N");
        step(restricted, shared.sn(), 1, "Private step shares main image", "N");
        jdbc.update("UPDATE cm_file_detail SET del_yn='Y', del_dt=CURRENT_TIMESTAMP WHERE file_id=?", deletedFile.fileId());

        assertThat(anonymous.get(view(publicStep)).statusCode()).isEqualTo(200);
        for (Attachment denied : List.of(shared, privateMain, deletedRecipeImage, deletedFile)) {
            assertThat(anonymous.get(view(denied)).statusCode()).isEqualTo(404);
            assertThat(anonymous.get("/files/download/" + denied.fileId()).statusCode()).isEqualTo(404);
        }
        assertThat(firstBrowser.get(view(shared)).statusCode()).isEqualTo(404);
        assertThat(administrator.get(view(shared)).statusCode()).isEqualTo(404);
        assertThat(secondBrowser.get(view(shared)).statusCode()).isEqualTo(200);
        assertThat(secondBrowser.get(view(privateMain)).statusCode()).isEqualTo(200);

        JsonNode publicDetail = ok(anonymous.get(detail(published)));
        assertThat(publicDetail.path("fileGrpId").asText()).isEqualTo(shared.groupId());
        assertThat(publicDetail.path("mainImageUrls").isEmpty()).isTrue();
        assertThat(publicDetail.path("steps").get(0).path("fileGrpId").asText()).isEqualTo(publicStep.groupId());
        assertThat(publicDetail.path("steps").get(0).path("stepImageUrls").get(0).asText()).isEqualTo(view(publicStep));
        JsonNode privateDetail = ok(secondBrowser.get(detail(restricted)));
        assertThat(privateDetail.path("mainImageUrls").get(0).asText()).isEqualTo(view(privateMain));
        assertThat(privateDetail.path("steps").get(0).path("stepImageUrls").get(0).asText()).isEqualTo(view(shared));
        assertThat(ok(anonymous.get("/recipe/list?searchKeyword=Visible")).path("list").get(0).path("mainImageUrl").isNull())
                .isTrue();

        step(restricted, publicStep.sn(), 2, "Deleted step shares a public image", "Y");
        assertThat(anonymous.get(view(publicStep)).statusCode()).isEqualTo(404);
    }

    @Test
    void draftCanBePublishedReorderedAndDeletedWithPreciseHistory() throws Exception {
        Account author = account("01");
        Browser owner = login(author);
        Browser anonymous = new Browser();
        Browser otherAdmin = login(account("02"));
        String title = "lifecycle-" + shortId();
        assertThat(anonymous.write("POST", "/recipe/insert", Map.of("recipeTtl", title, "recipeStatus", "01"), Map.of())
                .statusCode()).isEqualTo(401);
        String id = inserted(owner.write("POST", "/recipe/insert",
                Map.of("recipeTtl", title, "recipeStatus", "01", "recipeSeq", 55, "rgtrKey", "ignored"), Map.of()));
        Recipe recipe = stored(id);
        assertThat(jdbc.queryForMap("SELECT rgtr_sn,open_yn,recipe_status_cd FROM rc_recipe WHERE recipe_sn=?", recipe.sn()))
                .containsEntry("rgtr_sn", author.sn()).containsEntry("open_yn", "N").containsEntry("recipe_status_cd", "01");
        var registered = jdbc.queryForObject("SELECT reg_dt FROM rc_recipe WHERE recipe_sn=?", LocalDateTime.class, recipe.sn());
        assertThat(values(ok(owner.get("/recipe/selectTempRecipeList")), "recipeId")).contains(id);
        assertThat(owner.get(detail(recipe)).statusCode()).isEqualTo(200);
        assertThat(anonymous.get(detail(recipe)).statusCode()).isEqualTo(404);

        var payload = completed(title, id);
        payload.put("openYn", "Y");
        payload.put("hashtags", List.of("#test-" + id, "test-" + id, "reuse-" + id));
        payload.put("steps", List.of(Map.of("stepNo", 1, "stepCn", "First"), Map.of("stepNo", 2, "stepCn", "Second")));
        byte[] png = png();
        var images = Map.of("mainImage", png, "stepImages_1", png);
        assertThat(otherAdmin.write("PUT", "/recipe/update", payload, images).statusCode()).isEqualTo(404);
        assertThat(otherAdmin.delete("/recipe/delete/" + id).statusCode()).isEqualTo(404);
        assertThat(ok(owner.write("PUT", "/recipe/update", payload, images)).longValue()).isEqualTo(recipe.sn());

        JsonNode published = ok(anonymous.get(detail(recipe)));
        assertThat(published.path("ingredients").get(0).path("ingrdAmt").asText()).isEqualTo("1 1/2");
        assertThat(published.path("ingredients").get(1).path("ingrdAmt").asText()).isEqualTo("2.5");
        assertThat(values(published.path("steps"), "stepCn")).containsExactly("First", "Second");
        assertThat(published.path("steps").get(0).path("fileGrpId").isNull()).isTrue();
        assertThat(anonymous.get(published.path("steps").get(1).path("stepImageUrls").get(0).asText()).statusCode()).isEqualTo(200);
        assertThat(published.path("hashtags").size()).isEqualTo(2);
        assertThat(history(recipe)).isEqualTo(2);
        assertThat(changes(recipe)).containsExactly("01", "02");
        assertThat(jdbc.queryForList("SELECT recipe_status_cd FROM rc_recipe_hst WHERE recipe_sn=? ORDER BY recipe_hst_sn",
                String.class, recipe.sn())).containsExactly("01", "01");

        var first = published.path("steps").get(0);
        var second = published.path("steps").get(1);
        payload.remove("openYn");
        payload.put("steps", List.of(Map.of("stepNo", 2, "stepSn", first.path("stepSn").asLong(), "stepCn", "First"),
                Map.of("stepNo", 1, "stepSn", second.path("stepSn").asLong(), "stepCn", "Second")));
        payload.put("hashtags", List.of("reuse-" + id));
        assertThat(ok(owner.write("PUT", "/recipe/update", payload, Map.of())).longValue()).isEqualTo(recipe.sn());
        assertThat(changes(recipe)).containsExactly("01", "02", "02");
        assertThat(jdbc.queryForList("SELECT step_cn FROM rc_recipe_step WHERE recipe_sn=? ORDER BY step_seq",
                String.class, recipe.sn())).containsExactly("Second", "First");
        assertThat(jdbc.queryForObject("SELECT open_yn FROM rc_recipe WHERE recipe_sn=?", String.class, recipe.sn())).isEqualTo("Y");
        assertThat(views(recipe)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT reg_dt FROM rc_recipe WHERE recipe_sn=?", LocalDateTime.class, recipe.sn()))
                .isEqualTo(registered);

        assertThat(owner.write("PUT", "/recipe/update", payload, Map.of()).statusCode()).isEqualTo(200);
        assertThat(history(recipe)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rc_ingredient_hst WHERE recipe_sn=?",
                Integer.class, recipe.sn())).isEqualTo(2);
        payload.put("hashtags", List.of("test-" + id, "reuse-" + id));
        assertThat(owner.write("PUT", "/recipe/update", payload, Map.of()).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForList("""
                SELECT chg_se_cd || h.del_yn FROM rc_recipe_hashtag_hst h
                JOIN rc_hashtag t ON t.hstg_sn=h.hstg_sn WHERE h.recipe_sn=? AND t.hstg_nm=?
                ORDER BY recipe_hstg_hst_sn
                """, String.class, recipe.sn(), "test-" + id)).containsExactly("01N", "03N", "02Y");

        var deleted = owner.delete("/recipe/delete/" + id);
        assertThat(deleted.statusCode()).isEqualTo(200);
        assertThat(deleted.body()).isEmpty();
        assertThat(owner.delete("/recipe/delete/" + id).statusCode()).isEqualTo(404);
        assertThat(owner.get(detail(recipe)).statusCode()).isEqualTo(404);
        assertThat(anonymous.get(published.path("mainImageUrls").get(0).asText()).statusCode()).isEqualTo(404);
        assertThat(changes(recipe)).containsExactly("01", "02", "02", "02", "03");
        assertThat(jdbc.queryForList("SELECT del_yn FROM rc_recipe_hashtag WHERE recipe_sn=?", String.class, recipe.sn()))
                .containsOnly("Y");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rc_hashtag WHERE hstg_nm IN (?,?) AND del_yn='N'",
                Integer.class, "test-" + id, "reuse-" + id)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT chg_se_cd FROM rc_ingredient_hst WHERE recipe_sn=? ORDER BY ingrd_hst_sn",
                String.class, recipe.sn())).containsExactly("01", "01", "03", "03");
    }

    @Test
    void childUpdatesSnapshotOnlyChangedRowsAndKeepStableIdentities() throws Exception {
        Browser owner = login(account("01"));
        var input = completed("children-" + shortId(), null);
        input.put("steps", List.of(Map.of("stepNo", 1, "stepCn", "Retain"), Map.of("stepNo", 2, "stepCn", "Remove")));
        Recipe recipe = stored(inserted(owner.write("POST", "/recipe/insert", input, Map.of("mainImage", png()))));
        JsonNode before = ok(owner.get(detail(recipe)));
        long retainedStep = before.path("steps").get(0).path("stepSn").asLong();
        long removedStep = before.path("steps").get(1).path("stepSn").asLong();
        var ingredients = jdbc.queryForList("SELECT ingrd_sn FROM rc_ingredient WHERE recipe_sn=? ORDER BY ingrd_sort_seq",
                Long.class, recipe.sn());

        input.put("recipeId", recipe.id());
        input.put("ingredients", List.of(Map.of("ingrdNm", "Rice", "ingrdAmt", "to taste"),
                Map.of("ingrdNm", "Salt", "ingrdAmt", "1/2"), Map.of("ingrdNm", "Water")));
        input.put("steps", List.of(Map.of("stepNo", 2, "stepSn", retainedStep, "stepCn", "Moved and edited"),
                Map.of("stepNo", 1, "stepCn", "New step")));
        assertThat(owner.write("PUT", "/recipe/update", input, Map.of("stepImages_1", png())).statusCode()).isEqualTo(200);
        JsonNode after = ok(owner.get(detail(recipe)));
        assertThat(values(after.path("steps"), "stepCn")).containsExactly("New step", "Moved and edited");
        assertThat(after.path("steps").get(1).path("stepSn").asLong()).isEqualTo(retainedStep);
        assertThat(after.path("steps").get(0).path("stepImageUrls").size()).isEqualTo(1);
        assertThat(values(after.path("ingredients"), "ingrdNm")).containsExactly("Rice", "Salt", "Water");
        assertThat(after.path("ingredients").get(0).path("ingrdAmt").asText()).isEqualTo("to taste");
        assertThat(jdbc.queryForObject("SELECT del_yn FROM rc_recipe_step WHERE step_sn=?", String.class, removedStep))
                .isEqualTo("Y");
        assertThat(jdbc.queryForList("SELECT chg_se_cd || ':' || step_cn FROM rc_recipe_step_hst WHERE step_sn=? ORDER BY recipe_step_hst_sn",
                String.class, retainedStep)).containsExactly("01:Retain", "02:Retain");

        input.put("ingredients", List.of(Map.of("ingrdNm", "Rice", "ingrdAmt", "to taste")));
        input.put("steps", List.of(Map.of("stepNo", 1, "stepSn", retainedStep, "stepCn", "Moved and edited")));
        assertThat(owner.write("PUT", "/recipe/update", input, Map.of()).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForList("SELECT del_yn FROM rc_ingredient WHERE recipe_sn=? ORDER BY ingrd_sort_seq",
                String.class, recipe.sn())).containsExactly("N", "Y", "Y");
        assertThat(jdbc.queryForList("SELECT chg_se_cd || ':' || ingrd_amt FROM rc_ingredient_hst WHERE ingrd_sn=? ORDER BY ingrd_hst_sn",
                String.class, ingredients.get(1))).containsExactly("01:2.5", "02:2.5", "03:1/2");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rc_ingredient_hst WHERE ingrd_sn=? AND chg_se_cd='02'",
                Integer.class, ingredients.get(0))).isEqualTo(1);
    }

    @Test
    void attachmentRevisionsKeepHistoricalMembershipAndRollbackCopiedBytes() throws Exception {
        Account author = account("01");
        Browser owner = login(author);
        Browser anonymous = new Browser();
        String title = "attachment-" + shortId();
        var original = completed(title, null);
        original.put("openYn", "Y");
        String id = inserted(owner.write("POST", "/recipe/insert", original, Map.of("mainImage", png())));
        Recipe recipe = stored(id);
        JsonNode before = ok(anonymous.get(detail(recipe)));
        String firstGroup = before.path("fileGrpId").asText();
        String firstUrl = before.path("mainImageUrls").get(0).asText();
        String firstId = firstUrl.substring(firstUrl.lastIndexOf('/') + 1);
        var replacement = completed(title, id);
        replacement.put("fileGrpId", firstGroup);
        replacement.put("openYn", "N");

        var strangerFile = image(account("01"));
        replacement.put("fileGrpId", strangerFile.groupId());
        assertThat(owner.write("PUT", "/recipe/update", replacement, Map.of()).statusCode()).isEqualTo(403);
        replacement.put("fileGrpId", firstGroup);
        replacement.put("deleteFileIds", List.of(strangerFile.fileId()));
        assertThat(owner.write("PUT", "/recipe/update", replacement, Map.of()).statusCode()).isEqualTo(403);
        replacement.remove("deleteFileIds");
        assertThat(owner.delete("/files/delete/" + firstId).statusCode()).isEqualTo(403);

        long diskBefore = diskCount();
        doThrow(new IllegalStateException("fixture recipe history failure"))
                .when(recipeMapper).snapshotRecipe(recipe.sn(), "02");
        assertThat(owner.write("PUT", "/recipe/update", replacement, Map.of("mainImage", png())).statusCode()).isEqualTo(500);
        assertThat(diskCount()).isEqualTo(diskBefore);
        assertThat(history(recipe)).isEqualTo(1);
        assertThat(currentFiles(recipe)).containsExactly(firstId);
        assertThat(anonymous.get(firstUrl).statusCode()).isEqualTo(200);
        org.mockito.Mockito.reset(recipeMapper);

        Long firstSn = jdbc.queryForObject("SELECT file_sn FROM cm_file_detail WHERE file_id=?", Long.class, firstId);
        Long firstGroupSn = jdbc.queryForObject("SELECT file_grp_sn FROM cm_file_group WHERE file_grp_id=?", Long.class, firstGroup);
        var oldAttachment = new FileDTO.CleanupCandidate(firstSn, firstGroupSn);
        var attached = new CountDownLatch(1);
        var continueUpdate = new CountDownLatch(1);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            attached.countDown();
            if (!continueUpdate.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture update was not released");
            return result;
        }).when(fileService).reviseRecipeAttachment(eq(firstGroupSn), eq(firstGroup), eq(true),
                anyList(), isNull(), any(SessionUser.class));

        var writer = Executors.newSingleThreadExecutor();
        try {
            var update = writer.submit(() -> owner.write("PUT", "/recipe/update", replacement, Map.of("mainImage", png())));
            assertThat(attached.await(8, TimeUnit.SECONDS)).isTrue();
            assertThat(fileCleanup.deleteExpiredFile(oldAttachment, fileMapper.selectCleanupCutoff())).isFalse();
            continueUpdate.countDown();
            assertThat(update.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        } finally {
            continueUpdate.countDown();
            writer.shutdownNow();
            org.mockito.Mockito.reset(fileService);
        }
        JsonNode after = ok(owner.get(detail(recipe)));
        assertThat(after.path("fileGrpId").asText()).isNotEqualTo(firstGroup);
        assertThat(after.path("mainImageUrls").size()).isEqualTo(2);
        assertThat(anonymous.get(firstUrl).statusCode()).isEqualTo(404);
        assertThat(owner.get(firstUrl).statusCode()).isEqualTo(404);
        assertThat(anonymous.get(after.path("mainImageUrls").get(0).asText()).statusCode()).isEqualTo(404);
        assertThat(owner.get(after.path("mainImageUrls").get(0).asText()).statusCode()).isEqualTo(200);
        assertThat(currentFiles(recipe)).doesNotContain(firstId);
        replacement.put("fileGrpId", after.path("fileGrpId").asText());
        replacement.put("deleteFileIds", List.of(currentFiles(recipe).get(0)));
        assertThat(owner.write("PUT", "/recipe/update", replacement, Map.of()).statusCode()).isEqualTo(200);
        assertThat(currentFiles(recipe)).hasSize(1);
        assertThat(jdbc.queryForList("""
                SELECT count(d.file_sn) FROM rc_recipe_hst h
                JOIN cm_file_detail d ON h.file_grp_sn=d.file_grp_sn AND d.del_yn='N'
                WHERE h.recipe_sn=? GROUP BY h.recipe_hst_sn ORDER BY h.recipe_hst_sn
                """, Long.class, recipe.sn())).containsExactly(1L, 1L, 2L);
        assertThat(diskCount()).isEqualTo(diskBefore + 3);
        var historicalFiles = jdbc.queryForList("""
                SELECT DISTINCT g.file_path || '/' || d.file_save_nm FROM rc_recipe_hst h
                JOIN cm_file_group g ON h.file_grp_sn=g.file_grp_sn
                JOIN cm_file_detail d ON g.file_grp_sn=d.file_grp_sn AND d.del_yn='N'
                WHERE h.recipe_sn=?
                """, String.class, recipe.sn());
        assertThat(historicalFiles).hasSize(3);
        Files.writeString(STORAGE.resolve(".cookmate-tobe-storage"), "cookmate-tobe");
        LocalDateTime cutoff = fileMapper.selectCleanupCutoff();
        jdbc.update("UPDATE cm_file_detail SET del_yn='Y', reg_dt=?, del_dt=? WHERE file_sn=?", cutoff.minusDays(1), cutoff, firstSn);
        assertThat(fileMapper.selectCleanupCandidates(cutoff, 0)).doesNotContain(oldAttachment);
        assertThat(fileCleanup.deleteExpiredFile(oldAttachment, cutoff)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cm_file_detail WHERE file_sn=?", Integer.class, firstSn))
                .isEqualTo(1);
        for (String path : historicalFiles) {
            assertThat(Files.readAllBytes(STORAGE.resolve(path))).isEqualTo(png());
        }
    }

    @Test
    void concurrentWritersSnapshotTheStateTheyActuallyReplacedAndShareOneTag() throws Exception {
        Account author = account("01");
        Browser first = login(author);
        Browser second = login(author);
        Recipe recipe = stored(inserted(first.write("POST", "/recipe/insert",
                Map.of("recipeTtl", "start", "recipeStatus", "01"), Map.of())));
        String sharedTag = "race-" + shortId();
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> updates = List.of(
                    () -> first.write("PUT", "/recipe/update",
                            Map.of("recipeId", recipe.id(), "recipeTtl", "one", "recipeStatus", "01"), Map.of()).statusCode(),
                    () -> second.write("PUT", "/recipe/update",
                            Map.of("recipeId", recipe.id(), "recipeTtl", "two", "recipeStatus", "01"), Map.of()).statusCode());
            for (var future : pool.invokeAll(updates)) assertThat(future.get()).isEqualTo(200);
            var oldTitles = jdbc.queryForList("SELECT recipe_ttl FROM rc_recipe_hst WHERE recipe_sn=? ORDER BY recipe_hst_sn",
                    String.class, recipe.sn());
            String latest = jdbc.queryForObject("SELECT recipe_ttl FROM rc_recipe WHERE recipe_sn=?", String.class, recipe.sn());
            assertThat(oldTitles.subList(0, 2)).containsExactly("start", "start");
            assertThat(List.of(oldTitles.get(2), latest)).containsExactlyInAnyOrder("one", "two");

            Callable<String> insert = () -> inserted(first.write("POST", "/recipe/insert",
                    Map.of("recipeTtl", "tag race", "recipeStatus", "01", "hashtags", List.of(sharedTag)), Map.of()));
            for (var future : pool.invokeAll(List.of(insert, insert))) assertThat(future.get()).isNotBlank();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM rc_hashtag WHERE hstg_nm=?",
                    Integer.class, sharedTag)).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM rc_recipe_hashtag r JOIN rc_hashtag t USING (hstg_sn)
                    WHERE t.hstg_nm=? AND r.del_yn='N'
                    """, Integer.class, sharedTag)).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void invalidWriteRollsBackEarlierChildrenAndAppliesUploadLimitsAcrossParts() throws Exception {
        Account author = account("01");
        Browser owner = login(author);
        var bad = completed("bad-" + shortId(), null);
        bad.put("categoryCd", "99");
        assertThat(owner.write("POST", "/recipe/insert", bad, Map.of("mainImage", png())).statusCode()).isEqualTo(400);
        bad.put("categoryCd", "01");
        assertThat(owner.write("POST", "/recipe/insert", bad, Map.of("stepImages_9", png())).statusCode()).isEqualTo(400);
        var tooLarge = new byte[2 * 1024 * 1024 + 1];
        assertThat(owner.write("POST", "/recipe/insert", bad, Map.of("stepImages_0", tooLarge)).statusCode()).isEqualTo(413);
        bad.put("ingredients", List.of(Map.of("ingrdNm", "Written first"), Map.of("ingrdNm", " ")));
        long before = diskCount();
        assertThat(owner.write("POST", "/recipe/insert", bad, Map.of("mainImage", png())).statusCode()).isEqualTo(400);
        assertThat(diskCount()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rc_recipe WHERE recipe_ttl=?",
                Integer.class, bad.get("recipeTtl"))).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rc_ingredient WHERE ingrd_nm='Written first'", Integer.class)).isZero();
    }

    private Map<String, Object> completed(String title, String id) {
        Map<String, Object> payload = new HashMap<>(Map.of(
                "recipeTtl", title, "recipeStatus", "02", "dishNm", "Dish", "categoryCd", "01",
                "recipeDifficultCd", "02", "cookingTime", 10, "recipeCn", "Intro",
                "ingredients", List.of(Map.of("ingrdNm", "Rice", "ingrdAmt", "1 1/2"), Map.of("ingrdNm", "Stock", "ingrdAmt", 2.5)),
                "steps", List.of(Map.of("stepNo", 1, "stepCn", "Mix"))));
        if (id != null) payload.put("recipeId", id);
        return payload;
    }

    private String inserted(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private Recipe stored(String id) {
        return new Recipe(jdbc.queryForObject("SELECT recipe_sn FROM rc_recipe WHERE recipe_id=?", Long.class, id), id);
    }

    private List<String> changes(Recipe recipe) {
        return jdbc.queryForList("SELECT chg_se_cd FROM rc_recipe_hst WHERE recipe_sn=? ORDER BY recipe_hst_sn",
                String.class, recipe.sn());
    }

    private List<String> currentFiles(Recipe recipe) {
        return jdbc.queryForList("""
                SELECT d.file_id FROM rc_recipe r JOIN cm_file_detail d USING (file_grp_sn)
                WHERE r.recipe_sn=? AND d.del_yn='N' ORDER BY d.file_sort_seq
                """, String.class, recipe.sn());
    }

    private long diskCount() throws IOException {
        try (var paths = Files.walk(STORAGE)) {
            return paths.filter(Files::isRegularFile).count();
        }
    }

    private byte[] png() throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }

    @Test
    void recipeLikeTogglesOneRowAndMatchesListAndDetail() throws Exception {
        Account author = account("01");
        Account fan = account("01");
        Account other = account("01");
        Browser browser = login(fan);
        Browser second = login(other);
        String title = "like-" + shortId();
        Recipe target = recipe(author, title, "02", "Y", "N", null, LocalDateTime.now(), "01", "02", 4);
        like(target, fan, "02", "N");
        like(target, other, "03", "N");
        assertThat(ok(browser.toggle(target)).booleanValue()).isTrue();
        LocalDateTime registered = jdbc.queryForObject("""
                SELECT reg_dt FROM cm_likes WHERE tgt_sn=? AND user_sn=? AND tgt_ty_cd='01'
                """, LocalDateTime.class, target.sn(), fan.sn());
        assertThat(ok(browser.toggle(target)).booleanValue()).isFalse();
        assertThat(ok(browser.toggle(target)).booleanValue()).isTrue();
        assertThat(ok(second.toggle(target)).booleanValue()).isTrue();
        assertThat(ok(second.toggle(target)).booleanValue()).isFalse();
        assertThat(views(target)).isEqualTo(4);
        assertThat(history(target)).isZero();
        assertThat(jdbc.queryForList("SELECT del_yn FROM cm_likes WHERE tgt_sn=? AND tgt_ty_cd='01' ORDER BY user_sn",
                String.class, target.sn())).containsExactly("N", "Y");
        assertThat(jdbc.queryForObject("SELECT reg_dt FROM cm_likes WHERE tgt_sn=? AND user_sn=? AND tgt_ty_cd='01'",
                LocalDateTime.class, target.sn(), fan.sn())).isEqualTo(registered);
        assertThat(ok(browser.get("/recipe/list?searchKeyword=" + title)).path("list").get(0).path("likeCnt").asInt())
                .isEqualTo(1);
        JsonNode liked = ok(browser.get(detail(target)));
        assertThat(liked.path("likeCnt").asInt()).isEqualTo(1);
        assertThat(liked.path("isLiked").booleanValue()).isTrue();
        for (Browser viewer : List.of(new Browser(), second)) {
            JsonNode detail = ok(viewer.get(detail(target)));
            assertThat(detail.path("likeCnt").asInt()).isEqualTo(1);
            assertThat(detail.path("isLiked").isBoolean()).isTrue();
            assertThat(detail.path("isLiked").booleanValue()).isFalse();
        }
    }

    @Test
    void likesRequireSessionCsrfAndPublishedTargetEvenForAdmin() throws Exception {
        Account admin = account("02");
        Browser owner = login(admin);
        Recipe open = recipe(admin, "Open", "02", "Y", "N", null, LocalDateTime.now(), "01", "02", 0);
        assertThat(new Browser().toggle(open).statusCode()).isEqualTo(401);
        assertThat(owner.send(HttpRequest.newBuilder(uri("/recipe/" + open.id() + "/like"))
                .POST(HttpRequest.BodyPublishers.noBody())).statusCode()).isEqualTo(403);
        Recipe privateRecipe = recipe(admin, "Private", "02", "N", "N", null, LocalDateTime.now(), "01", "02", 0);
        Recipe draft = recipe(admin, "Draft", "01", "Y", "N", null, LocalDateTime.now(), "01", "02", 0);
        Recipe deleted = recipe(admin, "Deleted", "02", "Y", "Y", null, LocalDateTime.now(), "01", "02", 0);
        for (Recipe target : List.of(privateRecipe, draft, deleted, new Recipe(-1, "missing-" + shortId()))) {
            assertThat(owner.toggle(target).statusCode()).isEqualTo(404);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cm_likes WHERE user_sn=?", Integer.class, admin.sn())).isZero();
    }

    @Test
    void concurrentLikesPreserveEveryToggleAndEveryMember() throws Exception {
        Account author = account("01");
        Recipe target = recipe(author, "Concurrent likes", "02", "Y", "N", null, LocalDateTime.now(), "01", "02", 0);
        Browser same = login(author);
        var pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Boolean>> toggles = new ArrayList<>();
            for (int i = 0; i < 8; i++) toggles.add(() -> ok(same.toggle(target)).booleanValue());
            List<Boolean> outcomes = new ArrayList<>();
            for (var future : pool.invokeAll(toggles)) outcomes.add(future.get());
            assertThat(outcomes).containsExactlyInAnyOrder(true, true, true, true, false, false, false, false);

            List<Callable<Boolean>> members = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                Browser browser = login(account("01"));
                members.add(() -> ok(browser.toggle(target)).booleanValue());
            }
            for (var future : pool.invokeAll(members)) assertThat(future.get()).isTrue();
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForList("SELECT del_yn FROM cm_likes WHERE tgt_sn=? AND tgt_ty_cd='01' ORDER BY user_sn",
                String.class, target.sn())).containsExactly("Y", "N", "N", "N", "N");
        assertThat(views(target)).isZero();
        assertThat(history(target)).isZero();
    }

    @Test
    void likeRechecksEligibilityAfterConcurrentClosureOrDeletionCommits() throws Exception {
        Account author = account("01");
        Browser browser = login(author);
        var pool = Executors.newSingleThreadExecutor();
        try {
            for (boolean delete : List.of(false, true)) {
                Recipe target = recipe(author, "Race", "02", "Y", "N", null, LocalDateTime.now(), "01", "02", 0);
                try (var connection = jdbc.getDataSource().getConnection()) {
                    connection.setAutoCommit(false);
                    try (var update = connection.prepareStatement(
                            delete ? "UPDATE rc_recipe SET del_yn='Y' WHERE recipe_sn=?"
                                   : "UPDATE rc_recipe SET open_yn='N' WHERE recipe_sn=?")) {
                        update.setLong(1, target.sn());
                        assertThat(update.executeUpdate()).isEqualTo(1);
                    }
                    var request = pool.submit(() -> browser.toggle(target));
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    boolean blocked = false;
                    while (!blocked && !request.isDone() && System.nanoTime() < deadline) {
                        blocked = Boolean.TRUE.equals(jdbc.queryForObject("""
                                SELECT EXISTS (
                                    SELECT FROM pg_stat_activity WHERE pid <> pg_backend_pid()
                                    AND wait_event_type='Lock' AND query LIKE '%WITH eligible_recipe%'
                                )
                                """, Boolean.class));
                        if (!blocked) TimeUnit.MILLISECONDS.sleep(25);
                    }
                    assertThat(blocked).isTrue();
                    connection.commit();
                    assertThat(request.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(404);
                }
                assertThat(jdbc.queryForObject("SELECT count(*) FROM cm_likes WHERE tgt_sn=? AND tgt_ty_cd='01'",
                        Integer.class, target.sn())).isZero();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private Recipe recipe(Account owner, String title, String status, String open, String del, Long group,
                          LocalDateTime registered, String category, String difficulty, int viewCount) {
        String id = "r4" + shortId();
        long sn = jdbc.queryForObject("""
                INSERT INTO rc_recipe (recipe_id, recipe_ttl, rgtr_sn, recipe_status_cd, open_yn, del_yn,
                    file_grp_sn, reg_dt, category_cd, recipe_difficult_cd, view_cnt)
                VALUES (?,?,?,?,?,?,?,?,?,?,?) RETURNING recipe_sn
                """, Long.class, id, title, owner.sn(), status, open, del, group, registered, category, difficulty, viewCount);
        return new Recipe(sn, id);
    }

    private void ingredient(Recipe recipe, String name, String amount, int sort, String del) {
        jdbc.update("""
                INSERT INTO rc_ingredient (recipe_sn, ingrd_nm, ingrd_amt, ingrd_sort_seq, del_yn)
                VALUES (?,?,?,?,?)
                """, recipe.sn(), name, amount, sort, del);
    }

    private void step(Recipe recipe, Long group, int index, String content, String del) {
        jdbc.update("INSERT INTO rc_recipe_step (recipe_sn,file_grp_sn,step_seq,step_cn,del_yn) VALUES (?,?,?,?,?)",
                recipe.sn(), group, index, content, del);
    }

    private void hashtag(Recipe recipe, String name, String use, String deleted, String linkDeleted) {
        Long tagSn = jdbc.queryForObject("""
                INSERT INTO rc_hashtag (hstg_id,hstg_nm,use_yn,del_yn,rgtr_sn)
                SELECT ?,?,?,?,rgtr_sn FROM rc_recipe WHERE recipe_sn=? RETURNING hstg_sn
                """, Long.class, "t" + shortId(), name, use, deleted, recipe.sn());
        jdbc.update("INSERT INTO rc_recipe_hashtag (recipe_sn,hstg_sn,del_yn,reg_dt) VALUES (?,?,?,TIMESTAMP '2026-11-23')",
                recipe.sn(), tagSn, linkDeleted);
    }

    private void like(Recipe recipe, Account user, String type, String del) {
        jdbc.update("INSERT INTO cm_likes (tgt_sn,user_sn,tgt_ty_cd,del_yn) VALUES (?,?,?,?)",
                recipe.sn(), user.sn(), type, del);
    }

    private Attachment image(Account owner) throws IOException {
        String key = shortId();
        String groupId = "g" + key;
        String fileId = "f" + key;
        String fileName = key + ".png";
        Path dir = Files.createDirectories(STORAGE.resolve("fixture"));
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", dir.resolve(fileName).toFile());
        long sn = jdbc.queryForObject("""
                INSERT INTO cm_file_group (file_grp_id,file_path,rgtr_sn) VALUES (?,'fixture',?) RETURNING file_grp_sn
                """, Long.class, groupId, owner.sn());
        jdbc.update("""
                INSERT INTO cm_file_detail (file_grp_sn,file_id,file_org_nm,file_save_nm,file_ext,rgtr_sn)
                VALUES (?,?,'fixture.png',?,'png',?)
                """, sn, fileId, fileName, owner.sn());
        return new Attachment(sn, groupId, fileId);
    }

    private Account account(String role) {
        String key = "p004_" + shortId();
        String password = UUID.randomUUID().toString();
        long sn = jdbc.queryForObject("""
                INSERT INTO us_users (lgn_id,user_key,user_nm,user_brth,telno,gndr_cd,pswd,nickname,user_role_cd)
                VALUES (?,?,'Fixture','2000-01-01','0000000000','03',?,?,?) RETURNING user_sn
                """, Long.class, key, key, passwords.encode(password), key, role);
        return new Account(sn, key, password);
    }

    private Browser login(Account account) throws Exception {
        Browser browser = new Browser();
        JsonNode token = ok(browser.get("/users/csrf"));
        var request = HttpRequest.newBuilder(uri("/users/login")).header("Content-Type", "application/json")
                .header(token.path("headerName").asText(), token.path("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of(
                        "loginId", account.key(), "pswd", account.password()))));
        assertThat(browser.send(request).statusCode()).isEqualTo(200);
        return browser;
    }

    private int views(Recipe r) {
        return jdbc.queryForObject("SELECT view_cnt FROM rc_recipe WHERE recipe_sn=?", Integer.class, r.sn());
    }

    private int history(Recipe r) {
        return jdbc.queryForObject("SELECT count(*) FROM rc_recipe_hst WHERE recipe_sn=?", Integer.class, r.sn());
    }

    private JsonNode ok(HttpResponse<String> response) throws IOException {
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private List<String> values(JsonNode list, String field) {
        return StreamSupport.stream(list.spliterator(), false).map(row -> row.path(field).asText()).toList();
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private String detail(Recipe recipe) {
        return "/recipe/detail/" + recipe.id();
    }

    private String view(Attachment attachment) {
        return "/files/view/" + attachment.fileId();
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static Path tempStorage() {
        try {
            return Files.createTempDirectory("cookmate-p004-files-");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record Recipe(long sn, String id) {}
    private record Account(long sn, String key, String password) {}
    private record Attachment(long sn, String groupId, String fileId) {}

    private class Browser {
        private final HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .connectTimeout(Duration.ofSeconds(5)).build();

        HttpResponse<String> get(String path) throws IOException, InterruptedException {
            return send(HttpRequest.newBuilder(uri(path)).GET());
        }

        HttpResponse<String> write(String method, String route, Map<String, Object> payload,
                                   Map<String, byte[]> images) throws Exception {
            JsonNode csrf = ok(get("/users/csrf"));
            String boundary = "fixture-" + UUID.randomUUID();
            var parts = new ArrayList<HttpRequest.BodyPublisher>();
            parts.add(HttpRequest.BodyPublishers.ofString("--" + boundary
                    + "\r\nContent-Disposition: form-data; name=\"data\"; filename=\"data.json\""
                    + "\r\nContent-Type: application/json\r\n\r\n" + json.writeValueAsString(payload) + "\r\n"));
            for (var part : images.entrySet()) {
                parts.add(HttpRequest.BodyPublishers.ofString("--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                        + part.getKey() + "\"; filename=\"fixture.png\"\r\nContent-Type: image/png\r\n\r\n"));
                parts.add(HttpRequest.BodyPublishers.ofByteArray(part.getValue()));
                parts.add(HttpRequest.BodyPublishers.ofString("\r\n"));
            }
            parts.add(HttpRequest.BodyPublishers.ofString("--" + boundary + "--\r\n"));
            return send(HttpRequest.newBuilder(uri(route)).header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header(csrf.path("headerName").asText(), csrf.path("token").asText())
                    .method(method, HttpRequest.BodyPublishers.concat(parts.toArray(HttpRequest.BodyPublisher[]::new))));
        }

        HttpResponse<String> toggle(Recipe recipe) throws Exception {
            JsonNode csrf = ok(get("/users/csrf"));
            return send(HttpRequest.newBuilder(uri("/recipe/" + recipe.id() + "/like"))
                    .header(csrf.path("headerName").asText(), csrf.path("token").asText())
                    .POST(HttpRequest.BodyPublishers.noBody()));
        }

        HttpResponse<String> delete(String route) throws Exception {
            JsonNode csrf = ok(get("/users/csrf"));
            return send(HttpRequest.newBuilder(uri(route))
                    .header(csrf.path("headerName").asText(), csrf.path("token").asText()).DELETE());
        }

        HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
            return client.send(request.timeout(Duration.ofSeconds(12)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
