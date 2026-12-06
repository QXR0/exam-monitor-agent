package com.xq.exam_monitor_agent;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public final class JsonNoticeParser {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** items 从根节点定位数组，其他 JSON Pointer 从每个数组元素定位字段。 */
    public List<Notice> parse(String body, URI baseUrl, String items, String title, String link, String date)
            throws IOException {
        JsonNode document = JSON.readTree(body);
        JsonNode rows = document.at(JsonPointer.compile(items));
        if (!rows.isArray()) {
            throw new IllegalArgumentException("指定路径没有匹配到公告数组");
        }
        // 数组路径从整份 JSON 开始找，下面三个字段路径都从当前这条公告开始找。
        JsonPointer titlePath = JsonPointer.compile(title);
        JsonPointer linkPath = JsonPointer.compile(link);
        JsonPointer datePath = date == null || date.isBlank() ? null : JsonPointer.compile(date);
        List<Notice> notices = new ArrayList<>();
        for (JsonNode row : rows) {
            String name = row.at(titlePath).asText("").strip();
            String href = row.at(linkPath).asText("").strip();
            if (name.isEmpty() || href.isEmpty() || href.startsWith("#")) {
                continue;
            }
            try {
                if (href.startsWith("?")) {
                    // 形如 ?id=1 的链接沿用页面路径，例如 /exam/list.html?id=1。
                    href = baseUrl.getRawPath() + href;
                }
                URI url = baseUrl.resolve(href);
                boolean isWebLink = "http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme());
                if (url.getHost() == null || !isWebLink) {
                    continue;
                }
                String publishedDate = "";
                if (datePath != null) {
                    publishedDate = row.at(datePath).asText("");
                }
                notices.add(new Notice(name, url.toString(), publishedDate));
            } catch (IllegalArgumentException malformedUrl) {
                // 一条损坏的详情链接不影响同页其他公告。
            }
        }
        return notices;
    }
}
