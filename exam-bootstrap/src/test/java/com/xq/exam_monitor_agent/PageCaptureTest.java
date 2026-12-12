package com.xq.exam_monitor_agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.xq.exam_monitor_agent.common.Notice;
import com.xq.exam_monitor_agent.tool.BrowserPageTool;
import com.xq.exam_monitor_agent.tool.BrowserPageTool.PageData;
import com.xq.exam_monitor_agent.tool.NoticeSourceTool;
import com.xq.exam_monitor_agent.tool.NoticeSourceTool.Capture;
import com.xq.exam_monitor_agent.tool.RecipeValidationTool;
import io.agentscope.core.agent.RuntimeContext;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PageCaptureTest {
    private HttpServer server;
    private URI site;

    @BeforeEach
    void startLocalSite() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        site = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stopLocalSite() {
        server.stop(0);
    }

    @Test
    void readsCompressedHtmlAndSkipsNonHtmlAfterRedirect() throws Exception {
        String html = "<meta charset='GBK'><style>p{color:red}</style><p style='color:red'>考试公告</p>";
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(html.getBytes(Charset.forName("GBK")));
        }
        server.createContext("/list", exchange -> {
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            send(exchange, "text/html", compressed.toByteArray());
        });
        server.createContext("/old", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", "/api");
                exchange.sendResponseHeaders(302, -1);
            }
        });
        String json = "[{\"title\":\"报名公告\"}]";
        server.createContext("/api", exchange -> send(exchange, "text/plain; charset=UTF-8",
                ("\uFEFF" + json).getBytes(StandardCharsets.UTF_8)));

        PageData page = BrowserPageTool.capture(site.resolve("/list")).getFirst();
        assertEquals("考试公告", Jsoup.parse(page.body()).select("p").text());
        assertTrue(BrowserPageTool.capture(site.resolve("/old")).isEmpty());
    }

    @Test
    void browserReturnsDomRenderedFromFrameJson() {
        String main = "<iframe src='/column/list'></iframe>";
        String column = """
                <ul id="notices"></ul>
                <script>
                  fetch('/api/list').then(r => r.json()).then(rows => {
                    document.querySelector('#notices').textContent = rows[0].title;
                  });
                </script>
                """;
        String json = "[{\"title\":\"面试安排\",\"href\":\"detail.html\"}]";
        server.createContext("/home", exchange -> send(exchange, "text/html; charset=UTF-8", main.getBytes(StandardCharsets.UTF_8)));
        server.createContext("/column/list", exchange -> send(exchange, "text/html; charset=UTF-8", column.getBytes(StandardCharsets.UTF_8)));
        server.createContext("/api/list", exchange -> send(exchange, "application/json", json.getBytes(StandardCharsets.UTF_8)));

        List<PageData> pages = BrowserPageTool.capture(site.resolve("/home"));
        assertEquals(2, pages.size());
        assertEquals(site.resolve("/home"), pages.get(0).url());
        PageData frame = pages.get(1);
        assertEquals(site.resolve("/column/list"), frame.url());
        assertTrue(frame.body().contains("<ul id=\"notices\">面试安排</ul>"));
        assertEquals(site.resolve("/home"), frame.entryUrl());
        assertEquals(List.of(0), frame.framePath());
    }

    @Test
    void captureSourcesReturnsCleanPreviewsAndKeepsFullPagesForExtraction() {
        URI home = site.resolve("/home");
        URI column = site.resolve("/column");
        String homeHtml = """
                <title>内部标题</title><body><h1>考试栏目</h1>
                <script>/* 脚本内容 */</script><style>h1 { color: red }</style>
                <iframe src="/column"></iframe></body>
                """;
        String columnHtml = "<h2>报名栏目</h2><p>" + "充".repeat(5000)
                + "</p><ul><li><a href='/detail'>报名公告</a></li></ul>";
        server.createContext("/home", exchange -> send(exchange, "text/html; charset=UTF-8", homeHtml.getBytes(StandardCharsets.UTF_8)));
        server.createContext("/column", exchange -> send(exchange, "text/html; charset=UTF-8", columnHtml.getBytes(StandardCharsets.UTF_8)));

        String recipeJson = """
                {"module":"报名栏目","html":{"itemSelector":"li","title":{"selector":"a","read":[{"text":true}]},
                "link":{"selector":"a","read":{"attr":"href"}}}}
                """;
        var recipes = List.of(RecipeValidationTool.readRecipe(recipeJson));
        NoticeSourceTool tool = new NoticeSourceTool(recipes);
        RuntimeContext context = RuntimeContext.builder().sessionId("capture-sources-test").build();
        Capture capture = tool.captureSources(home.toString(), context);

        assertEquals(recipes, capture.configuredRecipes());
        assertEquals(2, capture.sources().size());
        var main = capture.sources().getFirst();
        var frame = capture.sources().get(1);
        assertEquals(home, main.url());
        assertEquals(column, frame.url());
        assertEquals(BrowserPageTool.Format.HTML, main.format());
        assertEquals(BrowserPageTool.Format.HTML, frame.format());
        assertNotEquals(main.sourceId(), frame.sourceId());
        assertEquals("考试栏目", Jsoup.parse(main.preview()).select("h1").text());
        assertTrue(Jsoup.parse(main.preview()).select("title, script, style").isEmpty());
        assertEquals(home, context.get(main.sourceId(), PageData.class).url());
        assertEquals(Boolean.TRUE, context.get(home.toString(), Boolean.class));
        assertEquals(Boolean.TRUE, context.get(column.toString(), Boolean.class));

        assertTrue(frame.preview().contains("报名栏目"));
        assertTrue(frame.preview().endsWith("…（预览已截断）"));
        assertFalse(frame.preview().contains("报名公告"));
        var result = tool.extractNotices(frame.sourceId(), recipeJson, context);
        assertEquals(List.of(new Notice("报名公告", site.resolve("/detail").toString(), "")), result.getFirst().notices());
    }

    private static void send(HttpExchange exchange, String type, byte[] body) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", type);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }
}
