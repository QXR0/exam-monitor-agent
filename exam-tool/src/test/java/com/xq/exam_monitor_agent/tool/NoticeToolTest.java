package com.xq.exam_monitor_agent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xq.exam_monitor_agent.common.Notice;
import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.common.NoticeResult;
import org.jsoup.Jsoup;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NoticeToolTest {
    private static final URI RECRUITMENT = URI.create("https://example.org/recruit/list.html");
    /** 输入样本、页面地址和配方，按浏览器 HTML 分支的读法返回解析结果。 */
    private static NoticeResult parse(String html, URI url, NoticeRecipe recipe) {
        return HtmlNoticeTool.parse(recipe, Jsoup.parse(html, url.toString()), url);
    }

    private static String fixture(String name) throws IOException {
        try (InputStream in = NoticeToolTest.class.getResourceAsStream("/list-recipe/" + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void oneRecipeReadsTwoColumnsAndReportsOriginalRows() throws IOException {
        NoticeRecipe recipe = RecipeValidationTool.readRecipe(fixture("recipe.json"));
        NoticeResult first = parse(fixture("recruitment.html"), RECRUITMENT, recipe);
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
        assertEquals(List.of(new NoticeResult.Duplicate(detail, 1, 3)), first.duplicates());
        assertEquals(List.of(2, 4, 5, 6), first.dateIssues().stream().map(NoticeResult.DateIssue::row).toList());

        URI interview = URI.create("https://example.org/interview/list.html");
        NoticeResult second = parse(fixture("interviews.html"), interview, recipe);
        assertEquals(List.of(
                new Notice("面试通知", "https://example.org/interview/detail/1.html?id=1", "2026-12-04"),
                new Notice("递补通知", "https://example.org/interview/detail/1.html?id=2", "待定")), second.notices());
        assertEquals(0, second.duplicateCount());
        assertEquals(List.of(new NoticeResult.DateIssue(2, "待定")), second.dateIssues());
    }

    @Test
    void unmatchedSelectorHasNoDenominator() throws IOException {
        NoticeResult result = parse("<p>暂无公告</p>", RECRUITMENT, RecipeValidationTool.readRecipe(fixture("recipe.json")));
        assertEquals(0, result.matchedCount());
        assertTrue(result.emptyTitleRate().isEmpty());
        assertTrue(result.notices().isEmpty());
    }

    @Test
    void optionalDateAndNormalizedDetailUrls() throws IOException {
        NoticeRecipe recipe = RecipeValidationTool.readRecipe(fixture("recipe.json"));
        NoticeRecipe.HtmlRule list = recipe.html();
        NoticeRecipe undated = new NoticeRecipe(recipe.module(), recipe.sourceUrl(),
                new NoticeRecipe.HtmlRule(list.itemSelector(), list.title(), list.link(), null), null);
        String html = """
                <ul class="notices">
                  <li><a href="HTTPS://EXAMPLE.ORG:443/detail?id=%2F">一</a></li>
                  <li><a href="/x/../detail?id=%2F">二</a></li>
                  <li><a href="http://">无效</a></li>
                </ul>
                """;
        NoticeResult result = parse(html, RECRUITMENT, undated);
        assertEquals(2, result.validCount());
        assertEquals(1, result.invalidLinkCount());
        assertTrue(result.dateIssues().isEmpty());
        assertEquals("", result.notices().getFirst().date());
        assertEquals(List.of(new NoticeResult.Duplicate("https://example.org/detail?id=%2F", 1, 2)), result.duplicates());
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
        assertThrows(IllegalArgumentException.class, () -> RecipeValidationTool.readRecipe(json));
    }

    @Test
    void previouslySavedRecipeReadsTheSameNotices() throws IOException {
        String currentJson = fixture("recipe.json");
        String oldJson = currentJson
                .replace("\"request\":", "\"schemaVersion\":1, \"identity\":{\"by\":\"detailUrl\"}, \"request\":")
                .replace("\"link\": {", "\"link\": {\"resolveAgainst\":\"responseUrl\",");
        NoticeRecipe current = RecipeValidationTool.readRecipe(currentJson);
        NoticeRecipe previous = RecipeValidationTool.readRecipe(oldJson);
        assertEquals(current, previous);
        String html = fixture("recruitment.html");
        assertEquals(parse(html, RECRUITMENT, current), parse(html, RECRUITMENT, previous));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidationTool.readRecipe(oldJson.replace("\"schemaVersion\":1", "\"schemaVersion\":2")));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidationTool.readRecipe(oldJson.replace("detailUrl", "articleId")));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidationTool.readRecipe(oldJson.replace("responseUrl", "entryUrl")));
    }

    @Test
    void rejectsOversizedSelectorAndTrailingJson() throws IOException {
        String json = fixture("recipe.json");
        assertThrows(IllegalArgumentException.class, () -> RecipeValidationTool.readRecipe(json.replace("ul.notices > li", "a".repeat(257))));
        assertThrows(IllegalArgumentException.class, () -> RecipeValidationTool.readRecipe(json + "{}"));
    }

    @Test
    void rejectsRetiredFormRequest() throws IOException {
        String json = fixture("recipe.json").replace("{ \"method\": \"GET\" }", """
                {"method":"POST_FORM","fields":{"column":{"fromParam":"columnId"},"page":{"literal":"1"}}}
                """);
        assertThrows(IllegalArgumentException.class, () -> RecipeValidationTool.readRecipe(json));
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
        ObjectMapper mapper = new ObjectMapper();
        NoticeRecipe recipe = new NoticeRecipe("报名", null, null,
                new NoticeRecipe.JsonRule("/data/rows", "/name", "/href", "/date"));
        NoticeResult result = JsonNoticeTool.parse(recipe, mapper.readTree(json), RECRUITMENT, RECRUITMENT);
        assertEquals(List.of(new Notice("报名", RECRUITMENT + "?id=1", " 待定 "),
                new Notice("面试", "https://example.org/recruit/2.html", "")), result.notices());
        NoticeRecipe wrongPath = new NoticeRecipe("报名", null, null,
                new NoticeRecipe.JsonRule("/data", "/name", "/href", null));
        assertThrows(IllegalArgumentException.class,
                () -> JsonNoticeTool.parse(wrongPath, mapper.readTree(json), RECRUITMENT, RECRUITMENT));
    }
}
