package com.xq.exam_monitor_agent.common;

import java.net.URI;
import java.util.List;

/** moduleRule 从 DOM 中逐块读取栏目名称。旧配方可继续用 module 指定固定名称。 */
public record NoticeRecipe(String module, URI sourceUrl, HtmlRule html, ModuleRule moduleRule) {
    public record ModuleRule(String selector, String nameSelector) {}
    public record HtmlRule(String itemSelector, Title title, Link link, PublishedDate publishedDate) {}
    public record Title(String selector, List<Read> read) {
        /** 输入标题选择器和读取顺序，保存一份只读列表，供后续采集复用。 */
        public Title {
            if (read != null) {
                read = List.copyOf(read);
            }
        }
    }
    public record Link(String selector, Read read, String function) {
        /** 输入旧配方的选择器和属性读取规则，创建不限定函数名的链接规则。 */
        public Link(String selector, Read read) {
            this(selector, read, null);
        }
        /** 无参数；返回是否要在浏览器中点击带有内联事件的元素。 */
        public boolean clicksElement() {
            return read != null && "onclick".equalsIgnoreCase(read.attr());
        }
    }
    public record PublishedDate(String selector, Read read, List<String> formats) {
        /** 输入日期选择器、读取方式和可选格式，保存格式顺序，供后续采集复用。 */
        public PublishedDate {
            if (formats != null) {
                formats = List.copyOf(formats);
            }
        }
    }
    public record Read(String attr, Boolean text) {}
}
