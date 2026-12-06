package com.xq.exam_monitor_agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.xq.exam_monitor_agent.tool.BrowserPageTool;
import com.xq.exam_monitor_agent.tool.CheckPageTool;
import com.xq.exam_monitor_agent.tool.CheckPageTool.PageData;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPOutputStream;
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
    void readsCompressedHtmlAndPreservesRawJsonAfterRedirect() throws Exception {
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

        String cleaned = CheckPageTool.checkPage(site.resolve("/list").toString());
        assertTrue(cleaned.contains("<p>考试公告</p>"));
        assertFalse(cleaned.contains("<style>"));
        URI oldUrl = site.resolve("/old");
        assertThrows(IOException.class, () -> CheckPageTool.checkPage(oldUrl.toString()));
        PageData api = CheckPageTool.fetchPage(oldUrl);
        assertTrue(api.isJson());
        assertEquals(json, api.body());
        assertEquals(site.resolve("/api"), api.url());
        assertEquals(api.url(), api.baseUrl());
    }

    @Test
    void browserReturnsRenderedFramesThenTheirJson() {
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
        assertEquals(3, pages.size());
        assertEquals(site.resolve("/home"), pages.get(0).url());
        PageData frame = pages.get(1);
        assertEquals(site.resolve("/column/list"), frame.url());
        assertTrue(frame.body().contains("<ul id=\"notices\">面试安排</ul>"));
        PageData api = pages.get(2);
        assertEquals(site.resolve("/api/list"), api.url());
        assertEquals(frame.url(), api.baseUrl());
        assertEquals(json, api.body());
    }

    private static void send(HttpExchange exchange, String type, byte[] body) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", type);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }
}
