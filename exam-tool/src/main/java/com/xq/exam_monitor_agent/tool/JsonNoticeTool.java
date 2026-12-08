package com.xq.exam_monitor_agent.tool;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.common.NoticeResult;
import com.xq.exam_monitor_agent.tool.BrowserPageTool.PageData;
import java.net.URI;

final class JsonNoticeTool {
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private JsonNoticeTool() {}

    /** 输入浏览器取得的接口响应，返回 JSON 树。正文格式错误时报告对应的来源网址。 */
    static JsonNode readDocument(PageData page) {
        try {
            return JSON.readTree(page.body());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("来源 " + page.url() + " 的 JSON 正文无效：" + e.getOriginalMessage(), e);
        }
    }

    /** 输入配方、ObjectMapper 读出的文档、响应和页面地址，返回与 HTML 相同类型的结果。 */
    static NoticeResult parse(NoticeRecipe recipe, JsonNode document, URI sourceUrl, URI baseUrl) {
        NoticeRecipe.JsonRule rule = recipe.json();
        JsonNode rows = document == null ? null : document.at(rule.items());
        if (rows == null || !rows.isArray()) {
            throw new IllegalArgumentException("json.items 路径 “" + rule.items() + "” 在该来源中没有指向数组");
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
