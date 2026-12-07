package com.xq.exam_monitor_agent.tool;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.common.NoticeResult;
import java.net.URI;

final class JsonNoticeTool {
    private JsonNoticeTool() {}

    /** 输入配方、ObjectMapper 读出的文档、响应和页面地址，返回与 HTML 相同类型的结果。 */
    static NoticeResult parse(NoticeRecipe recipe, JsonNode document, URI sourceUrl, URI baseUrl) {
        NoticeRecipe.JsonRule rule = recipe.json();
        JsonNode rows = document.at(rule.items());
        if (!rows.isArray()) {
            throw new IllegalArgumentException("指定路径没有匹配到公告数组");
        }
        // 数组路径从根节点开始，三个字段路径从当前公告开始。
        JsonPointer titlePath = JsonPointer.compile(rule.title());
        JsonPointer linkPath = JsonPointer.compile(rule.link());
        JsonPointer datePath = rule.date() == null ? null : JsonPointer.compile(rule.date());
        NoticeRows notices = new NoticeRows();
        for (JsonNode row : rows) {
            String title = row.at(titlePath).asText("").strip();
            String href = row.at(linkPath).asText("").strip();
            String date = "";
            if (datePath != null) {
                date = row.at(datePath).asText("");
            }
            notices.add(title, baseUrl, href, date, datePath != null && date.isBlank());
        }
        return notices.result(recipe.module(), sourceUrl);
    }
}
