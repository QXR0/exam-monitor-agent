package com.xq.exam_monitor_agent.common;

import java.net.URI;
import java.util.List;

/** 一份配方对应一个栏目。sourceUrl 可限定内容来源，html 和 json 只填其中一种。 */
public record NoticeRecipe(String module, URI sourceUrl, HtmlRule html, JsonRule json) {
    public record HtmlRule(String itemSelector, Title title, Link link, PublishedDate publishedDate) {}
    public record Title(String selector, List<Read> read) {
        /** 输入标题选择器和读取顺序，保存一份只读列表，供后续采集复用。 */
        public Title {
            if (read != null) {
                read = List.copyOf(read);
            }
        }
    }
    public record Link(String selector, Read read) {}
    public record PublishedDate(String selector, Read read, List<String> formats) {
        /** 输入日期选择器、读取方式和可选格式，保存格式顺序，供后续采集复用。 */
        public PublishedDate {
            if (formats != null) {
                formats = List.copyOf(formats);
            }
        }
    }
    public record Read(String attr, Boolean text) {}

    /** items 从整份 JSON 定位公告数组，title、link 和可选的 date 从当前数组元素读取。 */
    public record JsonRule(String items, String title, String link, String date) {}
}
