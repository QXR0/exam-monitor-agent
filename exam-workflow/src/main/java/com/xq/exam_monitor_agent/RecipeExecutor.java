package com.xq.exam_monitor_agent;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

public class RecipeExecutor {
    public ParseResult execute(String html, URI responseUrl, ListRecipe recipe) {
        RecipeValidator.validate(recipe);
        if (!RecipeValidator.isHttpUrl(responseUrl)) {
            throw new IllegalArgumentException("responseUrl 需要完整的 HTTP(S) 地址");
        }
        Document page = Jsoup.parse(html, responseUrl.toString());
        ListRecipe.ListRule list = recipe.list();
        ListRecipe.Title titleRule = list.title();
        ListRecipe.Link linkRule = list.link();
        ListRecipe.PublishedDate dateRule = list.publishedDate();
        List<DateTimeFormatter> formats = new ArrayList<>();
        if (dateRule != null && dateRule.formats() != null) {
            for (String pattern : dateRule.formats()) {
                formats.add(RecipeValidator.dateFormat(pattern));
            }
        }

        Elements rows = page.select(list.itemSelector());
        List<Notice> notices = new ArrayList<>();
        List<ParseResult.Duplicate> duplicates = new ArrayList<>();
        List<ParseResult.DateIssue> dateIssues = new ArrayList<>();
        Map<String, Integer> firstRows = new HashMap<>();
        int emptyTitles = 0;
        int invalidLinks = 0;
        for (int i = 0; i < rows.size(); i++) {
            Element row = rows.get(i);
            int rowNumber = i + 1;
            Element titleElement = row.selectFirst(titleRule.selector());
            String title = "";
            // 按配方顺序尝试，例如先读 title 属性，属性为空再读链接文字。
            for (ListRecipe.Read rule : titleRule.read()) {
                title = readValue(titleElement, rule);
                if (!title.isEmpty()) {
                    break;
                }
            }
            Element linkElement = row.selectFirst(linkRule.selector());
            String href = readValue(linkElement, linkRule.read());
            String link = resolveLink(responseUrl, href);
            String date = "";
            if (dateRule != null) {
                Element dateElement = row.selectFirst(dateRule.selector());
                String rawDate = readValue(dateElement, dateRule.read());
                date = readDate(rawDate, formats, rowNumber, dateIssues);
            }

            // 同一行可能同时缺标题和链接。两项分别计数后再过滤。
            if (title.isBlank()) {
                emptyTitles++;
            }
            if (link.isEmpty()) {
                invalidLinks++;
            }
            if (title.isBlank() || link.isEmpty()) {
                continue;
            }
            // putIfAbsent 保留第一次出现的行号。遇到同一链接时返回之前保存的行号。
            Integer firstRow = firstRows.putIfAbsent(link, rowNumber);
            if (firstRow != null) {
                duplicates.add(new ParseResult.Duplicate(link, firstRow, rowNumber));
            }
            notices.add(new Notice(title, link, date));
        }
        return new ParseResult(notices, rows.size(), emptyTitles, invalidLinks, duplicates, dateIssues);
    }

    private static String readValue(Element element, ListRecipe.Read rule) {
        if (element == null) {
            return "";
        }
        if (rule.attr() == null) {
            return element.text().strip();
        }
        return element.attr(rule.attr()).strip();
    }

    private static String readDate(String raw, List<DateTimeFormatter> formats, int row,
                                   List<ParseResult.DateIssue> issues) {
        if (!raw.isEmpty()) {
            if (formats.isEmpty()) {
                return raw;
            }
            for (DateTimeFormatter format : formats) {
                try {
                    return LocalDate.parse(raw, format).toString();
                } catch (DateTimeParseException ignored) {
                    // 网站可为同一栏目的日期配置多种格式。
                }
            }
        }
        issues.add(new ParseResult.DateIssue(row, raw));
        return raw;
    }

    private static String resolveLink(URI base, String href) {
        if (href.isBlank() || href.startsWith("#")) {
            return "";
        }
        try {
            URI url;
            if (href.startsWith("?")) {
                // 只替换原地址的查询串，例如 list.html?p=1 变为 list.html?id=2。
                String pageWithoutQueryOrFragment = base.toString().split("[?#]", 2)[0];
                url = URI.create(pageWithoutQueryOrFragment + href);
            } else {
                url = base.resolve(href);
            }
            if (!RecipeValidator.isHttpUrl(url)) {
                return "";
            }
            url = url.normalize();
            String scheme = url.getScheme().toLowerCase(Locale.ROOT);
            String host = url.getHost().toLowerCase(Locale.ROOT);
            StringBuilder address = new StringBuilder(scheme).append("://").append(host);
            int port = url.getPort();
            boolean defaultPort = ("https".equals(scheme) && port == 443) || ("http".equals(scheme) && port == 80);
            if (port >= 0 && !defaultPort) {
                address.append(':').append(port);
            }
            // raw 系列方法保留 %2F 等编码，防止不同的公告链接被误合并。
            String path = url.getRawPath();
            address.append(path.isEmpty() ? "/" : path);
            if (url.getRawQuery() != null) {
                address.append('?').append(url.getRawQuery());
            }
            if (url.getRawFragment() != null) {
                address.append('#').append(url.getRawFragment());
            }
            return address.toString();
        } catch (IllegalArgumentException malformed) {
            return "";
        }
    }
}
