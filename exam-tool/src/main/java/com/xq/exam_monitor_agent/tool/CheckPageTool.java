package com.xq.exam_monitor_agent.tool;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

public class CheckPageTool {
    private static final Pattern CHARSET = Pattern.compile("(?i);\\s*charset\\s*=\\s*\"?([^;\"\\s]+)");

    /** url 是内容来源。浏览器从接口取到 JSON 时，baseUrl 是发起请求的页面地址。 */
    public record PageData(URI url, URI baseUrl, String contentType, String body) {
        public PageData(URI url, String contentType, String body) {
            this(url, url, contentType, body);
        }

        public boolean isJson() {
            String text = body.stripLeading();
            return contentType.toLowerCase(Locale.ROOT).contains("json")
                    || text.startsWith("{") || text.startsWith("[");
        }
    }

    public static String checkPage(String url) throws Exception {
        return readPage(URI.create(url), HttpClient.Redirect.NEVER, false).body();
    }

    public static PageData fetchPage(URI url) throws IOException, InterruptedException {
        boolean isWebAddress = "http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme());
        if (!isWebAddress || url.getHost() == null || url.getUserInfo() != null) {
            throw new IllegalArgumentException("请输入完整的 HTTP(S) 栏目网址");
        }
        return readPage(url, HttpClient.Redirect.NORMAL, true);
    }

    private static PageData readPage(URI url, HttpClient.Redirect redirects, boolean keepJson)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(url).GET().timeout(Duration.ofSeconds(15)).build();
        HttpResponse<byte[]> response;
        try (HttpClient client = HttpClient.newBuilder().followRedirects(redirects).build()) {
            response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        }
        if (response.statusCode() != 200) {
            throw new IOException("网页请求失败，状态码：" + response.statusCode());
        }
        byte[] bytes = response.body();
        String contentEncoding = response.headers().firstValue("Content-Encoding").orElse("");
        if ("gzip".equalsIgnoreCase(contentEncoding)) {
            try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
                bytes = gzip.readAllBytes();
            }
        }

        URI finalUrl = response.uri();
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        Matcher charset = CHARSET.matcher(contentType);
        Charset encoding = null;
        if (charset.find()) {
            encoding = Charset.forName(charset.group(1), StandardCharsets.UTF_8);
        }
        if (keepJson) {
            Charset jsonEncoding = encoding == null ? StandardCharsets.UTF_8 : encoding;
            String text = new String(bytes, jsonEncoding);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1); // 去掉开头的字节顺序标记，正文从第一个 JSON 字符开始。
            }
            PageData page = new PageData(finalUrl, contentType, text);
            if (page.isJson()) {
                return page;
            }
        }

        // 网站未在响应头声明编码时，传 null 让 Jsoup 从 HTML 自身的编码声明判断。
        String htmlCharset = encoding == null ? null : encoding.name();
        Document doc = Jsoup.parse(new ByteArrayInputStream(bytes), htmlCharset, finalUrl.toString());
        doc.select("style, link[rel=stylesheet], script[src*=counter.js], script[src*=dynclicks.js], script[src*=swiper.js]").remove();
        doc.select("[style], [align], [width], [height]").removeAttr("style")
                .removeAttr("align").removeAttr("width").removeAttr("height");
        return new PageData(finalUrl, contentType, doc.outerHtml());
    }
}
