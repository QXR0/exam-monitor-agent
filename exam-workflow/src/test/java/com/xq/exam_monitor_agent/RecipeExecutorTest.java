package com.xq.exam_monitor_agent;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RecipeExecutorTest {
    private static final URI RECRUITMENT = URI.create("https://example.org/recruit/list.html");
    private final RecipeExecutor executor = new RecipeExecutor();

    private static String fixture(String name) throws IOException {
        try (InputStream in = RecipeExecutorTest.class.getResourceAsStream("/list-recipe/" + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void oneRecipeReadsTwoColumnsAndReportsOriginalRows() throws IOException {
        ListRecipe recipe = RecipeValidator.readRecipe(fixture("recipe.json"));
        ParseResult first = executor.execute(fixture("recruitment.html"), RECRUITMENT, recipe);
        String detail = "https://example.org/recruit/detail/1.html?id=1";
        assertEquals(List.of(
                new Notice("考试报名时间通知", detail, "2026-12-03"),
                new Notice("补录公告", RECRUITMENT + "?id=2", ""),
                new Notice("报名通知（同一链接）", detail, "2026-12-03")), first.notices());
        assertEquals(6, first.matchedCount());
        assertEquals(3, first.validCount());
        assertEquals(2, first.emptyTitleCount());
        assertEquals(2.0 / 6, first.emptyTitleRate().orElseThrow());
        assertEquals(2, first.invalidLinkCount());
        assertEquals(1, first.duplicateCount());
        assertEquals(List.of(new ParseResult.Duplicate(detail, 1, 3)), first.duplicates());
        assertEquals(List.of(2, 4, 5, 6), first.dateIssues().stream().map(ParseResult.DateIssue::row).toList());

        URI interview = URI.create("https://example.org/interview/list.html");
        ParseResult second = executor.execute(fixture("interviews.html"), interview, recipe);
        assertEquals(List.of(
                new Notice("面试通知", "https://example.org/interview/detail/1.html?id=1", "2026-12-04"),
                new Notice("递补通知", "https://example.org/interview/detail/1.html?id=2", "待定")), second.notices());
        assertEquals(0, second.duplicateCount());
        assertEquals(List.of(new ParseResult.DateIssue(2, "待定")), second.dateIssues());
    }

    @Test
    void unmatchedSelectorHasNoDenominator() throws IOException {
        ParseResult result = executor.execute("<p>暂无公告</p>", RECRUITMENT, RecipeValidator.readRecipe(fixture("recipe.json")));
        assertEquals(0, result.matchedCount());
        assertTrue(result.emptyTitleRate().isEmpty());
        assertTrue(result.notices().isEmpty());
    }

    @Test
    void optionalDateAndNormalizedDetailUrls() throws IOException {
        ListRecipe recipe = RecipeValidator.readRecipe(fixture("recipe.json"));
        ListRecipe.ListRule list = recipe.list();
        ListRecipe undated = new ListRecipe(recipe.request(),
                new ListRecipe.ListRule(list.itemSelector(), list.title(), list.link(), null));
        String html = """
                <ul class="notices">
                  <li><a href="HTTPS://EXAMPLE.ORG:443/detail?id=%2F">一</a></li>
                  <li><a href="/x/../detail?id=%2F">二</a></li>
                  <li><a href="http://">无效</a></li>
                </ul>
                """;
        ParseResult result = executor.execute(html, RECRUITMENT, undated);
        assertEquals(2, result.validCount());
        assertEquals(1, result.invalidLinkCount());
        assertTrue(result.dateIssues().isEmpty());
        assertEquals("", result.notices().getFirst().date());
        assertEquals(List.of(new ParseResult.Duplicate("https://example.org/detail?id=%2F", 1, 2)), result.duplicates());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            "request": | "unexpected":0, "request":
            "text": true | "text": true, "script":"value"
            "text": true | "attr":"title", "text": true
            "text": true | "text": false
            ul.notices > li | [[
            "request": | "identity":{"by":"articleId"}, "request":
            "link": { | "link": { "resolveAgainst": "entryUrl",
            "method": "GET" | "method": "PUT"
            """)
    void rejectsInvalidRecipeBeforeParsingHtml(String original, String invalid) throws IOException {
        String json = fixture("recipe.json").replace(original, invalid);
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readRecipe(json));
    }

    @Test
    void previouslySavedRecipeReadsTheSameNotices() throws IOException {
        String currentJson = fixture("recipe.json");
        String oldJson = currentJson
                .replace("\"request\":", "\"schemaVersion\":1, \"identity\":{\"by\":\"detailUrl\"}, \"request\":")
                .replace("\"link\": {", "\"link\": {\"resolveAgainst\":\"responseUrl\",");
        ListRecipe current = RecipeValidator.readRecipe(currentJson);
        ListRecipe previous = RecipeValidator.readRecipe(oldJson);
        assertEquals(current, previous);
        String html = fixture("recruitment.html");
        assertEquals(executor.execute(html, RECRUITMENT, current), executor.execute(html, RECRUITMENT, previous));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readRecipe(oldJson.replace("\"schemaVersion\":1", "\"schemaVersion\":2")));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readRecipe(oldJson.replace("detailUrl", "articleId")));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readRecipe(oldJson.replace("responseUrl", "entryUrl")));
    }

    @Test
    void rejectsOversizedSelectorAndTrailingJson() throws IOException {
        String json = fixture("recipe.json");
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readRecipe(json.replace("ul.notices > li", "a".repeat(257))));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readRecipe(json + "{}"));
    }

    @Test
    void readsColumnBindingAndFormRecipeIndependently() throws IOException {
        String column = """
                {"sourceId":"jobs","entryUrl":"https://example.org/list","recipeId":"notices",
                 "activeVersion":7,"params":{"columnId":"101"}}
                """;
        SourceConfig source = RecipeValidator.readSource(column);
        assertEquals(7, source.activeVersion());
        assertEquals(Map.of("columnId", "101"), source.params());
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readSource(column.replace("https://example.org/list", "/list")));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readSource(column.replace("\"101\"", "101")));
        String json = fixture("recipe.json").replace("{ \"method\": \"GET\" }", """
                {"method":"POST_FORM","fields":{"column":{"fromParam":"columnId"},"page":{"literal":"1"}}}
                """);
        ListRecipe form = RecipeValidator.readRecipe(json);
        assertEquals("POST_FORM", form.request().method());
        assertEquals("columnId", form.request().fields().get("column").fromParam());
        assertEquals("1", form.request().fields().get("page").literal());
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readRecipe(json.replace("\"literal\":\"1\"", "\"literal\":\"1\",\"fromParam\":\"x\"")));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readRecipe(json.replace("\"fromParam\":\"columnId\"", "")));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidator.readRecipe(json.replace("POST_FORM", "GET")));
    }

    @Test
    void jsonUsesRowPointersAndKeepsThePagePathForQueryLinks() throws IOException {
        String json = """
                {"data":{"rows":[
                    {"name":" 报名 ", "href":"?id=1","date":" 待定 "},
                    {"name":"页内链接","href":"#top"},
                    {"name":"无效地址","href":"http://"},
                    {"name":" ", "href":"skip.html"},
                    {"name":"面试","href":"2.html"}
                ]}}
                """;
        JsonNoticeParser parser = new JsonNoticeParser();
        List<Notice> notices = parser.parse(json, RECRUITMENT, "/data/rows", "/name", "/href", "/date");
        assertEquals(List.of(new Notice("报名", RECRUITMENT + "?id=1", " 待定 "),
                new Notice("面试", "https://example.org/recruit/2.html", "")), notices);
        assertThrows(IllegalArgumentException.class,
                () -> parser.parse(json, RECRUITMENT, "/data", "/name", "/href", null));
    }
}
