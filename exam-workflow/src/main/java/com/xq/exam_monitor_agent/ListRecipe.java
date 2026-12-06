package com.xq.exam_monitor_agent;

import java.util.List;
import java.util.Map;

/** HTML 列表配方。request 描述怎样取页面，list 描述怎样从页面里读公告。 */
public record ListRecipe(Request request, ListRule list) {
    public record Request(String method, Map<String, FormField> fields) {}
    public record FormField(String fromParam, String literal) {}
    public record ListRule(String itemSelector, Title title, Link link, PublishedDate publishedDate) {}
    public record Title(String selector, List<Read> read) {}
    public record Link(String selector, Read read) {}
    public record PublishedDate(String selector, Read read, List<String> formats) {}
    public record Read(String attr, Boolean text) {}
}
