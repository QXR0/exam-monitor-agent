package com.xq.exam_monitor_agent.tool;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

public class CheckPageTool {
    private static final Pattern CHARSET = Pattern.compile("(?i);\\s*charset\\s*=\\s*\"?([^;\"\\s]+)");

    public record PageData(URI url, URI baseUrl, String contentType, String body) {
        public PageData(URI url, String contentType, String body) {
            this(url, url, contentType, body);
        }

        public boolean isJson() {
            String text = body.stripLeading();
            return contentType.toLowerCase(java.util.Locale.ROOT).contains("json")
                    || text.startsWith("{") || text.startsWith("[");
        }
    }

    public static String checkPage(String url) throws Exception {
        return readPage(URI.create(url), HttpClient.Redirect.NEVER, false).body();
    }

    public static PageData fetchPage(URI url) throws IOException, InterruptedException {
        if (url.getHost() == null || url.getUserInfo() != null ||
                !("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()))) {
            throw new IllegalArgumentException("请输入完整的 HTTP(S) 栏目网址");
        }
        return readPage(url, HttpClient.Redirect.NORMAL, true);
    }

    private static PageData readPage(URI url, HttpClient.Redirect redirects, boolean keepJson)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(url).GET().timeout(Duration.ofSeconds(15)).build();
        try (HttpClient client = HttpClient.newBuilder().followRedirects(redirects).build()) {
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                throw new IOException("网页请求失败，状态码：" + response.statusCode());
            }
            URI finalUrl = response.uri();
            String type = response.headers().firstValue("Content-Type").orElse("");
            Matcher charset = CHARSET.matcher(type);
            Charset encoding = charset.find() ? Charset.forName(charset.group(1), StandardCharsets.UTF_8) : null;
            InputStream raw = new ByteArrayInputStream(response.body());
            boolean gzip = response.headers().firstValue("Content-Encoding").orElse("").equalsIgnoreCase("gzip");
            try (InputStream input = gzip ? new GZIPInputStream(raw) : raw) {
                byte[] bytes = input.readAllBytes();
                if (keepJson) {
                    String text = new String(bytes, encoding == null ? StandardCharsets.UTF_8 : encoding);
                    if (text.startsWith("\uFEFF")) text = text.substring(1);
                    PageData page = new PageData(finalUrl, type, text);
                    if (page.isJson()) return page;
                }
                Document doc = Jsoup.parse(new ByteArrayInputStream(bytes),
                        encoding == null ? null : encoding.name(), finalUrl.toString());
                doc.select("style, link[rel=stylesheet], script[src*=counter.js], script[src*=dynclicks.js], script[src*=swiper.js]").remove();
                doc.select("[style], [align], [width], [height]").removeAttr("style")
                        .removeAttr("align").removeAttr("width").removeAttr("height");
                return new PageData(finalUrl, type, doc.outerHtml());
            }
        }
    }
}
