
package com.cookmate.cookmate_web;

import com.cookmate.cookmate_web.domain.file.service.FileService;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;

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

        HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
            return client.send(request.timeout(Duration.ofSeconds(12)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
