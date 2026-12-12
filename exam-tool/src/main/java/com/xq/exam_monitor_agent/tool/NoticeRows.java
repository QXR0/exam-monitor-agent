package com.xq.exam_monitor_agent.tool;

import com.xq.exam_monitor_agent.common.Notice;
import com.xq.exam_monitor_agent.common.NoticeResult;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 在一份响应内按原始行号记录解析结果。 */
final class NoticeRows {
    private final List<Notice> notices = new ArrayList<>();
    private final List<NoticeResult.Duplicate> duplicates = new ArrayList<>();
    private final List<NoticeResult.DateIssue> dateIssues = new ArrayList<>();
    private final Map<String, Integer> firstRows = new HashMap<>();
    private final List<NoticeResult.Click> clicks = new ArrayList<>();
    private int matchedCount;
    private int emptyTitles;
    private int invalidLinks;

    /** 输入一行的字段、基址和日期诊断，记录公告及该行的问题，无返回值。 */
    void add(String title, URI baseUrl, String href, String date, boolean dateIssue) {
        matchedCount++;
        if (dateIssue) {
            dateIssues.add(new NoticeResult.DateIssue(matchedCount, date));
        }
        String link = resolveLink(baseUrl, href);
        // 同一行可能同时缺标题和链接，两项分别计数。
        if (title.isBlank()) {
            emptyTitles++;
        }
        if (link.isEmpty()) {
            invalidLinks++;
        }
        if (title.isBlank() || link.isEmpty()) {
            return;
        }
        // putIfAbsent 保留第一次出现的行号，重复时返回之前保存的行号。
        Integer firstRow = firstRows.putIfAbsent(link, matchedCount);
        if (firstRow != null) {
            duplicates.add(new NoticeResult.Duplicate(link, firstRow, matchedCount));
        }
        if (dateIssue) {
            // 即使日期原文看起来像标准日期，只要配方解析失败，就只保留原文供试采诊断。
            notices.add(new Notice(title, link, date, null));
        } else {
            notices.add(new Notice(title, link, date));
        }
    }

    /** 输入下一行的实际事件属性、标题及点击结果，保留其函数和参数用于核对或重采。 */
    void recordClick(String title, String onclick, String url, String issue) {
        clicks.add(new NoticeResult.Click(matchedCount + 1, title, onclick, url, issue));
    }

    /** 输入栏目名和实际来源网址，返回这份响应的公告及行号统计。 */
    NoticeResult result(String module, URI sourceUrl) {
        return new NoticeResult(module, sourceUrl, notices, matchedCount, emptyTitles, invalidLinks, duplicates, dateIssues, clicks);
    }

    /** 输入基址和原始链接，返回规范化的 HTTP(S) 网址，无法使用的链接返回空字符串。 */
    static String resolveLink(URI base, String href) {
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
            if (!RecipeValidationTool.isHttpUrl(url)) {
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
